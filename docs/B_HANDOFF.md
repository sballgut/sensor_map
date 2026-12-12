# B(위치추정) 인계 문서

BLE 위치 추정기(폰), 비교 표시, 수신 구역 표시, PC 학습·평가 도구와 수신 구역 도구를 만들었다. B 작업 지시서와 작업 계획은 개인 파일이라 저장소에 없다. 이 문서는 그 둘에서 팀이 알아야 할 내용(지시서 요구, 결정, 다르게 정한 점)을 모두 옮겨 혼자서 읽히게 썼다. 본문의 "지시서 §"는 그 지시서의 절 번호다.

> **공식 모델은 서버 `periodic.py`가 낸 `packet-2000/model.json`(k=7)으로 정해졌다(팀 결정, 2026-12-10).**
>
> - 실제 자료 평가, 수신 구역 산출, 묶음 폴더 만들기는 **미실행**이다. 서버의 `packet-2000` 파일과 VPN 접속, 관리자 토큰이 필요하다. 따라 할 순서는 §2에 있다.
> - 기기 확인은 **미검증**이다. 확인할 항목은 §10에 있다.
> - 남은 일은 §14에 한눈에 정리했다.
> - 학습·평가·수신 구역 도구는 꾸민 자료로만 돌렸다. 관리자 토큰은 사용자가 직접 다루므로 `fetch`도 실제 서버에 붙여 보지 않았다. 그래서 §13 "실제 자료 결과"는 비어 있다.

기준 브랜치는 `feature/app-main`이다. `work/b-positioning`은 그 끝(80e80aa)까지 포함하므로, B가 바꾼 것만 보려면 `git diff origin/feature/app-main...HEAD`를 쓴다.

BLE 추정 위치는 길 안내, 경로 진행, 이동 기록에 쓰지 않는다. 쓰는 곳은 비교 표시, 오차 평가, 수신 구역 지도 세 군데뿐이다.

## 1. 만든 것

| 위치 | 내용 |
|---|---|
| `tools/ble_positioning.py` | PC 쪽 RSSI 패턴, KNN, 로컬 투영, 하버사인, 모델 구조 검사 |
| `tools/ble_train.py` | `fetch`: 서버 자료 받기(수신 구역 도구도 이 자료를 쓴다). `train`: 지시서 규칙대로 세션 분할 → 10초 창 → 모델 → 시험 세션 평가를 해 보는 **대조·평가용** 도구. 여기서 나온 `model.json`은 발행하지 않는다. `evaluate-server-model`: `server/knn/train.py` 결과(`packet-2000` 포함)를 같은 시험 세션으로 평가해 네 수치를 채운다(§2.2). 공식 모델과 공식 오차는 서버 `periodic.py`의 `packet-2000`이다(§11) |
| `tools/ble_coverage.py` | 수신 창 표본으로 25m 격자별 구역을 판정하고, `coverage`만 넣은 `map.json` 사본과 표를 낸다 |
| `tools/make_b_bundle_fixture.py` | 앱 시험용 꾸민 묶음 파일(`b_bundle/*.synthetic.json`)을 다시 만든다 |
| `tools/fixtures/knn_cases.synthetic.json` | 폰과 PC가 **같이** 읽는 시험 파일. 지시서 §2.4의 세 줄, 패턴 경우, 센서 ID 경우가 들어 있다 |
| `campus-route/.../positioning/` | 폰 쪽 순수 Kotlin: `RssiFilter.kt`(RSSI 범위 상수와 거르기), `KnnModel.kt`, `KnnEstimator.kt`, `BundleModelLoader.kt`, `BlePositionTracker.kt`. RSSI 패턴은 A의 `RssiPattern.from`을 그대로 쓴다(§4) |
| `campus-route/.../com/example/sensorae/BlePositioningBridge.kt` | 통합 앱의 **유일한** `TeamBridge.Listener` |
| `campus-route/.../domain/model/Coverage.kt` | `CoverageZone`. `Campus.coverage`(기본값 빈 목록) |
| `campus-route/.../ui/map/` | `BleMapLayers.kt`, `BleComparisonSource.kt`, `BleComparisonLayer.kt`, `CoverageLayer.kt` |

`android/`, `ble/`, `server/`, 위치 정책, 경로 계산, 공유 경로, `data/bundle/*`는 고치지 않았다.

## 2. 도구 실행 순서

저장소 최상위에서 Windows PowerShell로 돌린다. 표준 라이브러리만 쓴다(Python 3.10 이상). `python`이 없으면 `py -3`으로 바꾼다.

> **경고**
> - 실제 수집 자료(`observations.json`, `scan_windows.json`), `split.json`(실제 세션 ID), 실제 자료로 낸 보고서·`cells.csv`·`map.json`·`model.json`은 저장소에 넣지 않는다.
> - 아래 출력 폴더는 모두 `history_ble/` 아래다. 저장소 `.gitignore`의 `history_*/` 규칙이 무시한다. 이 밖의 폴더에 쓰면 git이 무시하지 않으니 출력 폴더를 바꾸지 않는다.
> - 실제 자료로 낸 보고서를 `docs/`에 옮길 때는 네 수치와 건수만 옮긴다. 세션 ID·기기 ID는 옮기지 않는다.

### 따라 할 순서 (모두 미실행)

아래 여섯 단계는 아직 하지 않았다. 서버의 `packet-2000` 파일, VPN 접속, 관리자 토큰이 필요한데, 이 작업에서는 셋 다 쓰지 않았다. 관리자 토큰과 서버 자료는 사용자가 직접 다루기로 했다. 누가 하든 이 순서대로 하면 된다.

| 순서 | 할 일 | 필요한 것 | 절 | 상태 |
|---|---|---|---|---|
| 1 | 서버 `packet-2000` 폴더의 `model.json`·`report.json` 받기 | 서버 PC 접근(VPN) | §2.0 | 미실행 |
| 2 | 수집 자료 받기(`fetch`) | VPN, `ADMIN_TOKEN` | §2.1 | 미실행 |
| 3 | `evaluate-server-model`로 네 수치 채우기 | 1·2의 파일 | §2.2 | 미실행 |
| 4 | 수신 구역 산출(`ble_coverage.py`) | 2의 파일, 발행할 `map.json` | §2.3 | 미실행 |
| 5 | 묶음 폴더 만들기와 발행 전 검사 | 1의 `model.json`, 4의 `map.json` | §2.4 | 미실행 |
| 6 | 관리자 발행 | 서버 PC, `ADMIN_TOKEN`(관리자) | §2.5 | 미실행(관리자 몫) |

3과 4는 서로 기다리지 않는다. 결과 수치는 §13에 옮긴다.

### 2.0 공식 모델 파일 받기 (서버 PC, 미실행)

`periodic.py`는 서버에서 1분마다 돈다. collection 관측이 1000건 늘 때마다 `<periodic.py --out 폴더>/packet-N/`에 `model.json`과 `report.json`을 만든다. 내부에서 `server/knn/train.py`를 `k=7`, `seed=42`, `packet_limit=N`으로 부른다. 그래서 DB rowid 순으로 앞 N건의 collection 관측만 학습·평가한다. 지문이 0개면 `model.json`을 지우고 `report.json`만 남긴다.

```powershell
New-Item -ItemType Directory -Force history_ble/server/packet-2000 | Out-Null
# 서버 PC의 <periodic.py --out 폴더>/packet-2000/ 에 있는 model.json, report.json 두 파일을
# history_ble/server/packet-2000/ 에 둔다. 복사 방법(공유 폴더, scp 등)은 서버 관리자와 정한다.
```

- `model.json`이 없으면(지문 0개) 발행할 모델이 없다. 거기서 멈추고 팀에 알린다.
- 받은 뒤 `model.json`의 `model_version`이 `packet-2000`이고 `k`가 7인지 본다. 폰 추정 결과의 `model_version`도 `packet-2000`이 된다.
- `report.json`에는 실제 세션 ID(`train_sessions`, `test_sessions`)가 있다. `history_ble/` 밖에 두지 않고 저장소에 넣지 않는다.

### 2.1 자료 받기 (`fetch`, 서버 필요)

관리자 토큰이 필요하고, 서버는 VPN 안에서만 열린다. 토큰은 환경 변수 `ADMIN_TOKEN`(server/README.md와 같은 이름)으로만 받는다. 숨긴 입력으로 받으므로 명령 기록 파일에 남지 않고, 끝나면(실패해도) 지운다.

```powershell
$secure = Read-Host -AsSecureString 'ADMIN_TOKEN'
$env:ADMIN_TOKEN = [System.Net.NetworkCredential]::new('', $secure).Password
try {
  python tools/ble_train.py fetch --server http://<VPN 안 서버>:8080 --output history_ble/data
} finally {
  Remove-Item Env:ADMIN_TOKEN
  Remove-Variable secure
}
```

- `GET /v1/admin/observations`와 `GET /v1/admin/scan-windows`를 `next`가 null이 될 때까지 받아 `observations.json`, `scan_windows.json`으로 쓴다.
- 받은 건수가 첫 쪽의 `total`과 다르면 멈춘다. 받는 중에 보존 기간 삭제나 새 업로드가 있었을 수 있으니 다시 돌린다.
- 리다이렉트를 따라가지 않는다(토큰이 다른 곳으로 가지 않게). 응답 크기 상한(16MB)과 같은 커서 반복 차단이 있다.

### 2.2 학습과 평가

**공식 모델과 공식 오차는 `periodic.py`의 `packet-2000` 결과다(팀 결정, §11).** `periodic.py`는 `server/knn/train.py`를 부른다. `train.py`는 서버 DB를 읽기 전용으로 열어 `model.json`과 `report.json`을 낸다. 서버 PC에서 돌므로 B는 돌리지 않는다. 손으로 돌릴 때 인자는 `--db`, `--map`, `--out`(없는 폴더), `--version`, `--k`(기본 3, `periodic.py`와 같게 하려면 7), `--seed`(기본 42)이다. 이 모델이 B의 KNN 파서와 발행 검사를 통과하는지는 `tools/test_server_knn_train.py`가 꾸민 자료로 확인한다.

아래 `ble_train.py train`은 **대조·평가용**이다. 지시서 규칙대로 학습·평가를 해 보고 `train.py` 결과와 비교하는 데 쓴다. 받아 둔 파일만 읽으므로 서버 없이 몇 번이든 다시 계산할 수 있다.

```powershell
python tools/ble_train.py train --data history_ble/data --output history_ble/out `
  --map campus-route/data/bundle/map.json --model-version team-release-002
```

- `--map`은 기준점(`origin`)을 읽는 데만 쓴다. 발행할 `map.json`을 준다.
- `--model-version`은 대조용 모델의 이름이다. 발행 모델의 이름은 `train.py --version`이 정한다.
- 선택 인자: `--test-sessions a,b` 또는 `--test-sessions-file 파일`(시험 세션 직접 지정), `--test-fraction`(기본 0.2), `--k`(기본 3), `--missing-rssi`(기본 -105), `--max-distance-db`(기본 12).
- 쓰는 파일

  | 파일 | 내용 |
  |---|---|
  | `model.json` | 학습 세션만으로 만든 대조용 모델. **발행 묶음에 넣지 않는다** |
  | `report.json`, `report.md` | 네 수치, 쌍 수, 창 방식별 수, 걸러 낸 자료와 이유, 한계 건수 |
  | `split.json` | 학습·시험 세션 ID 목록. **저장소에 넣지 않는다** |

**네 수치 채우기 (`evaluate-server-model`, 네트워크 없음, 미실행).** `train.py` 보고서에는 보행 시간과 지시서 정의의 예측 가능 비율이 없다. 이 명령이 같은 모델과 같은 시험 세션으로 두 수치와 폰 규칙 기준 오차를 낸다. **공식 오차 중앙값은 `packet-2000/report.json`의 값이다.**

```powershell
# §2.0에서 받은 폴더와 §2.1에서 받은 자료를 쓴다.
python tools/ble_train.py evaluate-server-model --data history_ble/data `
  --server-out history_ble/server/packet-2000 --output history_ble/server_eval `
  --map campus-route/data/bundle/map.json
```

- 같은 자료인지: 받아 둔 관측으로 `train.py`의 `input_sha256`(모든 관측 payload를 `record_id` 순으로 `json.dumps(sort_keys=True)`)을 다시 계산해 맞으면 "input_sha256 일치"로 적는다. 맞지 않으면 시험 세션이 받아 둔 자료에 모두 있는지와 학습·시험 세션이 겹치지 않는지만 확인하고, 그 한계를 보고서에 적는다. 둘 중 하나라도 어긋나거나 `model.json`과 `report.json`의 버전이 다르면 멈춘다.
- **이 명령은 수동 `train.py` 실행 결과용으로 만들었다.** `packet-2000`에 쓰면 다음 한계가 생긴다.
  - **해시가 맞지 않는다.** `periodic.py`는 rowid 순 앞 2000건(collection)으로 `input_sha256`을 내고, 이 명령은 받은 관측 전부를 `record_id` 순으로 계산한다. 그래서 보고서에는 "세션만 확인"과 `packet-N` 경고가 적힌다.
  - **범위가 다를 수 있다.** 보행 시간, 예측 가능 비율, 폰 규칙 기준 오차는 받은 자료에 있는 시험 세션의 관측·수신 창 **전부**로 잰다. `train.py`는 앞 2000건 안의 관측만 썼다. 그래서 2000번째 뒤까지 이어진 시험 세션이 있으면 범위가 다르다. 이 세 값은 참고값으로 적는다.
  - **멈출 수 있다.** 보존 기간 삭제로 시험 세션이 받은 자료에 없으면 멈춘다. 그때는 그 사실을 §13에 적는다.
- 보고서 `kind`가 `strict`가 아니면 탐색용이라고 적는다.
- 쓰는 파일: `report.json`, `report.md`(네 수치와 출처, 같은 자료 확인 결과, 한계, 걸러 낸 자료). 세션 ID는 쓰지 않는다.
- 폰 규칙 기준 오차는 수신 창 경계와 폰의 패턴 규칙으로 잰 값이라, `train.py`의 utc 10초 칸 오차와 창이 다르다. 참고값이다.

### 2.3 수신 구역 (`ble_coverage.py`, 네트워크 없음)

```powershell
python tools/ble_coverage.py --data history_ble/data `
  --map campus-route/data/bundle/map.json --output history_ble/coverage
```

- `--map`에는 **발행할 지도의 `map.json`**을 준다. 출력 `map.json`은 이 파일에서 `coverage`만 바꾼 사본이고, 지도 버전(`version`)을 포함한 나머지는 그대로다. C가 지도를 새로 내면 그 `map.json`으로 다시 돌린다.
- 쓰는 파일: `map.json`(사본), `cells.csv`(격자별 표본 수와 판정), `summary.json`, `summary.md`(받은 창, 센 표본, 경계 밖 표본, 사유별 제외, 구역별 칸·도형 수).
- 출력이 입력 `map.json`을 덮어쓰게 되면 멈춘다(종료 코드 2). 커밋된 `campus-route/data/bundle/map.json`은 그대로 둔다(바꾸면 `test_export_bundle.py`, `ExportedBundleTest`가 깨진다).

### 2.4 묶음 폴더 만들기

**실제 파일로는 미실행이다(§2.0과 §2.3의 출력이 아직 없다).** 아래 명령은 꾸민 자료로만 돌려 확인했다(2026-12-10, scratchpad. 결과: 지문 29개, 구역 도형 4개, 두 검사 통과). 그때 모델은 `ble_train.py` 출력이었다. 공식 모델은 `packet-2000/model.json`이다. `train.py`가 낸 모델도 같은 두 검사를 통과하는지는 `test_server_knn_train.py`가 꾸민 자료로 확인한다.

```powershell
# 1) 묶음 이름과 폴더를 정한다. 발행 버전 이름은 관리자와 정한다(모델 버전은 packet-2000).
$bundle = 'history_ble/bundle/team-release-002'
New-Item -ItemType Directory -Force $bundle | Out-Null

# 2) 네 파일을 모은다.
#    graph·destinations는 2.3의 --map과 같은 지도 버전이어야 한다(서버가 세 파일의 version을 대조한다).
Copy-Item campus-route/data/bundle/graph.json, campus-route/data/bundle/destinations.json $bundle
Copy-Item history_ble/coverage/map.json $bundle
Copy-Item history_ble/server/packet-2000/model.json $bundle   # 공식 모델(§2.0)

# 3) 발행 전에 검사한다: 서버의 실제 발행 검사(validate_release_assets)와 PC KNN 파서.
#    앱 묶음 검사는 통과해도 KNN 파서가 거부하는 모델(missing_rssi 없음 등)이 있으므로 둘 다 돌린다.
python -I -c "import json,sys; sys.path.insert(0, sys.argv[1]); from api import validate_release_assets; d=sys.argv[2]; a={n: json.load(open(d+'/'+n+'.json', encoding='utf-8')) for n in ('map','graph','destinations','model')}; validate_release_assets(a); sys.path.insert(0, sys.argv[3]); import ble_positioning as bp; bp.KnnModel.from_dict(a['model']); print('ok', a['model']['model_version'], len(a['model']['fingerprints']), 'fingerprints,', len(a['map']['coverage']), 'coverage shapes, map version', a['map']['version'])" server $bundle tools
```

- 마지막 줄이 `ok ...`를 찍으면 통과다. 실패하면 예외 메시지가 나온다.
- 앱의 묶음 검사(`checkBundle`/`loadBundle`)는 PC에서 따로 돌리는 명령이 없다. 같은 도구로 꾸민 자료에서 만든 파일이 앱 검사를 통과하는지는 `BBundleFixtureTest`가 확인한다. 실제 자료로 만든 묶음은 폰에 설치할 때 앱이 다시 검사한다.

### 2.5 관리자가 발행한다 (B는 하지 않는다, 미실행)

B는 묶음 폴더를 만드는 데까지만 한다. 발행은 관리자가 한다(server/README.md "배포와 롤백").

1. 묶음 폴더의 네 파일(`map.json`, `graph.json`, `destinations.json`, `model.json`)을 **서버 PC**의 폴더로 옮긴다. `source_dir`는 서버 PC 기준 경로다.
2. 관리자 화면(`server/admin.html`)이나 `POST /v1/admin/releases`(ADMIN_TOKEN)로 발행한다. `compatibility`는 1이어야 한다(`ReleaseInstaller`가 1만 받는다). 같은 버전 이름은 다시 쓸 수 없다.

   ```json
   {"version": "team-release-002", "compatibility": 1, "source_dir": "<서버 PC의 폴더>", "candidate_ids": []}
   ```
3. 폰은 수집 실험실의 "지도·그래프·모델 업데이트"(또는 지도 도구 메뉴의 "지도 업데이트")로 받는다. 새 모델은 설치 다음 관측 창부터 쓰인다. 안내 중에는 업데이트가 잠긴다.

## 3. 폰에서 켜는 법

### 3.1 비교 표시 (GPS와 BLE를 함께)

1. 홈 2D 지도 오른쪽 위의 "지도 도구" 메뉴(＋)에서 **센서 수집**을 눌러 수집 실험실을 연다.
2. 모드에서 **"평가 · GPS 라벨"**을 고르고 **"선택한 모드 시작"**을 누른다.
3. 홈(또는 경로 미리보기)으로 돌아오면 2D 지도에 비교 카드와 표식이 보인다.
   - GPS는 원(기존 파란 점), BLE는 진회색 속 빈 마름모에 "BLE" 글자다. 둘을 점선으로 잇는다.
   - 카드에 두 위치 사이 거리(m)가 나온다. 단, GPS가 `VALID`이고, 출처가 `gps`이며 Mock이 아니고, GPS 측정 시각과 BLE 창 끝 시각의 차이가 5초 이하일 때만 숫자를 낸다. 아니면 사유만 보인다(GPS 없음 / 오래됨 / 불확실(±m) / 출처 아님 / 시각 차 N초).
   - BLE 추정이 없으면 "BLE 추정 없음"과 사유(모델 없음 / 맞는 지문 없음 / 최근 15초 추정 없음)가 나온다.
   - `uncertain`이면 마름모와 범위 원을 점선으로 그리고 라벨을 "BLE?"로 하며 사유(수신 센서 1개 / 범위 Nm)를 적는다.
4. 끄려면 실험실에서 **"수집 중지"**를 누른다.

- 비교 표시는 수집이 돌고 있고 모드가 `evaluation`일 때만 나온다. `collection` 모드에서는 추정은 하지만(후보 기록용) 지도에 표시하지 않는다. `guidance` 모드, 중지 상태, 안내 화면에서는 없다.
- 3D에서는 "BLE 비교는 2D 지도에서만 표시"라는 문구만 나온다.
- 지금 기본 지도에는 모델이 없으므로, 발행 전에는 "BLE 추정 없음 · 모델 없음"만 보인다.

### 3.2 수신 구역

- 홈과 경로 미리보기의 2D 지도 위쪽 컨트롤 줄("전체" 다음)에 있는 **"수신 구역"** 버튼으로 켜고, **"구역 끄기"**로 끈다. 기본은 꺼짐이다. 3D에서는 버튼이 없다. 안내 화면에는 없다.
- 켠 상태는 화면 회전에는 남지만 앱을 다시 시작하면 꺼짐으로 돌아간다(`rememberSaveable`).
- 색과 무늬(투명도 약 0.2, 캠퍼스 경계로 자름)

  | 구역 | 색 | 무늬 | 테두리 |
  |---|---|---|---|
  | 수신 가능 | 주황 E65100 | 채움만 | 실선 |
  | 불안정 | 노랑 F9A825 | 한 방향 빗금 | 파선 |
  | 미수신 | 빨강 C62828 | 교차 빗금 | 실선 |
  | 미조사 | 회색 9E9E9E | 점선 빗금 | 없음 |

- 미조사는 캠퍼스 경계 안에서 어느 도형에도 들지 않는 곳이다. `coverage`가 비어 있으면 경계 전체가 미조사이고 범례에 "수신 구역 자료 없음 · 전부 미조사"가 나온다. 지금 기본 지도가 이 상태다.
- 그리는 순서: 수신 구역 → 도로·건물·경로 → 현재 위치 → BLE 표식. 파란색(직접 경로·현재 위치)과 초록색(공유 경로)은 쓰지 않았다.

## 4. 중앙값 규칙 (RSSI 패턴)

폰은 A의 `android/.../RssiPattern.java`(aa548b5)를 그대로 쓴다: `BlePositionTracker`가 같은 세션·모드의 관측 목록과 창 끝으로 `RssiPattern.from(list, end)`을 부르고, 센서 ID→`rssi_median`만 KNN에 넘긴다. B 쪽 Kotlin 패턴 함수는 없다. PC(`ble_positioning.build_pattern`)는 같은 규칙을 Python으로 따로 구현했고, 아래 공용 시험 파일로 A와 같은지 확인한다.

| 항목 | 규칙 |
|---|---|
| RSSI 범위 (패턴 전 단계) | `-104 ≤ rssi ≤ 0`인 패킷만 남긴다. `server/knn/train.py`와 같은 값이다(사용자 결정). 폰 `RssiFilter.kt`의 `BLE_RSSI_MIN/MAX`와 `keepUsableRssi`, PC `ble_positioning.RSSI_MIN/MAX`와 `keep_usable_rssi`, 공용 시험 파일 `rssi_range`. 약한 패킷만 잡힌 센서는 미수신이 되고, 그런 센서만 잡힌 창은 `unknown`이다 |
| 창 범위 | `end − 10000 ≤ elapsed_ms ≤ end`, **양 끝 포함**. `elapsed_ms = elapsed_ns / 1_000_000`(정수 나눗셈, 버림) |
| 센서 ID | `SensorIdentity.normalize`로 정규화(opensrc1..5 별칭 포함). null이면 뺀다. Python은 같은 정규식을 `re.ASCII`로, 앞뒤 공백은 Java `trim()`처럼 U+0000~U+0020만 지운다 |
| 미수신 센서 | 패턴에서 뺀다. -105를 관측으로 저장하지 않는다(대입값은 KNN 계산 안에서만 쓴다) |
| `rssi_median` | 홀수 개면 가운데 값, **짝수 개면 가운데 두 값의 산술평균**. 실수 그대로 둔다(예: -65.5). BLE 경로 확인(`ble/RoutePattern.kt`)의 짝수 규칙과 같다 |
| `count` | 창 안의 수신 횟수 |
| `age_ms` | `end − 가장 최근 elapsed_ms` |
| 순서 | 센서 ID 순 |

- 폰은 같은 세션·모드의 관측을 고른 뒤 `keepUsableRssi` → A의 `RssiPattern.from` 순서로 부른다. A의 `RssiPattern`과 `android/`는 그대로다. PC 학습·평가(`train`, `evaluate-server-model`)도 창을 나눈 뒤 같은 단계에서 `keep_usable_rssi` → `build_pattern`을 부른다.
- 폰에서 창 끝(`end`)은 TeamBridge가 넘긴 목록에서 elapsed가 가장 큰 관측의 elapsed다. 그 관측이 범위 밖이라 빠져도 창 끝은 그대로다. A_HANDOFF는 `SystemClock.elapsedRealtime()`을 쓰라고 하지만, 받은 목록 기준이면 재생해도 결과가 같다. 같은 관측 목록과 같은 끝 시각이면 두 방법의 결과는 같다.
- PC 학습 도구는 창을 `[시작, 끝)`으로 나눈 뒤 같은 `build_pattern`을 부른다. 이웃한 창이 관측을 나눠 갖지 않는다.
- 같음을 지키는 시험: `KnnFixtureTest.patternCasesMatchFixture`(Kotlin)가 공용 파일의 `pattern_cases` 5경우마다 A의 `RssiPattern.from` 결과를 기대값과 비교하고(중앙값은 비트까지), Python `test_pattern_cases`가 같은 기대값으로 `build_pattern`을 검사한다. `BlePositionTrackerTest`는 짝수 중앙값과 창 양 끝이 걸린 관측으로 tracker 경유 결과를 확인한다.
- RSSI 거르기는 공용 파일의 `rssi_filter_cases` 3경우(-104는 남고 -105는 빠짐 / 같은 센서 -100과 -110이면 -100만 남음 / 약한 센서만 잡힌 창은 `unknown`)로 폰(`KnnFixtureTest`)과 PC(`test_ble_positioning`)가 같이 확인한다. 범위가 `train.py`와 같은지는 `test_server_knn_train`이 `train.py`의 창 함수로 확인한다.
- A가 RssiPattern 규칙(창 경계, 중앙값 등)을 바꾸면 KnnFixtureTest의 pattern_cases가 실패한다. 그때는 공용 시험 파일 tools/fixtures/knn_cases.synthetic.json과 Python 도구 tools/ble_positioning.py도 같이 바꿔야 폰과 PC가 같은 결과를 낸다.
- 창 끝을 `patternAt(elapsedRealtime())`처럼 현재 시각으로 바꾸면 결과가 달라지므로 tracker 시험(만료·세션 경계)을 다시 봐야 한다.

## 5. KNN과 폰 연결

### 5.1 계산 규칙

지시서 §2.4를 그대로 구현했다. `k`, `missing_rssi`, `max_distance_db`는 `model.json`에서 읽고 코드에 박지 않았다.

- 거리: 입력과 지문 중 한쪽이라도 수신한 센서만 비교. √(차이 제곱 합 ÷ 비교한 센서 수), dB.
- 이웃: 거리 ≤ `max_distance_db`(같으면 포함), 작은 순, 같으면 `fingerprints` 앞쪽 먼저, 최대 `k`개.
- 위치: 로컬 미터 좌표(R = 6,371,000, 기준점은 `map.json` `origin`)에서 가중치 1 ÷ (거리 + 1)로 평균하고 위경도로 되돌린다. 범위는 이웃까지 거리의 최댓값(최소 10m). 수신 센서 1개이거나 범위 > 50m면 `uncertain`.
- 폰과 PC는 같은 시험 파일(`tools/fixtures/knn_cases.synthetic.json`, 9경우)을 읽고, 좌표 0.5m·범위 0.1m 이내로 같다.

### 5.2 구성

| 파일 | 역할 |
|---|---|
| `BlePositioningBridge.kt` | 통합 앱의 유일한 `TeamBridge.Listener`. `CampusApplication.onCreate`에서 설치한다. 관측은 B로, `onHeading`은 D 자리로 비워 둔다 |
| `BlePositionTracker.kt` | 추정할지 판단, 모델 캐시, 화면용 상태(Android 의존 없음) |
| `BundleModelLoader.kt` | 설치된 묶음의 `model`·`map`(확장자 없음)을 읽는다 |

`android/`는 고치지 않았다. 어댑터는 `CollectionEngine`과 같은 패키지에 있어서 package-private인 `bridge`, `running`, `sessionId`, `releases`, `activeMode`를 읽는다.

**언제 추정하는가**
- 수집이 실행 중이고 관측의 mode가 `collection` 또는 `evaluation`일 때만 추정한다.
- `guidance`와 수집 중지 상태에서는 패턴, 모델 읽기, KNN, 제출을 모두 하지 않는다.
- 실험실의 "마지막 세션 재생"은 수집 중지 상태에서 돌기 때문에 추정하지 않는다.

**모델 읽기**
- 설치 폴더(`ReleaseInstaller.activeDirectory()`)의 `model`과, 기준점으로 쓰는 `map`의 `origin`을 읽는다.
- 관측 창마다(최대 1초에 1회) 설치 폴더를 확인하고, 바뀌었을 때만 다시 읽는다. 설치나 rollback 뒤 다음 창부터 새 모델이 쓰인다.
- 다음은 모두 "모델 없음"이다. 추정도 제출도 하지 않는다.
  - 묶음 없음, 파일 없음, 20MB 초과, JSON 오류, origin 없음, 지문 0개
  - 앱 묶음 검사는 통과했지만 KNN 파서가 거부한 모델(예: `missing_rssi`, `max_distance_db` 없음, `k`가 정수가 아님). 그래서 2.4의 PC 검사를 발행 전에 돌린다.

**결과(`PositionEstimate`)**
- `session_id`, `utc_ms`, `elapsed_ns`: 받은 창에서 `elapsed_ns`가 가장 큰 관측(같으면 목록의 뒤)의 값. 이 관측의 시각이 패턴 창의 끝이다.
- `status`, `latitude`, `longitude`, `uncertainty_m`: KNN 결과. `unknown`이면 좌표와 범위가 null인 채로 제출한다.
- `model_version`: `model.json`의 값. 파일에 없으면 null이다. 다른 값으로 채우지 않는다. 학습 도구가 내는 `model.json`에는 항상 들어 있다.
- 결과는 A의 `PositionSink`로 돌려준다. A의 sink는 실행 중이고, 후보 동의가 있고, guidance가 아니고, 세션이 같은 것만 `candidate_positions.jsonl`에 기록한다.
- **후보 제출**: 수집·비교 세션의 후보 제출에만 position_estimates로 포함되고, 안내 세션 제출은 source=gps인 점만 고르므로 BLE 추정이 들어가지 않는다. (근거: `CandidateClient.prepare`가 안내 세션이면 `source`가 `gps`인 줄만 고른다. B 결과에는 `source` 항목이 없다.)

**스레드**
- `TeamBridge`는 `CollectionEngine.inference`(단일 스레드)에서, 자기 모니터 밖에서 리스너를 부른다. 추정 계산은 모두 이 스레드에서 돈다. 큰 모델을 처음 읽을 때는 이 큐가 잠시 밀리지만 관측은 버려지지 않는다.
- 메인 스레드에서는 A의 sink 후처리, `BlePositioningBridge.current()`, `evaluationRunning()`만 돈다.
- 화면용 상태는 수집 중지, 세션 변경, 마지막 추정 후 15초 경과 때 `Inactive`로 지운다. TeamBridge는 패킷이 없으면 부르지 않으므로 이 만료가 필요하다.

**D와의 관계**
- `TeamBridge`의 리스너 자리는 하나뿐이다. 2026-12-10에 모든 로컬·원격 브랜치에서 `setListener`를 부르는 곳은 시험 코드뿐이었다.
- D가 방향을 받으려면 `setListener`를 다시 부르지 말고 이 어댑터의 `onHeading`에 연결한다(`docs/INTEGRATION.md` §5 "공용 어댑터 하나").

**안내와 분리한 방법**
- 화면용 타입(`BlePositionView`, `BleComparison`)은 안내 위치 타입(`MapFix`, `MapLocationState`)이 아니고, 서로 바꾸는 코드도 없다.
- `BleIsolationTest`: 허용 목록(`positioning/`, `CampusApplication.kt`, `BlePositioningBridge.kt`, `ui/map/BleComparisonSource.kt`) 밖의 소스(android/ 포함)가 BLE 추정 코드를 참조하면 실패한다. `ui/navigation/NavigationScreen.kt`가 BLE 레이어 이름을 참조해도 실패한다.

## 6. 학습·평가 규칙

이 절은 `tools/ble_train.py train`(B의 대조·평가용)의 규칙이다. 발행할 모델과 공식 오차는 `server/knn/train.py`가 만든다(§11). 두 도구의 차이도 §11에 적었다.

- **RSSI 범위**: 창을 나눈 뒤 패턴을 만들기 전에 -104~0 밖 패킷을 뺀다(§4). 뺀 관측 수를 보고서에 센다. 그 관측의 GPS 라벨은 정답 후보로 그대로 쓴다.
- **정답 위치**: 출처 `gps`, 정확도 20m 이내, 측정 후 3초 이내. `gps_provider`가 없는 옛 관측은 쓰지 않는다. 걸러 낸 관측은 사유별로 보고서에 센다.
- **세션 분할**: 창을 만들기 전에 세션 단위로 한다. 같은 세션은 한쪽에만 들어간다. `guidance`는 쓰지 않고 `collection`, `evaluation`만 쓴다.
  - 기본: SHA-256(session_id UTF-8)의 앞 8바이트(부호 없는 정수)가 2^64 × 0.2 미만이면 시험 세션. 다시 돌려도 같고, 세션이 늘어도 기존 배정은 바뀌지 않는다.
  - `--test-sessions`나 `--test-sessions-file`로 지정하면 그것이 우선한다. 보고서에 쓴 방법을 적는다.
- **모드 판정**: 관측과 수신 창에 같은 규칙(`record_mode`)을 쓴다. 문자열이면 대소문자를 무시해 비교하고(공백은 지우지 않는다), 문자열이 아니면 모드 없음으로 뺀다. 서버 `validate_record`가 관측 모드를 `lower()`로 검사해 `Collection`처럼 저장될 수 있기 때문이다. 서버 `validate_window`는 소문자 그대로만 받으므로 수신 창에는 결과가 같다.
- **창과 정답**
  - 수신 창 표본이 있는 세션: 수신 창 경계를 쓰고, 정답은 그 창에 붙은 GPS(출처 `gps`, 20m, 창 끝 2초 이내)다.
  - 수신 창 표본이 없는 세션: 첫 관측부터 겹치지 않는 10초 창. 정답은 관측 GPS(3초 규칙) 중 창 끝에 가장 가까운 것, 2초 이내. 스캔 상태를 모르므로 예측 가능 비율의 분모에서 빼고 오차 쌍에만 쓴다.
  - 학습 창: 정답이 있고, 1개 이상 수신했고, 수신 창이면 스캔이 10초 내내 정상(`interruption`=`none`, `scan_active_ms`=10000).
  - 시험에서 스캔이 멈췄던 수신 창은 분모에도 쌍에도 넣지 않는다.
  - 보고서에 창 방식(수신 창 경계 / 관측 기준 10초)별 창 수를 학습·시험 각각 적는다.
- **네 수치**
  - 오차 중앙값: 위치를 낸(`valid`/`uncertain`) 시험 창의 BLE–GPS 거리 중앙값. `valid`만의 중앙값도 함께 적는다.
  - 시험 세션 수.
  - 보행 시간: 시험 세션별 수신 창(없으면 관측) 범위의 합. 멈춘 구간과 뺀 창도 들어간다. 옆에 "평가에 쓴 창 시간"(채점한 시험 창 수 × 10초)을 함께 적는다.
  - 예측 가능 비율: 정상 스캔이고 `gps` 정답이 붙은 시험 수신 창 중 위치를 낸 창의 비율.
- 목표는 쌍 100개 이상에서 오차 중앙값 30m 이내다. 미달해도 안내에는 영향이 없다. 미달하면 측정값과 원인을 그대로 적는다. 수치를 좋게 하려고 자료를 고르거나 시험 세션을 학습에 섞지 않는다.

## 7. 수신 구역 규칙

- 격자: 한 변 25m, 원점은 `map.json` `origin`, 칸 = `floor(x/25), floor(y/25)`(로컬 좌표는 §5.1과 같은 R = 6,371,000).
- 셈에 넣는 표본: `interruption`=`none`, `scan_active_ms`=10000, `gps_provider`=`gps`, 정확도 ≤ 20m, `gps_age_ms` ≤ 2000, 캠퍼스 경계(`map.json` `boundary`) 안.
- 칸마다 먼저 맞는 것: 표본 5개 미만 → 미조사(도형 없음), 80% 이상 수신 없음 → `none`, 80% 이상 센서 2개 이상 → `available`, 나머지 → `unstable`. 비율은 정수 비교(`5·n ≥ 4·전체`)로 한다.
- `sensor_counts` 이름은 SensorIdentity 규칙으로 정규화하고 01~34 밖은 빼고 센다. 패킷 수 1 이상만 수신이다.
- 수신 창 표본의 `sensor_counts`에는 RSSI가 없어서 수신 구역에는 RSSI 범위(§4)를 적용할 수 없다. -104보다 약한 패킷도 수신으로 센다.
- 도형: 같은 구역의 칸을 가로 run으로 묶고, 같은 폭의 연속 행을 세로로 합친 직사각형. 꼭짓점 4개 `[lat, lon]`, 남서쪽부터 반시계, 소수 7자리. 순서는 구역(available, unstable, none) 다음 (iy, ix). 결과는 결정적이다.

## 8. 지시서와 다르게 정한 점과 이유

| 지시서 | 정한 것 | 이유 |
|---|---|---|
| §2.2 `rssi_median`은 "정수" | 실수 그대로(-65.5 등) | 짝수 개일 때 BLE 경로 확인과 같은 산술평균을 쓰면 정수가 아니고, A의 `RssiPattern`도 실수로 넘긴다(사용자 결정) |
| §2.2 "기준 브랜치에 이미 있으면 그것을 쓴다" | 폰은 A의 `RssiPattern.from`을 쓰고 B의 Kotlin 패턴 함수는 없앴다. 창 끝은 받은 목록의 최신 관측 시각 | 처음에는 B 쪽에 만들었으나, A의 `RssiPattern.java`가 기준 브랜치 `feature/app-main`에 있어 지시서대로 바꿨다(사용자 결정). PC는 Python 구현을 두고 공용 시험 파일로 A와 맞춘다 |
| §2.3 "서버와 앱이 `type`/`k` 검사" | 우리 출력이 앱 검사까지 통과하게 하고, 발행 전 PC 검사(§2.4)를 더했다 | 서버 `validate_release_assets`는 `type`/`k`를 보지 않는다 |
| §2.4 "수신한 센서" | 패턴에 있고 `sensor_order`에도 있는 센서만 센다 | `sensor_order` 밖 센서는 모델과 비교할 수 없으므로 세지 않고, 무시한 수를 보고서에 적는다(사용자 결정, 처음 계획 승인 때) |
| §2.4 미수신 판정 | 입력 쪽은 패턴에 있으면 값과 관계없이 수신(-105로 받아도 수신). 지문 쪽은 값이 `missing_rssi`와 **같으면** 미수신 | 지문에는 "미수신" 표시가 따로 없어 대입값으로만 구별된다(사용자 결정) |
| §2.5 정답 위치 | 수신 창이 있는 세션은 수신 창에 붙은 GPS(출처 `gps`, 정확도 20m 이내, 창 끝 2초 이내)를 정답으로 쓴다. 관측 3초 규칙은 수신 창이 없는 세션에만 쓴다 | 수신이 없던 창도 정답을 가져야 예측 가능 비율 분모에 넣을 수 있다(사용자 결정) |
| §2.5 예측 가능 비율 | 분모는 정상 스캔이고 위 정답 조건(`gps`·20m·2초)을 만족하는 수신 창이다. 수신 창이 없는 세션의 창은 분모에서 뺀다 | 수신 창이 없으면 스캔이 정상이었는지 알 수 없다(사용자 결정) |
| §2.6 정확도 20m만 | 수신 창 GPS 나이 2초 이하도 요구한다 | 수집 앱은 30초 지난 위치도 붙인다. 그대로 쓰면 25m 칸을 벗어날 수 있다(사용자 결정) |
| §2.4 수신한 센서는 중앙값을 쓴다 | 패턴을 만들기 전에 RSSI -104~0 밖 패킷을 뺀다(폰·PC 같은 단계) | 발행 모델을 만드는 `server/knn/train.py`가 같은 범위로 거르므로, 폰 입력을 모델이 학습한 입력과 같게 맞춘다(사용자 결정) |
| §3.2 "uncertain이면 그렇게 보이게" | 점선 마름모·점선 범위 원·"BLE?" 라벨과 사유 | 지시서는 방법을 정하지 않았다 |
| §3.2 두 위치 사이 거리 | GPS 조건(§3.1)을 만족할 때만 숫자를 낸다. 시각 차 5초 이하 | 오래되거나 불확실한 GPS와의 거리는 오해를 부른다(사용자 결정) |
| §3.5 `map.json`에 coverage를 넣은 사본 | 커밋된 `data/bundle/map.json`은 그대로 두고 `history_ble/coverage/`에만 쓴다 | 커밋된 파일을 바꾸면 기존 시험 2개가 깨진다. 실제 자료에서 나온 파일을 저장소에 넣지 않기 위해서도다 |
| 재생 | 실험실 "마지막 세션 재생"은 추정하지 않는다 | 수집 중지 상태에서 돈다(사용자 결정) |

**그 밖의 결정(작업 계획 (3)절과 단계별 사용자 결정)**
- 학습 창 중앙값이 `missing_rssi` 이하여도 바꾸지 않는다. 같은 값은 KNN에서 미수신으로, 더 낮은 값은 수신으로 읽힌다. 두 경우의 건수를 보고서 `limits`에 적는다(§10 한계). RSSI 범위(-104~0) 때문에 기본값 -105에서는 생기지 않고, `--missing-rssi`를 범위 안 값으로 줄 때만 생긴다.
- 모델이 없거나 지문이 0개면 추정하지 않는다(Python `None`, Kotlin `null`, 공용 시험 파일 `no_model`).
- `model_version`이 파일에 없으면 null로 둔다.
- 엔진은 앱 시작 때 만든다(스캔·GPS는 시작하지 않는다).
- 수신 구역 버튼은 `CampusMapPanel` 위쪽 컨트롤 줄에 두고, A의 "지도 도구" 메뉴는 고치지 않았다. A 파일(`CampusMapPanel.kt`, `MainActivity.kt`, `HomeScreen.kt`, `RoutePreviewScreen.kt`)은 줄 끝에 기본값 있는 인자를 덧붙이거나 새 줄을 넣는 방식으로만 고쳤다.
- 수신 구역 도형 중 쓸 수 없는 것(모르는 zone, 점 3개 미만, 범위 밖 좌표)은 앱이 읽을 때 빼고 지도는 그대로 읽는다. 앱 묶음 검사(`checkMap`)는 바꾸지 않았다.

## 9. 시험과 검증

| 곳 | 시험 | 내용 |
|---|---|---|
| `tools/` | `test_ble_positioning.py` | 공용 시험 파일 전부(KNN 9, 패턴 5, 센서 ID 20) |
| | `test_ble_train.py` | 세션 분할(누출 없음), 정답 조건(출처·20m·3초·provider 없음)과 경계값(관측 3000ms·수신 창 2000ms·정확도 20m는 쓰고 1ms 또는 20m보다 조금이라도 크면 뺌), 관측·수신 창 같은 모드 규칙과 서버 검사와의 일치, 멈춘 창, 분모, `fetch`의 토큰(환경 변수만)·건수 대조·리다이렉트 차단(로컬 HTTP 서버 두 개로 301/302/303/307/308을 다른 서버와 같은 서버로 보내 보고, 따라가지 않고 `HTTP 코드`로 멈추며 두 번째 요청이 없어 토큰이 다시 실리지 않음을 확인), `validate_release_assets` 통과, `train`이 네트워크 없이 돎(소켓 연결·이름 조회를 막고 시도 0건 확인, 막기가 실제 `fetch` 경로를 잡는지도 확인) |
| | `test_ble_coverage.py` | 네 구역 고정 자료, 80% 경계, 멈춘 창 제외, GPS 조건 경계값(20m·2000ms), 경계 밖, 직사각형 묶기, 출력이 coverage 말고 원본과 같음, `validate_release_assets` 통과, 소켓을 막은 채 실행 |
| | `test_b_bundle_fixture.py` | 앱 시험용 꾸민 묶음이 지금 도구 출력과 같은지 |
| | `test_server_knn_train.py` | `server/knn/train.py`(import만): 실제 서버 `Store`에 넣은 꾸민 자료로 낸 `model.json`이 `KnnModel.from_dict`와 `validate_release_assets`를 통과하는지, `predict`가 공용 시험 파일과 같은지, RSSI 범위가 공용 파일과 같은지. 알려진 차이(§11)는 지금 동작 그대로 시험으로 고정. `evaluate-server-model`: `Store` 페이지로 받은 자료로 `input_sha256` 일치, 자료가 달라지면 세션만 확인하고 한계를 적음, 시험 세션 누락·세션 겹침·다른 실행이면 멈춤, `periodic`·탐색용 표시, 보고서에 세션 ID 없음, 네트워크 없이 실행 |
| `campus-route` | `KnnFixtureTest` | 같은 공용 시험 파일. KNN 경우는 B의 추정기, 패턴 경우는 A의 `RssiPattern.from`, RSSI 거르기 경우는 `keepUsableRssi` → `RssiPattern.from` → 추정기로 검사. 범위 상수가 공용 파일과 같은지 |
| | `BundleModelLoaderTest`, `BlePositionTrackerTest`, `BlePositioningBridgeTest`, `BleIsolationTest` | 모델 없음, 모드·세션·만료, 실제 TeamBridge 경유, 안내와 분리 |
| | `BBundleFixtureTest` | 도구로 만든 꾸민 `model`·`map`이 실제 `checkBundle`/`loadBundle`을 통과하고 `Campus.coverage`가 맞는지 |
| | `BleComparisonReadoutTest`, `CoverageLayerTest` | 거리 표시 조건, 구역 판정 |

- 시험 자료는 모두 꾸민 것이고 이름(`synthetic`)이나 주석으로 밝혔다.
- 각 단계에서 규칙을 일부러 깨 시험이 실패하는지 확인했다(깨 본 규칙은 단계마다 10개 안팎이고, 결과가 같아지는 변이 1개 말고는 모두 시험이 실패했다).
- 마지막 전체 검증 결과는 `campus-route/docs/VALIDATION.md`의 B 절에 있다.

## 10. 하지 못한 것과 이유, 한계

**하지 못한 것**
- **실제 자료 평가, 수신 구역 산출, 묶음 폴더 만들기: 미실행.**
  - 이유: 서버의 `packet-2000` 파일(`model.json`, `report.json`), VPN 접속, 관리자 토큰이 필요하다. 이 작업에서는 서버 파일을 받지 않았다. 관리자 토큰과 서버 자료는 사용자가 직접 다루기로 해서 쓰지 않았다.
  - `fetch`는 꾸민 응답으로만 시험했다. 그래서 §13이 비어 있다.
  - 따라 할 순서는 §2 "따라 할 순서"에 있다.
- **기기 확인: 미검증.** 기기 없이 빌드와 JVM 단위 시험으로만 확인했다. 확인할 항목은 아래 표에 있다.
- **발행**: 지시서대로 하지 않았다(관리자 몫).
- **Kotlin 쪽 6단계 변이 확인**: 꾸민 묶음 시험의 Kotlin 쪽은 규칙을 깨 보는 확인을 하지 않았다(Python 쪽은 했다).
- PowerShell `Read-Host` 대화형 입력은 돌려 보지 않았다. 변환 줄은 더미 값으로만 확인했다.

**기기에서 확인할 항목 (모두 미검증)**

3~11은 공식 모델(`packet-2000`)이 든 묶음을 설치한 폰에서 본다. 지금 기본 묶음에는 모델과 수신 구역이 없어서 1·2만 확인할 수 있다.

| # | 항목 | 하는 법 | 기대 결과 |
|---|---|---|---|
| 1 | 모델 없음 표시 | 지금 기본 묶음으로 평가 모드 시작 | 2D 지도 카드에 "BLE 추정 없음 · 모델 없음"이 나오고 BLE 표식은 없다 |
| 2 | 수신 구역 자료 없음 | 2D 지도에서 "수신 구역" 버튼 | 경계 전체가 회색 점선 빗금이고, 범례에 "수신 구역 자료 없음 · 전부 미조사"가 나온다 |
| 3 | 묶음 설치 후 다시 읽기 | 실험실 "지도·그래프·모델 업데이트" 뒤 평가 모드 | 다음 관측 창부터 BLE 표식이 나온다. 후보 기록(`candidate_positions.jsonl`)의 `model_version`이 `packet-2000`이다 |
| 4 | 실제 BLE 수신 중 추정 | 센서가 있는 곳을 걸으며 평가 모드 | 마름모가 창마다 갱신된다. 수신 센서가 1개이거나 범위가 50m를 넘으면 점선 "BLE?"와 사유가 나온다 |
| 5 | 거리 표시 조건 | GPS가 좋은 실외와 나쁜 실내 | 조건(§3.1)을 만족할 때만 m 숫자가 나오고, 아니면 사유만 나온다 |
| 6 | 15초 만료 | 센서가 없는 곳으로 이동 | 15초 뒤 "최근 15초 추정 없음"이 나오고 표식이 사라진다 |
| 7 | 모드와 중지 | collection, guidance, 수집 중지, 3D 전환 | collection은 표시 없이 기록만 한다. guidance와 중지는 추정하지 않는다. 3D는 "BLE 비교는 2D 지도에서만 표시" 문구만 나온다 |
| 8 | 안내와 분리 | 평가 수집 중 길 안내 시작 | 안내 위치와 경로 진행이 BLE 추정을 따르지 않는다. 안내 화면에 BLE 표식이 없다 |
| 9 | 수신 구역 그림 | coverage가 든 묶음 설치 뒤 버튼 | 네 구역의 색·무늬·테두리가 §3.2와 같다. 캠퍼스 경계로 잘리고 도로·경로·현재 위치 아래에 그려진다 |
| 10 | 화면 | 좁은 화면, 회전, 백그라운드에서 복귀 | 버튼·카드·범례가 겹치거나 잘리지 않는다. 회전 뒤 구역 켬 상태가 남는다. 복귀 뒤 표시가 다시 갱신된다 |
| 11 | 부하 | 공식 모델로 평가 수집을 몇 분 | 화면이 끊기지 않고, 처음 모델을 읽는 동안 밀린 관측도 버려지지 않는다 |

**한계**
- 오차 평가는 BLE 추정과 GPS의 차이다. GPS 자체 오차가 섞여 있다.
- RSSI -104보다 약한 패킷은 폰·PC·`train.py` 모두 버린다. 아주 약하게라도 잡힌 센서는 미수신으로 처리된다. 수신 구역은 RSSI가 없어 이 범위를 적용하지 못한다(§7).
- 수신 구역 도형은 칸 단위라 캠퍼스 경계 밖까지 걸칠 수 있다. 화면에서는 경계로 자른다.
- 투영 반지름: 지도 `boundary`와 앱 투영은 R = 6,371,008.8, B 규칙은 6,371,000이다. 경계 안 판정 차이는 mm 수준이다.
- data/bundle/map.json이 바뀌면 test_b_bundle_fixture가 실패하므로, python tools/make_b_bundle_fixture.py로 시험 자료를 다시 만든다. Kotlin `BBundleFixtureTest`는 지도 버전 문자열과 패턴 34개를 고정해 두었다.

## 11. 확인 필요 항목

- **공식 모델은 서버 `periodic.py`의 `packet-2000/model.json`(k=7)으로 확정**(팀 결정, 2026-12-10). `periodic.py`가 `server/knn/train.py`를 `k=7`, `packet_limit=2000`으로 부른 결과다. 공식 오차는 같은 폴더의 `report.json` 값이다. B는 `server/`를 고치지 않고 `test_server_knn_train.py`로 `train.py` 결과를 확인한다. `ble_train.py train`은 대조·평가용으로 남는다.
  - 확인된 것: `train.py`의 `model.json`은 B의 KNN 파서와 `validate_release_assets`를 통과한다. `predict`는 공용 시험 파일 9경우 중 7경우에서 폰·PC와 같다. 시험은 k=3으로 돌렸다. 폰·PC는 `k`를 `model.json`에서 읽으므로 k=7도 같은 코드로 읽는다. 실제 `packet-2000` 파일로는 확인하지 않았다(미실행).
  - 처리한 차이(사용자 결정): ① RSSI가 -104보다 약한 관측을 중앙값 전에 버린다 → 폰·PC도 같은 범위로 패턴 전에 거른다(§4). ② 입력 값이 `missing_rssi`(-105)이면 미수신으로 본다(폰·PC는 패턴에 있으면 수신). 공용 시험 파일의 -105 경우에서 범위가 12.26m와 12.14m로 0.1m 허용 밖이다 → ①의 거르기로 실제 패킷에서는 -105 중앙값이 생기지 않는다. KNN 단계 규칙 차이는 시험으로 남겨 두었다. ⑥ 보고서에 보행 시간과 지시서 정의의 예측 가능 비율이 비어 있다 → `ble_train.py evaluate-server-model`이 같은 모델·시험 세션으로 채운다(§2.2).
  - 남은 차이(그대로 둠): ③ 지문이 0개면 `unknown`과 같은 `None`을 낸다(폰·PC는 "모델 없음"). `periodic.py`는 이런 `model.json`을 지운다. ④ `collection`만 쓴다(지시서는 `evaluation`도). ⑤ 창은 utc 10초 슬롯, 세션은 seed 셔플로 나눈다. ⑦ `report.json`의 `deployable`이 늘 `false`다. ⑧ `packet-2000`은 rowid 순 앞 2000건(collection)만 쓴다. 그 뒤에 모인 자료는 공식 모델과 공식 오차에 들어 있지 않다.
- 실제 자료 평가, 수신 구역, 묶음은 미실행이다(§2 "따라 할 순서", §14).
- `PositionEstimate.status`(`valid`/`uncertain`/`unknown`)와 `uncertainty_m`의 뜻을 B는 지시서 §2.4대로 정했다. `docs/INTEGRATION.md:106`은 "B·D가 합의해야 한다"고 적었으므로 D와 확인이 필요하다.

## 12. 다른 문서와 맞지 않는 점 (고치지 않고 기록)

다른 팀원의 문서이므로 고치지 않았다.

- 팀 문서가 BLE를 안내 위치에 쓰는 것을 전제로 한다. 지시서는 안내에 GPS만 쓴다.
  - `docs/INTEGRATION.md:64`: `guidance` 모드의 용도를 "GPS 없이 B의 위치 추정·D 연동"으로 적었다.
  - `docs/INTEGRATION.md:68`, `README-AE.md:40`: "BLE를 실제 위치 추정에 사용하므로" 안내 모드에서도 위치 권한을 요청한다고 적었다.
  - `campus-route/docs/D2_INTEGRATION.md:39`: 지도 위치가 "B의 BLE 융합 결과가 아니다"라며 융합을 나중 일로 둔다.
- `docs/INTEGRATION.md:87`: "TeamBridge 내부 동기화 구간에서 콜백을 호출한다"고 적었다. 실제 코드(`TeamBridge.accept`)는 모니터 밖에서 호출한다.
- `docs/INTEGRATION.md:68`: 위치 라벨을 30초·100m로 쓴다. B 학습·평가는 지시서대로 `gps`·20m·3초(수신 창은 2초)로 더 엄격하게 거른다.
- `docs/A_HANDOFF.md:3`: B가 `patternAt(SystemClock.elapsedRealtime())`을 쓴다고 적었다. B는 받은 목록과 그 최신 관측 시각으로 `RssiPattern.from`을 부른다(§4).
- 팀 데이터 계약 문서에 `gps_provider`가 없다(코드에는 있다). 옛 자료는 provider가 없어 정답에서 빠진다(지시서와 같다).
- 지시서 §2.3은 서버도 `type`/`k`를 검사한다고 했지만 `server/api.py` `validate_release_assets`는 하지 않는다. server/README.md("B/C 파일 내부 스키마의 의미적 호환성 검사는 팀이 추가")와는 맞는다.

## 13. 실제 자료 결과 (돌린 뒤 채운다)

> **미실행.** 이유와 순서는 §2 "따라 할 순서"에 있다. 아래는 빈 자리다. 세션 ID·기기 ID는 옮기지 않는다.
>
> - 공식 오차와 쌍 수: `history_ble/server/packet-2000/report.json`의 `median_error_m`, `predicted_windows`
> - 보행 시간, 예측 가능 비율, 폰 규칙 기준 오차, 같은 자료 확인 방법, 한계: `history_ble/server_eval/report.md`(`packet-2000`에서는 "세션만 확인"과 참고값 표시가 붙는다, §2.2)
> - 수신 구역: `history_ble/coverage/summary.md`
> - `ble_train.py train`의 대조 결과를 적으려면 대조용이라고 따로 표시한다.

| 항목 | 값 |
|---|---|
| 자료를 받은 날짜 | (미실행) |
| 받은 관측 / 수신 창 표본 건수 | (미실행) |
| 공식 모델(`model_version`, `k`) | (미실행. 정해진 값: `packet-2000`, 7) |
| 같은 자료 확인 방법(input_sha256 일치 / 세션만 확인) | (미실행) |
| 학습 세션 수 / 시험 세션 수 | (미실행) |
| 지문 수 / 센서 수 | (미실행) |
| **오차 중앙값**(공식, `report.json`) (쌍 수) | (미실행) |
| 폰 규칙 기준 오차 중앙값 (쌍 수, 참고값) | (미실행) |
| **시험 세션 수** | (미실행) |
| **보행 시간** (평가에 쓴 창 시간) | (미실행) |
| **예측 가능 비율** | (미실행) |
| 목표(쌍 100개 이상, 중앙값 30m 이내) 달성 | (미실행) |
| 걸러 낸 관측과 이유 | (미실행) |
| `evaluate-server-model` 보고서의 한계 | (미실행) |
| 수신 구역: 센 표본 / 받은 창, 경계 밖 표본 | (미실행) |
| 수신 구역: 구역별 칸 수 / 도형 수 | (미실행) |
| 목표 미달이면 원인 | (미실행) |

## 14. 남은 일

| # | 일 | 상태 | 필요한 것 | 참고 |
|---|---|---|---|---|
| 1 | 서버 `packet-2000`의 `model.json`·`report.json` 받기 | 미실행 | 서버 PC 접근(VPN) | §2.0 |
| 2 | 수집 자료 받기(`fetch`) | 미실행 | VPN, `ADMIN_TOKEN` | §2.1 |
| 3 | `evaluate-server-model`로 네 수치 채우고 §13에 옮기기 | 미실행 | 1, 2 | §2.2, §13 |
| 4 | 수신 구역 산출하고 §13에 옮기기 | 미실행 | 2, 발행할 `map.json` | §2.3, §13 |
| 5 | 묶음 폴더 만들기와 발행 전 검사 | 미실행 | 1의 `model.json`, 4의 `map.json` | §2.4 |
| 6 | 관리자 발행 | 미실행(관리자 몫) | 서버 PC, `ADMIN_TOKEN` | §2.5 |
| 7 | 기기 확인 11항목 | 미검증 | Android 기기. 1·2번 항목은 지금 묶음, 나머지는 6의 묶음 | §10 |
| 8 | `status`·`uncertainty_m` 뜻을 D와 확인 | 확인 필요 | D | §11 |
| 9 | 다른 팀 문서의 어긋난 점 알리기 | 기록만 함 | 각 문서 담당 | §12 |

선택(하지 않아도 1~6은 된다)
- `evaluate-server-model`이 `packet-N`의 `input_sha256`도 재현하게 하기. 관리자 API는 rowid 내림차순으로 준다. 그래서 받은 관측을 뒤집고 mode가 정확히 `collection`인 앞 N건을 잡으면 같은 입력이 될 수 있다. 다만 보존 기간 삭제가 없어야 맞고, 실제 자료로 확인하지 않아서 넣지 않았다.
- Kotlin 쪽 꾸민 묶음 시험의 규칙 깨 보기(§10).
