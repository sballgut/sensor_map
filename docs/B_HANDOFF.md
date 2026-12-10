# B(위치추정) 인계 문서 — 작성 중

> 3단계(폰 연결)까지의 내용이다. 도구 실행 순서, 비교 표시·수신 구역 켜는 방법, 중앙값 규칙 등은 이후 단계에서 채운다.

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

## 문서 불일치 (고치지 않고 기록)
- `docs/INTEGRATION.md:87`은 "TeamBridge 내부 동기화 구간에서 콜백을 호출한다"고 적었다. 실제 코드(`TeamBridge.accept`)는 모니터 밖에서 호출한다.

## 검증하지 못한 것
- 실제 기기 동작: 실제 BLE 수신 중 추정, 묶음 설치 후 다시 읽기, 메인 스레드가 막히지 않는지. 기기가 없어 확인하지 못했고, 빌드와 JVM 단위 시험으로만 확인했다.
