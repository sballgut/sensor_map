# B(위치추정) 인계 문서 — 작성 중

> 4단계(PC 학습·평가 도구)까지의 내용이다. 도구 실행 순서, 비교 표시·수신 구역 켜는 방법, 중앙값 규칙 등은 이후 단계에서 채운다.

## 폰 연결 (TeamBridge)

**구성**

| 파일 | 역할 |
|---|---|
| `campus-route/.../com/example/sensorae/BlePositioningBridge.kt` | 통합 앱의 **유일한** `TeamBridge.Listener`. `CampusApplication.onCreate`에서 설치한다 |
| `campus-route/.../positioning/BlePositionTracker.kt` | 추정할지 판단, 모델 캐시, 화면용 상태(Android 의존 없음) |
| `campus-route/.../positioning/BundleModelLoader.kt` | 설치된 묶음의 `model`·`map`을 읽는다 |

`android/`는 고치지 않았다. 어댑터는 `CollectionEngine`과 같은 패키지에 있어서 package-private인 `bridge`, `running`, `sessionId`, `releases`를 읽는다.

**언제 추정하는가**
- 수집이 실행 중이고 관측의 mode가 `collection` 또는 `evaluation`일 때만 추정한다.
- `guidance`와 수집 중지 상태에서는 패턴, 모델 읽기, KNN, 제출을 모두 하지 않는다.
- legacy 화면의 "마지막 세션 재생"은 수집 중지 상태에서 돌기 때문에 추정하지 않는다(사용자 결정).

**모델 읽기**
- 설치 폴더(`ReleaseInstaller.activeDirectory()`)의 `model`과, 기준점으로 쓰는 `map`의 `origin`을 읽는다.
- 관측 창마다(최대 1초에 1회) 설치 폴더를 확인하고, 폴더가 바뀌었을 때만 다시 읽는다. 설치나 rollback 뒤 다음 창부터 새 모델이 쓰인다.
- 다음은 모두 "모델 없음"이 된다. 이때는 추정도 제출도 하지 않는다.
  - 묶음 없음, 파일 없음, 20MB 초과, JSON 오류, origin 없음, 지문 0개
  - 앱 묶음 검사는 통과했지만 KNN 파서가 거부한 모델(예: `missing_rssi`, `max_distance_db` 없음, `k`가 정수가 아님)
- 앱의 묶음 검사(`MapBundle.checkModel`)는 이런 모델을 막지 않는다. 그러니 **발행 전에 PC 도구로 모델을 검사해야 한다.**

**결과(`PositionEstimate`) 필드**
- `session_id`, `utc_ms`, `elapsed_ns`: 받은 창에서 `elapsed_ns`가 가장 큰 관측(같으면 목록의 뒤)의 값이다. 이 관측의 시각이 패턴 창의 끝이다.
- `status`, `latitude`, `longitude`, `uncertainty_m`: KNN 결과다. `unknown`이면 좌표와 범위가 null인 채로 제출한다.
- `model_version`: `model.json`의 `model_version` 값이다. **파일에 없으면 null로 둔다.** 묶음 버전 같은 다른 값으로 채우지 않는다(사용자 결정). 학습 도구가 내는 `model.json`에는 항상 이 값을 넣는다.
- 제출한 결과는 A의 PositionSink가 받는다. 실행 중이고, 후보 동의가 있고, guidance가 아니고, 세션이 같은 것만 `candidate_positions.jsonl`에 기록한다. 이 파일에는 안내 이동 기록의 GPS 점도 함께 들어가고, 후보 제출 때 같이 전송될 수 있다.

**스레드**
- `TeamBridge`는 `CollectionEngine.inference`(단일 스레드 executor)에서, 자기 모니터 밖에서 리스너를 부른다. 그래서 추정 계산은 모두 이 스레드에서 돈다.
- 큰 모델을 처음 읽을 때는 이 큐가 잠시 밀린다. 관측은 버려지지 않는다.
- 메인 스레드에서는 A의 sink 후처리와 화면용 `BlePositioningBridge.current()`만 돈다.

**화면용 상태**
- `BlePositioningBridge.current()`를 메인 스레드에서 부른다. 다음 경우에는 `Inactive`로 지운다.
  - 수집이 중지됨
  - 세션이 바뀜
  - 마지막 추정 후 15초가 지남
- TeamBridge는 수집을 멈추면 더는 호출하지 않으므로, 화면에서 이전 추정을 지우는 일은 이 확인이 맡는다.

**D와의 관계**
- `TeamBridge`의 리스너 자리는 하나뿐이다. 2026-12-10에 모든 로컬·원격 브랜치를 확인했고, `setListener`를 부르는 곳은 시험 코드뿐이었다.
- `docs/INTEGRATION.md` §5의 "공용 어댑터 하나"에 따라, `onHeading`은 D가 연결할 자리로 비워 두었다. D-2는 지금 자체 방향 센서를 쓴다.
- D가 방향을 받으려면 `setListener`를 다시 부르지 말고 이 어댑터의 `onHeading`에 연결해야 한다.

**안내와 분리한 방법**
- 결과 타입(`BlePositionView`)은 안내용 위치 타입(`MapLocationState`)이 아니다. 둘을 서로 바꾸는 코드도 없다.
- `BleIsolationTest`: `positioning/`, `CampusApplication.kt`, `BlePositioningBridge.kt` 밖의 소스(android/ 포함)가 BLE 추정 코드를 참조하면 실패한다. 7단계의 비교 레이어를 더할 때는 허용 목록을 명시적으로 늘린다.

## PC 학습·평가 도구 (`tools/ble_train.py`)

표준 라이브러리만 쓴다(Python 3.10 이상). 저장소 최상위에서 돌린다.

```powershell
# 1. 자료 받기: 토큰은 숨긴 입력으로 받는다. 명령에 토큰을 적지 않으므로 PowerShell 기록 파일에 남지 않는다.
#    끝나면(실패해도) 환경 변수와 변수를 지운다.
$secure = Read-Host -AsSecureString 'ADMIN_TOKEN'
$env:ADMIN_TOKEN = [System.Net.NetworkCredential]::new('', $secure).Password
try {
  python tools/ble_train.py fetch --server http://<VPN 안 서버>:8080 --output history_ble/data
} finally {
  Remove-Item Env:ADMIN_TOKEN
  Remove-Variable secure
}

# 2. 학습과 평가: 받아 둔 파일만 읽는다(네트워크 없음)
python tools/ble_train.py train --data history_ble/data --output history_ble/out `
  --map campus-route/data/bundle/map.json --model-version team-release-002
```

> **경고**
> - 실제 수집 자료(`observations.json`, `scan_windows.json`), `split.json`(실제 세션 ID), 실제 자료로 낸 보고서는 저장소에 넣지 않는다.
> - `history_ble/`는 저장소 `.gitignore`의 `history_*/` 규칙으로 무시된다. 이 밖의 폴더에 쓰면 git이 무시하지 않으니 출력 폴더를 바꾸지 않는다.
> - 실제 자료로 낸 보고서를 `docs/`에 올릴 때는 네 수치와 건수만 옮긴다. 세션 ID·기기 ID는 옮기지 않는다.
> - 같은 내용이 `python tools/ble_train.py --help`에도 있다.

- `fetch`
  - `observations.json`, `scan_windows.json`을 쓴다. `next`가 null이 될 때까지 받는다.
  - 받은 건수가 첫 쪽의 `total`과 다르면 멈춘다. 받는 중에 보존 기간 삭제가 있었을 수 있으니 다시 돌린다.
  - 리다이렉트를 따라가지 않는다(토큰이 다른 곳으로 가지 않게).
- `train`이 쓰는 파일
  - `model.json`: 발행 묶음에 넣을 모델
  - `report.json`, `report.md`: 네 수치, 쌍 수, 창 방식별 수, 걸러 낸 자료와 이유
  - `split.json`: 실제 세션 ID 목록. **저장소에 넣지 않는다.**
- 세션 분할
  - 기본: SHA-256(session_id)의 앞 8바이트가 2^64×0.2 미만이면 시험 세션이다. 다시 돌려도 같고, 세션이 늘어도 기존 배정은 바뀌지 않는다.
  - `--test-sessions a,b` 또는 `--test-sessions-file`로 직접 지정할 수 있다.
  - 분할은 창을 만들기 전에 세션 단위로 한다. guidance 자료는 쓰지 않는다.
- 정답과 창
  - 수신 창 표본이 있는 세션: 수신 창 경계를 쓴다. 정답은 **그 창에 붙은 GPS**다(출처 `gps`, 정확도 20m 이내, 창 끝에서 2초 이내). 수신이 없던 창도 분모에 들어가게 하려는 것이다(사용자 결정).
  - 수신 창 표본이 없는 세션: 첫 관측부터 겹치지 않는 10초 창을 만든다. 정답은 관측의 GPS(출처 `gps`, 20m, 측정 후 3초 이내) 중 창 끝에 가장 가까운 것이고, 2초 이내여야 한다. 스캔 상태를 모르므로 예측 가능 비율의 분모에는 넣지 않고 오차 쌍에만 쓴다.
  - 창은 `[시작, 끝)` 반열린 구간으로 관측을 나눈 뒤 `build_pattern`으로 패턴을 만든다. 이웃한 창이 관측을 나눠 갖지 않는다.
  - 학습 창 조건: 정답이 있고, 1개 이상 수신했고, 수신 창이면 스캔이 10초 내내 정상이어야 한다.
  - 시험에서 스캔이 멈췄던 수신 창은 분모에도 쌍에도 넣지 않는다.
- 네 수치
  - 오차 중앙값: 위치를 낸(`valid`/`uncertain`) 시험 창의 BLE–GPS 거리 중앙값. `valid`만의 중앙값도 함께 적는다.
  - 보행 시간: 시험 세션별 수신 창(없으면 관측) 범위의 합. 멈춘 구간과 뺀 창도 들어간다.
    - 옆에 "평가에 쓴 창 시간"(`evaluated_window_time_s`)을 함께 적는다. 추정기에 넣어 채점한 시험 창 수 × 10초다(정상 스캔·정답 있는 수신 창과 정답 있는 관측 기준 창).
  - 예측 가능 비율: 정상 스캔이고 `gps` 정답이 붙은 시험 수신 창 중 위치를 낸 창의 비율.
- 한계(사용자 결정): 학습 창의 RSSI 중앙값이 `missing_rssi`와 같거나 낮아도 바꾸지 않는다. 같은 값은 KNN 규칙에서 "미수신"으로 읽히고, 더 낮은 값은 "수신"으로 남는다. 두 경우의 건수를 보고서 `limits`에 적는다.
- 시험(`tools/test_ble_train.py`, 꾸민 자료만 쓴다)
  - 낸 `model.json`은 `server/api.py`의 `validate_release_assets`를 import해 `campus-route/data/bundle`의 map·graph·destinations와 함께 검사한다.
  - 앱 묶음 검사(`checkBundle`/`loadBundle`) 시험은 6단계에서 더한다.

## 문서 불일치 (고치지 않고 기록)
- `docs/INTEGRATION.md:87`은 "TeamBridge 내부 동기화 구간에서 콜백을 호출한다"고 적었다. 실제 코드(`TeamBridge.accept`)는 모니터 밖에서 호출한다.

## 검증하지 못한 것
- 실제 기기 동작: 실제 BLE 수신 중 추정, 묶음 설치 후 다시 읽기, 메인 스레드가 막히지 않는지. 기기가 없어 확인하지 못했고, 빌드와 JVM 단위 시험으로만 확인했다.
- 실제 서버 자료로 한 학습과 평가: 하지 않았다. 관리자 토큰은 사용자가 직접 다루므로 `fetch`는 꾸민 응답으로만 시험했다. 실제 서버에 붙여 본 적은 없다.
