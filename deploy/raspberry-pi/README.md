# Raspberry Pi 서버 설치와 관리

Python 3.10 이상, systemd, `team04` 사용자와 그룹, 비어 있는 TCP 8080 포트가 필요합니다. 저장소의 `server/` 코드를 설치하며 기존 환경센서 수집 프로그램과 CSV는 수정하지 않습니다.

## 최초 설치

저장소 전체를 Pi에 clone하거나 복사한 뒤 저장소 루트에서 실행합니다.

```sh
sudo python3 deploy/raspberry-pi/install.py
```

API 테스트 후 `/opt/sensorae-server`에 코드를 설치하고 `sensorae-server` 서비스를 부팅 시 자동 실행합니다. DB와 배포 데이터는 `/var/lib/sensorae-server`에 보관됩니다. 앱/관리자 토큰은 서로 다른 난수로 생성하여 `/etc/sensorae-server.env`에 root 전용 권한으로 저장합니다. 재부팅해도 토큰은 유지됩니다.

기존 설치 경로가 있으면 덮어쓰지 않고 중단합니다. 이미 설치한 Pi에서 재실행할 필요는 없습니다. 설치 실패 시 남은 파일을 무작정 삭제하지 말고 출력과 서비스 로그를 먼저 확인하세요. 이 스크립트는 업데이트용이 아닙니다.

## 기존 서버에 API-04·16 반영

수정본을 Pi에 복사한 뒤 **그 저장소 루트에서** 먼저 `python3 -m unittest discover -s server -v`를 실행합니다. 이 시험은 임시 DB를 사용합니다. 다음 명령은 점검 시간을 잡고 운영 서버를 실제로 갱신할 때 사용합니다.

```sh
sudo sh -eu <<'SH'
backup=$(mktemp -d /var/backups/sensorae-XXXXXXXX)
echo "백업 경로: $backup"
systemctl stop sensorae-server
trap 'systemctl start sensorae-server' EXIT
cp -a /var/lib/sensorae-server "$backup/data"
cp -a /opt/sensorae-server "$backup/app"
install -m 0644 server/api.py server/scan_windows.py server/shared_routes.py server/admin.html /opt/sensorae-server/
systemctl start sensorae-server
trap - EXIT
SH
curl --fail http://127.0.0.1:8080/health
```

응답에서 `status`가 `ok`이고 `candidate_submission_idempotency`가 `true`인지 확인합니다. 시작 시 기존 DB에 제출 ID와 수신 창 테이블이 추가됩니다. 관리자 화면에서 갱신 전후의 관측 건수를 비교합니다. 앱에서 후보 제출과 수신 창 전송을 시험할 때는 시험 세션임을 설명에 표시합니다. 기기별 기존 토큰은 그대로 사용합니다.

## 앱과 관리 화면 연결

- 서버 기본 주소: `http://<Pi의 IP>:8080`
- 연결 확인: `http://<Pi의 IP>:8080/health` → `{"status":"ok","candidate_submission_idempotency":true}`
- 관리 화면: `http://<Pi의 IP>:8080/admin`
- 앱 인증에는 `APP_TOKEN`, 관리 화면에는 `ADMIN_TOKEN` 사용

토큰은 Pi에서 필요한 항목만 확인합니다. 실제 값을 GitHub, 로그 캡처 또는 공개 채팅에 올리지 마세요.

```sh
sudo grep '^APP_TOKEN=' /etc/sensorae-server.env
sudo grep '^ADMIN_TOKEN=' /etc/sensorae-server.env
```

앱에는 `APP_TOKEN=` 뒤의 값만 입력합니다. 주소는 `/8080`이 아닌 `:8080`이며 기본 주소에 `/health`나 `/admin`을 붙이지 않습니다. Pi의 DHCP 주소가 바뀌면 앱 주소도 변경해야 합니다.

현재는 HTTP 기반 내부망 시험 서버입니다. 같은 공유기의 유선 LAN과 Wi-Fi에서도 기기 간 통신이 허용되면 접속할 수 있습니다. 학교 Wi-Fi는 기기 간 통신을 차단할 수 있습니다. 외부 접속에는 VPN 등 별도 구성이 필요하며 설치기는 라우터나 방화벽을 변경하지 않습니다.

## 운영

```sh
systemctl status sensorae-server --no-pager
sudo journalctl -u sensorae-server -n 40 --no-pager
sudo systemctl restart sensorae-server
```

DB 백업은 아래 "E 서버 운영 절차"의 `maintenance.py backup`으로 서버를 켠 채 합니다. 서버 코드를 교체하기 전에는 같은 절차대로 서버를 중지하고 코드와 `releases` 폴더도 함께 보관합니다. 지도/모델 배포 원본은 `ProtectHome` 제한 때문에 홈 대신 `/var/lib/sensorae-server/packages`에 두고 team04 사용자가 읽을 수 있게 설정합니다.

기존 환경센서 수집기를 별도로 중지하고 부팅 자동 실행도 해제하려면:

```sh
sudo systemctl disable --now opensrc-team4
```

이는 기존 CSV를 삭제하지 않으며 새 API 서버에도 영향을 주지 않습니다.

## 확인된 설치 결과

2026-11-18 제공된 Pi 실행 화면에서 Debian 13 / Python 3.13.5, API 테스트 17개 통과, 서버 `active`, 로컬 health 정상 응답을 확인했습니다. 사용자는 다른 기기에서도 health 정상 응답을 확인했습니다. Git 저장소 버전은 설치 파일의 위치만 저장소 구조에 맞게 조정했습니다.

## E 서버 운영 절차

아래는 Pi에서 팀이 배포 방식을 확정한 뒤 실행할 예시다. 저장소 루트에서 team04 계정으로 작업한다. 명령이 실패하면 그 단계에서 중단한다. 서비스 환경 파일은 그대로 두며 토큰은 출력하지 않는다. 서버를 교체하면 GPS 승인 자동 공개가 중단될 수 있으므로 [E 인수인계](../../docs/E_HANDOFF.md)를 먼저 확인한다.

### 백업과 서버 교체

```sh
set -e
DB=/var/lib/sensorae-server/sensor.db
DAILY=/var/backups/sensorae-daily
APP=/opt/sensorae-server
PRE=/var/backups/sensorae-pre-$(date +%Y%m%d-%H%M%S)
sudo install -d -o team04 -g team04 -m 0700 "$PRE" "$DAILY"
sudo -u team04 test -w "$DAILY"
# 기존 타이머를 운영 중이라면 먼저 중지하고 실행 중인 작업이 끝날 때까지 기다린다.
sudo systemctl stop sensorae-server
cp -a "$APP" "$PRE/code"
cp -a /var/lib/sensorae-server/releases "$PRE/releases"
SNAP=$(python3 server/maintenance.py backup "$DB" "$PRE")
python3 server/maintenance.py verify "$DB" "$SNAP"
```

상위 폴더 접근이나 코드 복사 권한이 부족하면 관리자에게 해당 폴더의 통과 권한과 백업 권한을 요청한다. DB·지도·코드 사본을 모두 확인한 뒤에만 진행한다. 이전 서버 코드가 필요한 경우 PRE의 code 사본을 보존한다.

```sh
sudo install -m 0644 server/api.py server/scan_windows.py server/shared_routes.py server/admin.html server/maintenance.py "$APP/"
sudo systemctl restart sensorae-server
systemctl is-active sensorae-server
curl -fsS http://127.0.0.1:8080/health
python3 "$APP/maintenance.py" verify "$DB" "$SNAP"
python3 "$APP/maintenance.py" expire "$DB" --dry-run
```

verify는 표별 원본·사본 건수를 출력하고 사본의 무결성과 외래 키를 검사한다. 백업 이후 정상 업로드로 건수가 변할 수 있으므로 정확한 대조는 쓰기를 멈춘 상태에서 한다. DB 백업에는 releases 폴더의 지도 파일이 포함되지 않는다. 지도 변경 시 해당 폴더도 따로 보관한다.

### 매일 만료 처리와 백업

```sh
sudo install -m 0644 deploy/raspberry-pi/sensorae-maintenance.{service,timer} /etc/systemd/system/
sudo systemd-analyze verify /etc/systemd/system/sensorae-maintenance.{service,timer}
sudo systemctl daemon-reload
sudo systemctl enable --now sensorae-maintenance.timer
systemctl list-timers sensorae-maintenance.timer
journalctl -u sensorae-maintenance.service -n 20 --no-pager
```

Bash 기준이다. 서울 시각 03시 15분마다 만료 처리 후 SQLite 온라인 백업을 실행한다. Persistent 설정으로 누락된 작업이 부팅 후 실행될 수 있다. 만료 처리 실패 시 해당 회차의 백업도 실행되지 않으므로 로그 확인 후 아래 수동 백업을 사용한다.

```sh
SNAP=$(python3 "$APP/maintenance.py" backup "$DB" "$DAILY")
python3 "$APP/maintenance.py" verify "$DB" "$SNAP"
```

- expire는 기본 미리보기이며 건수만 출력한다. 실제 정기 삭제에는 `--apply`를 붙인다. 현재 rejected 또는 withdrawn이며 마지막 해당 상태 변경에서 30일이 지난 제출의 position_estimates와 구형 estimates를 빈 배열로 만든다. 검토 이력이 없어 만료 시점을 확인할 수 없는 행은 보존한다. 공유 경로 자체와 BLE 관측은 별개다.
- secure_delete로 삭제되는 SQLite 셀 내용을 덮어쓰고 WAL을 잘라낸다. 읽기 작업으로 WAL 정리가 막히면 작업 종료 후 다시 실행한다. 매일 VACUUM을 하면 DB 전체 재작성과 추가 공간이 필요하고 관리자 페이징에 쓰는 rowid가 변할 수 있어 사용하지 않는다. SD 카드의 물리 잔존 데이터나 과거 백업까지 지우는 기능은 아니다.
- 일일 백업은 전용 이름의 최근 7개만 보관한다. 매일 성공하면 삭제된 자료가 기존 백업에 최대 7일 더 남을 수 있다. 실패나 장기 정지 시 더 오래 남을 수 있다. 배포 전 사본과 PC 사본은 자동 순환 대상이 아니므로 별도 폐기한다.

### 주기 학습 (KNN 모델)

`server/knn/periodic.py`는 수집 모드 관측이 1000건 늘 때마다 그때까지의 관측으로 KNN 모델을 학습해 `<--out>/packet-<건수>/`에 `model.json`과 `report.json`을 만든다. 1분마다 돌리도록 만들어졌다. 관측 수가 다음 1000 단위에 닿지 않았으면 아무것도 하지 않고 끝난다. 최초 설치 스크립트와 위의 서버 교체 명령은 `knn/` 폴더를 복사하지 않으므로 따로 설치한다. 아래는 매일 백업 타이머와 같은 방식(systemd 타이머)의 설정 예시다.

- 인자는 `--db`, `--map`, `--out` 세 개이고 모두 필수다. 환경 변수와 토큰은 쓰지 않는다.
- `--map`은 `origin`과 `boundary`가 들어 있는 지도 묶음의 `map.json`이다. 저장소의 `campus-route/data/bundle/map.json`을 쓸 수 있다.
- DB는 읽기 전용으로 연다. 쓰는 곳은 `--out` 폴더뿐이다(잠금 파일 `.lock`, 임시 폴더, `packet-<건수>/`).
- 같은 `--out`으로 이미 돌고 있으면 새로 시작한 쪽은 바로 끝난다. **장비에서 cron 등으로 이미 돌리고 있다면 그 설정의 `--out`과 `--map` 경로를 그대로 쓰고, 한쪽만 남긴다.** `--out`을 바꾸면 이전 결과를 모르는 채로 처음부터 다시 만든다.
- `report.json`에는 학습·시험에 쓴 세션 ID가 들어간다. `--out` 폴더는 team04만 읽게 두고 저장소에 올리지 않는다.
- Linux 전용이다(`fcntl`). `train.py`를 같은 폴더에서 불러오므로 두 파일을 함께 두고 `python3 <폴더>/periodic.py`로 실행한다. `-I` 옵션은 쓰지 않는다.

아래 경로(`/var/lib/sensorae-server/knn/`)는 예시다. 이 유닛은 저장소에서 장비에 설치해 돌려 본 것이 아니므로, 수동 실행 결과를 확인한 뒤 타이머를 켠다.

`/etc/systemd/system/sensorae-knn.service`:

```ini
[Unit]
Description=Train the SensorAE KNN model for every 1000 collection observations
After=sensorae-server.service
ConditionPathExists=/var/lib/sensorae-server/sensor.db
ConditionPathExists=/var/lib/sensorae-server/knn/map.json

[Service]
Type=oneshot
User=team04
Group=team04
WorkingDirectory=/opt/sensorae-server/knn
ExecStart=/usr/bin/python3 -B /opt/sensorae-server/knn/periodic.py --db /var/lib/sensorae-server/sensor.db --map /var/lib/sensorae-server/knn/map.json --out /var/lib/sensorae-server/knn/out
ReadWritePaths=/var/lib/sensorae-server
UMask=0077
NoNewPrivileges=true
PrivateTmp=true
ProtectHome=true
ProtectSystem=strict
```

`/etc/systemd/system/sensorae-knn.timer`:

```ini
[Unit]
Description=SensorAE KNN training check, once per minute

[Timer]
OnCalendar=*-*-* *:*:00
AccuracySec=10s

[Install]
WantedBy=timers.target
```

설치 순서(Bash, 저장소 최상위에서). 두 유닛 파일은 위 내용으로 먼저 만들어 둔다.

```sh
set -e
APP=/opt/sensorae-server; KNN=/var/lib/sensorae-server/knn
# 1. 코드와 지도 파일
sudo install -d -m 0755 "$APP/knn"
sudo install -m 0644 server/knn/periodic.py server/knn/train.py "$APP/knn/"
sudo install -d -o team04 -g team04 -m 0700 "$KNN" "$KNN/out"
sudo install -o team04 -g team04 -m 0600 campus-route/data/bundle/map.json "$KNN/map.json"
# 2. 유닛 검사
sudo systemd-analyze verify /etc/systemd/system/sensorae-knn.{service,timer}
sudo systemctl daemon-reload
# 3. 한 번 수동으로 돌려 본다. 관측이 1000건 미만이면 아무것도 만들지 않고 0으로 끝난다.
sudo systemctl start sensorae-knn.service
systemctl status sensorae-knn.service --no-pager
sudo ls -l "$KNN/out"
# 4. 문제가 없으면 타이머를 켠다
sudo systemctl enable --now sensorae-knn.timer
systemctl list-timers sensorae-knn.timer
journalctl -u sensorae-knn.service -n 20 --no-pager
```

- 종료 코드 0은 정상이다(할 일이 없거나 다른 실행이 잠금을 잡고 있는 경우 포함). 1은 학습 중 오류, 2는 인자 오류다. 오류는 `journalctl -u sensorae-knn.service`에서 본다.
- 첫 실행은 가장 최근에 채워진 1000 단위 하나만 만든다. 그다음부터는 마지막으로 만든 것의 다음 1000 단위부터 차례로 만든다.
- 학습에 쓸 수 있는 자료가 없어 지문이 0개면 그 폴더에는 `report.json`만 남는다.
- 한 번 실행이 1분을 넘겨도 systemd는 끝날 때까지 다음 실행을 겹쳐 시작하지 않는다.
- 끄려면 `sudo systemctl disable --now sensorae-knn.timer`. 만든 모델을 지도 묶음에 넣어 발행하는 순서는 [B 인계 문서](../../docs/B_HANDOFF.md)에 있다.
- 서버 코드를 교체할 때 `knn/`의 두 파일도 위 1번 명령으로 다시 복사한다.

### 주 1회 팀원 PC 복사

Tailscale에 연결한 담당자가 접근 제한된 암호화 폴더에서 PowerShell로 실행한다. 완료된 최신 백업의 파일명을 확인해 지정한다. PC의 이전 사본은 새 사본 검증 후 폐기한다. Git이나 공용 동기화 폴더에 넣지 않는다.

```powershell
ssh team04@100.105.34.119 "ls -t /var/backups/sensorae-daily/sensorae-*.db | head -1"
$name = Read-Host "위 파일의 이름만 입력"
ssh team04@100.105.34.119 "sha256sum /var/backups/sensorae-daily/$name"
scp "team04@100.105.34.119:/var/backups/sensorae-daily/$name" .
Get-FileHash -Algorithm SHA256 -LiteralPath $name
```

두 해시가 일치하는지 확인한다.

### 복원

복원하면 백업 시점 이후 데이터가 사라지므로 현재 DB도 별도로 보존한다. 위 DB, APP, SNAP 변수를 복원 대상에 맞게 지정한다. 동일한 지도 버전의 releases 파일이 있는지 확인한다. 유지보수 작업이 끝난 후 아래 순서대로 실행한다.

```sh
sudo systemctl stop sensorae-maintenance.timer
if systemctl is-active --quiet sensorae-maintenance.service; then echo "유지보수 실행 중"; exit 1; fi
sudo systemctl stop sensorae-server
SAVE=$(mktemp -d /var/lib/sensorae-server/before-restore.XXXXXXXX)
python3 "$APP/maintenance.py" verify "$DB" "$SNAP" || echo "복원 전 차이 또는 오류 확인 필요"
```

과거 시점 복원으로 건수가 다른 경우 차이를 확인하고 무결성 오류가 없을 때만 계속한다. 원본이 손상돼 비교할 수 없으면 별도 복사본으로 먼저 복원 시험을 한다.

```sh
install -m 0600 "$SNAP" "$SAVE/restored.db"
for file in "$DB" "$DB-wal" "$DB-shm" "$DB-journal"; do
  if test -f "$file"; then mv "$file" "$SAVE/"; fi
done
mv "$SAVE/restored.db" "$DB"
sudo systemctl start sensorae-server
curl -fsS http://127.0.0.1:8080/health
python3 "$APP/maintenance.py" verify "$DB" "$SNAP"
sudo systemctl start sensorae-maintenance.timer
```

복원 직후 관리자 화면에서 지도와 건수를 확인하고, 만료·철회 대상이 다시 노출되지 않도록 서비스 이용을 재개하기 전에 조치한다.

### 프로젝트 종료 후 30일 이내

타이머를 비활성화하고 유지보수 작업이 끝난 뒤 서버를 중지한다. 먼저 미리보기로 표별 삭제 건수를 확인한다.

```sh
sudo systemctl disable --now sensorae-maintenance.timer
if systemctl is-active --quiet sensorae-maintenance.service; then echo "유지보수 실행 중"; exit 1; fi
sudo systemctl stop sensorae-server
python3 "$APP/maintenance.py" finish "$DB" --dry-run
```

종료를 확정한 경우에만 `python3 "$APP/maintenance.py" finish "$DB" --confirm DELETE-PROJECT-DATA`를 실행한다. 확인 인자가 없으면 미리보기만 한다. 관측·수신 창과 각 배치 ACK, 제출·검토 이력·연결 경로를 삭제하고 배포 이력의 제출 연결 목록을 비운다. 지도 묶음과 설정은 남는다. 다시 미리보기로 0건을 확인한다. 별도 지도·모델 파일, Pi의 백업과 복원 전 사본, 팀원 PC의 사본도 담당자가 보관 기한 안에 점검·폐기한다.
