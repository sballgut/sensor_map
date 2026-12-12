# E 역할: 팀 서버 뼈대

Python 3.10 이상 표준 라이브러리(`ThreadingHTTPServer`, `sqlite3`)만 사용하는 실행 가능한 참고 서버입니다. 설치할 외부 패키지가 없습니다. 이 서버가 저장하는 것은 앱이 실제로 수집한 관측이며, 공용 센서 서버와 별도입니다. 공용 `/sensor/sensing/`을 호출하지 않습니다.

## 실행

서버 폴더에서 PowerShell로 실행합니다. 두 토큰은 서로 다른 임의의 긴 값으로 지정하세요.

```powershell
$env:APP_TOKEN = '여기에-앱-전용-토큰'
$env:ADMIN_TOKEN = '여기에-별도의-관리자-토큰'
python api.py --host 127.0.0.1 --port 8080 --data data
```

같은 Wi-Fi의 실제 휴대폰으로 연결할 때는 `--host 0.0.0.0`으로 실행하고 앱에 `http://서버PC의LAN주소:8080` 및 APP_TOKEN을 입력합니다. 필요하면 PC 방화벽에서 해당 포트의 사설 네트워크 접근을 허용합니다. Android 에뮬레이터에서는 일반적으로 호스트 주소 `10.0.2.2`를 사용합니다.

`http://127.0.0.1:8080/admin`에서 관리자 토큰을 입력하면 후보 목록·상세 근거·검토 이력을 보고 검토/승인/거절/철회를 할 수 있습니다. 토큰은 브라우저 저장소에 보관하지 않습니다. 관리자 토큰은 앱에 넣지 마세요.

이 코드는 로컬/LAN 통합 시험용입니다. 인터넷에 운영 배포할 때는 TLS, 계정별 권한, 토큰 회전, 요청 제한, DB 백업, 운영 로그 및 서비스 실행 관리가 추가로 필요합니다. 라즈베리파이 설치 절차와 설치 기록은 [deploy/raspberry-pi/README.md](../deploy/raspberry-pi/README.md)에 있습니다.

## API 계약

### 관측 배치

`POST /v1/observations/batch`, 헤더 `Authorization: Bearer APP_TOKEN`

```json
{
  "batch_id": "고유한-배치-UUID",
  "records": [{
    "record_id": "고유한-관측-UUID",
    "session_id": "수집-세션-UUID",
    "device_id": "설치별-가명-UUID",
    "sensor_id": "sensor 07",
    "rssi": -63,
    "raw_hex": "001122",
    "utc_ms": 1790000000000,
    "elapsed_ns": 5000000000,
    "mode": "guidance",
    "parse_status": "length_mismatch",
    "gps_lat": null,
    "gps_lon": null
  }]
}
```

위 예시는 계약 설명용이며 실제 센서 데이터가 아닙니다. 한 배치는 1~200건입니다. `sensor_id`는 식별 실패 시 null을 허용합니다. `raw_hex`는 서비스 데이터가 없으면 빈 문자열을 허용합니다. 손상 패킷도 RSSI와 parse_status를 보존합니다. mode는 guidance/collection/evaluation이며 대소문자를 구분하지 않고 검증합니다. guidance 관측에 GPS 값을 포함하려면 수집 시 candidate_consent가 true여야 합니다. collection/evaluation도 아직 위치를 얻지 못한 관측은 GPS null을 허용합니다.

추가 필드(광고 이름, MAC, 환경값, 방향 상태, GPS 정확도, 기준 지점 등)는 원본 JSON에 함께 저장됩니다. 숫자의 NaN/Infinity는 허용하지 않습니다. UTC epoch는 ms, 단조 시각은 ns이며 sensor timestamp 단위와 구분하세요.

```json
{
  "batch_id": "고유한-배치-UUID",
  "results": [
    {"record_id": "고유한-관측-UUID", "status": "stored"}
  ]
}
```

- `stored`: 새 레코드 저장 완료.
- `duplicate`: 같은 record_id의 내용이 완전히 동일해 기존 1건을 유지.
- `error`: 유효성 오류 또는 같은 record_id의 내용 충돌. 오류 문자열도 반환.
- ACK를 잃으면 같은 배치 ID와 같은 내용을 재전송해도 기존 응답을 반환합니다. 다른 배치 ID로 같은 관측을 재전송해도 중복 저장하지 않습니다.
- 같은 batch_id의 내용을 바꾸면 HTTP 409입니다. 오류를 수정해 다시 보낼 때는 새 배치 ID를 사용하세요. 이미 저장된 record_id의 측정 내용은 바꿀 수 없습니다.
- 클라이언트는 자기 배치에 속한 record_id 중 stored/duplicate로 명시된 것만 완료 처리해야 합니다.

### 수신 창 전송 (API-16)

앱은 수집·비교 모드에서 10초마다 표본을 별도 SQLite 대기열에 넣습니다. 관측이 없더라도 정상 스캔 중이었다면 `packet_count: 0`인 표본이 생깁니다. 스캔 시간은 앱에서 스캔을 시작·정지한 단조 시각으로 계산합니다. OS가 내부적으로 BLE 수신을 제한한 시간은 이 값으로 구별할 수 없습니다.

앱 토큰으로 `POST /v1/scan-windows/batch`에 다음 형식으로 보냅니다. 아래 값은 시험용입니다.

```json
{
  "batch_id": "batch-example-1",
  "windows": [{
    "window_id": "window-example-1", "session_id": "session-example", "device_id": "device-example",
    "mode": "collection", "start_utc_ms": 1795400010000, "end_utc_ms": 1795400020000,
    "start_elapsed_ns": 5133000000000, "end_elapsed_ns": 5143000000000, "scan_active_ms": 10000,
    "packet_count": 0, "sensor_counts": {}, "gps_lat": null, "gps_lon": null,
    "gps_accuracy": null, "gps_age_ms": null, "interruption": "none"
  }]
}
```

- 모드는 `collection`, `evaluation`을 허용합니다. 안내 모드의 표본은 해당 행에 오류를 반환합니다.
- 표본 길이는 단조 시각 기준 10초입니다. 스캔을 다시 시작한 구간은 `scan_restart`로, 세션이 도중에 끝난 마지막 창은 중단 사유와 실제 활성 시간으로 기록합니다. 센서 식별에 실패한 패킷도 총수에 포함되므로 센서별 합이 총수보다 작을 수 있습니다.
- 폰은 창 끝 시각 기준 30초 이내, 정확도 100m 이내인 최근 위치에 `gps_age_ms`를 붙입니다. 위치가 없으면 GPS 값은 null입니다. 이 기준은 자료 보관용입니다. 수신 구역의 최소 표본 수와 공간 단위는 팀 합의 후 적용합니다.
- 한 묶음은 1~200개입니다. 응답의 `results`에는 `window_id`와 `stored`, `duplicate`, `error` 중 하나가 담깁니다. 앱은 자신이 보낸 창의 저장·중복 응답만 완료로 표시합니다. 서버 버전이 낮아 404가 돌아와도 폰의 대기열과 수신 창 CSV는 유지됩니다.

### 관리자 수신 창 조회 (API-18)

`GET /v1/admin/scan-windows`에 `Authorization: Bearer ADMIN_TOKEN` 헤더를 보내면 최근 저장한 수신 창부터 최대 50건을 조회합니다. 응답의 `total`은 전체 저장 건수이며, 각 행에는 서버 수신 시각 `received_ms`와 API-16에 저장된 원본 `window`가 들어갑니다. 패킷이 0개인 창도 포함합니다.

`next`가 문자열이면 `GET /v1/admin/scan-windows/before/{next}`로 다음 쪽을 조회합니다. 마지막 쪽에서는 `next`가 `null`입니다. 관리자 인증에 실패하면 401, 잘못된 커서에는 400을 반환합니다.

### 후보 제출

`POST /v1/candidates`, APP_TOKEN 필요.

11월 29일 GPS 경로 제출에는 제출 UUID, 동의 시각(consent_at_ms), 제목(title), 목적지(destination_id), 지도 버전(map_version), GPS 기록점 2~5,000개가 필요합니다. BLE 근거가 없으면 evidence_record_ids에 빈 배열을 보냅니다. 정확도가 30m 이하면 valid, 30m 초과 50m 이하면 uncertain이며 10초를 넘는 공백 뒤에는 segment를 올립니다. description은 생략할 수 있습니다.

아래 예시는 기존 앱의 BLE 근거 제출 형식입니다.

```json
{
  "consent": true,
  "client_submission_id": "631f3e6e-82f9-4b7f-b31a-7d8492864e23",
  "session_id": "수집-세션-UUID",
  "description": "새 보행로로 추정되는 구간과 현장 설명",
  "evidence_record_ids": ["서버에-저장된-관측-UUID"],
  "position_estimates": [{"utc_ms": 1790000000000, "latitude": 36.62, "longitude": 127.45, "uncertainty_m": 20, "model_version": "B팀원-모델버전"}],
  "photo_refs": ["팀이 관리하는 사진의 참조 경로"]
}
```

응답은 `{candidate_id,status:"submitted"}`입니다. 명시적 동의가 필요하며 모든 근거 레코드는 서버에 존재하고 같은 session_id이며 관측 당시 `candidate_consent:true`여야 합니다. 제출 시에만 동의했다고 과거 비동의 기록을 근거로 사용할 수 없습니다. position_estimates는 최대 5,000개 객체, photo_refs는 최대 50개 문자열 참조(각 2,048자)를 허용합니다. NaN/Infinity는 허용하지 않습니다. 사진 바이너리 업로드·보관 및 지도상 미리보기는 이 뼈대에 포함하지 않았습니다. 위치 추정·불확실성은 B가 실제 생성한 값을 연결해야 하며 서버가 임의로 만들지 않습니다.

새 앱은 세션 후보를 처음 제출할 때 UUID와 본문을 폰에 함께 저장합니다. 수집을 끝내고 그 세션의 모든 관측에 저장·중복 응답을 받은 뒤 전송합니다. `GET /health`의 `candidate_submission_idempotency`가 `true`면 서버가 이 방식을 지원합니다. 서버가 먼저 업데이트되어 있어야 합니다.

같은 ID와 같은 내용으로 재요청하면 처음의 `candidate_id`와 현재 검토 상태가 반환됩니다. 같은 ID에 다른 내용을 보내면 409입니다. ID를 생략하는 기존 앱의 요청은 매번 새 후보를 만듭니다. 새 앱에서 POST 후 응답을 받지 못하면 ‘결과 모름’으로 보관하며, 저장한 후보를 선택해 같은 내용으로 다시 전송할 수 있습니다.

### 내 제출 확인과 철회 (API-21, API-22)

두 POST 모두 앱의 Bearer APP_TOKEN으로 인증한다. 관리자 토큰이나 토큰 누락은 401이다. ID는 URL에 넣지 않는다. 기기별 계정 인증은 없으며 제출 때 만든 `client_submission_id`를 아는 사람이 조회·철회할 수 있다. 앱은 같은 값을 세션 ID에도 사용하므로 로그, 분석 도구, 공유 화면에 노출하지 않는다. 관리자용 `candidate_id`는 조회 키가 아니다.

**API-21** `POST /v1/candidates/status`

```json
{"client_submission_ids":["example-a","example-b"]}
```

```json
{"submissions":[{"client_submission_id":"example-a","candidate_id":"c-1","status":"approved","reason":"검토 완료","updated_ms":1796000000000,"route":{"route_id":"r-1","status":"active"}}],"unknown":["example-b"]}
```

- 비어 있지 않은 문자열 1~50개를 배열로 보낸다. 잘못된 입력은 400이다. 중복은 첫 항목만 유지하며 각 배열은 요청 순서를 따른다. 읽기 전용이며 제목·설명·좌표는 반환하지 않는다.
- 사유와 UTC 밀리초는 마지막 검토 이력을 따른다. 이력이 없으면 null과 제출 시각을 반환한다. 최초 제출 이력도 포함한다.
- 제출은 submitted → under_review → approved 또는 rejected로 이동한다. 공유 경로 생성만으로는 approved가 바뀌지 않는다. 지도 묶음 발행 시 포함된 승인 제출이 published가 된다. 철회는 withdrawn이다.
- route는 active 우선, 그다음 가장 최근 생성한 withdrawn이다. needs_review는 제외하고 둘 다 없으면 null이다. null은 현재 공유 가능하다는 뜻이 아니다.

**API-22** `POST /v1/candidates/withdraw`

```json
{"client_submission_id":"example-a","reason":"잘못 기록함"}
```

```json
{"candidate_id":"c-1","status":"withdrawn","deployment_action_required":false,"withdrawn_route_id":"r-1"}
```

- 사유는 최대 2,000자이며 생략 시 `withdrawn by submitter`다. ID 누락·형식 오류와 사유 오류는 400, 모르는 ID는 404다.
- 모든 미철회 상태에서 관리자와 같은 트랜잭션으로 연결된 경로까지 철회한다. 이력의 actor는 app이다. 관리자 철회는 admin을 유지한다. 이번에 철회한 공개 경로가 없으면 withdrawn_route_id는 null이다. 재요청은 새 이력을 만들지 않는다.
- published에서 철회했다면 재요청에도 deployment_action_required가 true다. 관리자가 별도로 기존 배포 묶음을 점검한다.

### GPS 자동 공개 패치 확인

`server/deployments/20261201-gps-auto-publish.patch`는 승인 시 검증에 통과한 GPS 기록점을 곧바로 공유 경로로 만든다. 저장소의 api.py에는 이 변경이 없다. 승인과 관리자 경로 생성은 별도 단계다. 운영 장비에서 다음 명령으로 확인한다.

```sh
systemctl show sensorae-server -p ExecStart
grep -nE 'def (_publish_gps|publish_approved_gps)|self[.]_publish_gps[(]' /opt/sensorae-server/api.py
```

실제 실행 경로가 다르면 해당 파일을 확인한다. 함수와 승인 처리 호출이 함께 있으면 저장소 코드로 교체할 때 자동 공개가 중단된다. 기존 공개 경로는 유지된다. 팀이 정책을 정한 뒤 배포한다. 자세한 절차는 [E 인수인계](../docs/E_HANDOFF.md)를 참조한다.

### 공유 경로 생성과 조회

현재 발행된 지도 묶음의 `graph.json`, `destinations.json`, `map.json`에 동일한 지도 버전이 있어야 합니다. 관리자 화면에서 승인된 제출을 선택하고 출발 위치와 현장에서 확인한 지점 ID 배열 또는 좌표선을 입력하세요. 지도 위 경로에는 묶음 이름과 별개인 지도 버전을 입력합니다.

- 관리자 `POST /v1/admin/routes`는 검증한 경로를 저장하며, 같은 제출에 공개 중인 경로가 있으면 그 ID를 반환합니다.
- 앱 `GET /v1/routes`는 공개 경로 요약과 철회된 ID를 반환합니다. `GET /v1/routes/{route_id}`는 선택한 공개 경로의 지점 또는 좌표를 입력 순서로 반환합니다.

### 후보 검토 API

아래 API는 `Authorization: Bearer ADMIN_TOKEN`이 필요합니다.

- `GET /v1/admin/candidates`는 최근 제출 순으로 후보 목록을 반환합니다. 각 행의 `title`과 `destination_id`는 제출 시 저장한 값이며 이름 없는 기존 제출은 두 필드 모두 null입니다.
- `GET /v1/admin/candidates/{id}`: 제출 근거·사진 참조·전체 검토 이력.
- `POST /v1/admin/candidates/{id}`: `{status,reason}`. 사유 필수.
- 정상 흐름: submitted → under_review → approved 또는 rejected.
- rejected → under_review 재검토 가능.
- published는 패키지 발행 때만 전환 가능. UI 상태 변경만으로 발행할 수 없음.
- submitted/under_review/approved/rejected/published → withdrawn 철회 가능. 이력은 남음.
- 이미 발행한 후보를 철회하면 `deployment_action_required:true`를 반환합니다. 실제 경로에서 없애려면 수정 패키지 발행 또는 이전 버전 복구를 별도로 수행해야 합니다.

후보는 자동 승인하거나 서로 합치지 않습니다. 실제 길인지, 건물을 관통하는지, 출입 제한이 있는지는 C/E의 검토가 필요합니다.

### 배포와 롤백

`POST /v1/admin/releases`, ADMIN_TOKEN 필요:

```json
{
  "version": "2026-11-24-v1",
  "compatibility": 1,
  "source_dir": "C:/SensorPackages/approved-v1",
  "candidate_ids": ["승인된-후보-ID"]
}
```

source_dir는 **서버 PC**의 폴더이며 다음 네 파일이 필요합니다.

- map.json: 오프라인 지도/표시 자산의 합의된 JSON 표현
- graph.json: C가 검토한 보행 그래프
- destinations.json: C가 만든 목적지
- model.json: B가 제공한 모델 및 전처리 정보의 합의된 JSON 표현

발행할 때 JSON 문법·파일 존재·파일당 20MiB 제한·compatibility와 아래 RF-65의 구조를 검사합니다. 지도 이용 허가, 보행 가능성, 추론 정확성은 검사하지 않습니다. 실제 자산은 포함하지 않았습니다. 테스트용 자산은 테스트 중에만 임시 생성합니다.

최초 패키지는 candidate_ids를 빈 배열로 제출할 수 있습니다. 후보를 연결한다면 모두 approved여야 합니다. 승인된 후보를 파일에 실제 반영하는 작업은 C의 책임이며 서버는 그래프를 자동 생성하지 않습니다.

발행은 임시 폴더에 복사 → SHA-256 생성 → 불변 버전 폴더로 이동 → DB의 현재 버전 갱신 순서입니다. 동일 버전 덮어쓰기는 거부합니다. 복사 또는 검사 실패 시 이전 current는 유지합니다. 비정상 종료로 고아 버전 폴더가 생겨도 기존 current를 변경하지 않으며 해당 버전 이름을 재사용하지 마세요.

`GET /v1/releases/current` 응답 예시:

```json
{
  "version": "2026-11-24-v1",
  "compatibility": 1,
  "assets": [{"name":"graph","url":"/v1/assets/2026-11-24-v1/graph.json","sha256":"실제64자리해시","size":1234}]
}
```

실제 응답에는 map/graph/destinations/model 네 항목이 있습니다. name에는 확장자가 없으며 URL은 동일 서버의 상대 경로입니다. manifest 조회와 `/v1/assets/{version}/{file}` 다운로드는 읽기 전용이고 토큰 없이 가능합니다. 초기에는 발행 자산이 없어 404를 반환합니다.

`POST /v1/admin/releases/rollback`에 `{version,reason}`을 보내면 기존 불변 버전의 해시를 재검사하고 current를 바꿉니다. 손상된 버전으로는 롤백하지 않습니다. rollback은 배포 포인터를 바꾸고 공개 중인 지도 위 공유 경로를 다시 검사합니다(RF-53). 과거 후보의 published 검토 이력은 지우지 않습니다. 클라이언트의 안내 중 버전 고정은 Android ReleaseInstaller 쪽에서 담당합니다.

## 테스트

```powershell
python -m unittest -v
```

계약 시험은 임시 DB에서 일반 관측 저장·중복 처리, 동의 세션 제출·검토·승인과 비동의 제출 거부를 확인합니다. 후보의 동시 재전송·기존 DB 마이그레이션, 수신 창의 개별 응답과 빈 창 저장도 검사합니다.

API 로직 시험은 실제 임시 SQLite/파일을 사용합니다. HTTP 처리기는 메모리 스트림을 통해 실제 HTTP 요청 프레임을 파싱해 health, admin HTML, 인증 거부, 배치 저장/중복 ACK, 후보 제출·상세 응답을 확인했습니다. 별도의 루프백 시험은 127.0.0.1의 임시 포트로 서버를 띄워 같은 흐름을 검증하며, 실행 환경이 소켓 접근을 명시적으로 거부할 때만 skip합니다. 실제 휴대폰 HTTP 연결, 운영 서버 배포, 브라우저 화면 시각 검증은 별도 수행해야 합니다.

## 데이터 파일

`--data` 폴더 아래 sensor.db와 releases가 생성됩니다. observations, batches, scan_windows, scan_window_batches, candidates, reviews, routes, releases, settings, deployment_history 테이블을 사용합니다. 원시 관측은 가명 기기 ID로 저장하지만 GPS·MAC·후보 설명 등은 여전히 민감할 수 있으므로 팀의 수집 동의와 보관 정책에 맞게 운영하세요. 앱 키/관리자 키 자체를 DB 레코드에 넣지 않습니다.

RF-65 발행 검사는 복사할 파일 내용으로 그래프 양 끝과 목적지의 노드 참조, 세 지도 파일의 버전 일치, 모델의 센서 순서와 각 RSSI 배열의 길이를 확인합니다. 위반하면 HTTP 400을 반환하고 기존 배포 버전과 후보 상태를 유지합니다.
