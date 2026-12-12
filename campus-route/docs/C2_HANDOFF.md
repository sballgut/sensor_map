# C-2 인계 문서 (공유 경로)

최종 점검 기록(2026-12-13): 아래 본문은 당시 기록이라 고치지 않았다. 지금 코드와 다른 곳은 다음과 같다. 앱은 설치된 지도 묶음을 먼저 읽고(`CampusApplication.campus()`), 앱을 켤 때 새 묶음을 확인해 받는다(`StartupMapUpdate`). 저장본 재검사는 `recheck`를 따로 부르지 않고, 새 지도로 목록을 읽을 때(`entries()` → `judgeStoredRoute`)와 안내를 시작할 때(`startShared`) 판정한다. 공유 경로의 시작점·끝점 표시는 3D 화면에도 있다(`CampusRenderer`). 접근 경로가 없을 때 방향 화살표를 그린다(`SharedStartDirection`). 안내 화면 머리말의 중간 진입 문구는 "공유 경로 안내 · 중간 진입"이다.

작업 브랜치 `work/c2-shared-route`. `feature-main_app`(04afb55)에서 시작해 `work/c1-direct-start`(de278ac)를 합친 뒤, 이미 있던 공유 경로 구현을 규칙과 대조해 고쳤다. `feature-main_app`으로 합치는 일(PR)은 사람이 한다.

| 커밋 | 내용 |
|---|---|
| `9261a14` | 1단계: `work/c1-direct-start` 합치기 |
| `d606471` | 5.1 저장한 경로가 표시 없이 사라지는 문제 (RF-54, 66) |
| `c4639b0` | 5.2 쓸 수 없는 경로의 안내 시작을 한곳에서 막기 (RF-48, 54) |
| `43f9d6a` | 5.3 검색·정렬 순수 함수 (RF-67) |
| `7f0e036` | 5.4 시작 판정 순수 함수와 기준 상수 (RF-56, 68) |
| `f784b43` | 5.5 검사 사유와 시험 보강 (RF-38, 66) |
| `9537f6d` | 5.6 문서 |
| (이 문서를 고친 커밋) | 설계문서(요구사항·아키텍처·API 명세, 2026-11-29) 대조에서 나온 화면 쪽 보완. 아래 "설계문서 대조 보완" |

## 1단계: 합치기에서 충돌을 푼 방법

충돌은 `routing/Departure.kt` 1곳, `ui/CampusViewModel.kt` 8곳, `routing/DepartureTest.kt` 1곳이었다. 지운 시험과 바꾼 시험의 이름은 합치기 커밋 메시지에 있다.

| 원칙 | 적용 |
|---|---|
| 1. 출발 계산은 C-1 쪽 | 거리 제한 없음, 직선 연결선, 보행로 최대 8개 시도, `Found(route, approachMetres, approachCrossesBuilding)`. `OffWalkway`, `MAX_START_DISTANCE_METRES`, `CampusState.offWalkway`, `retryDeparture`, `HomeScreen`의 대기 표시·취소 버튼을 없앴다 |
| 2. 건물 안 출발·진행 허용 | `InsideBuilding` 결과와 출발 차단을 가져오지 않았다. 건물 안에서도 같은 방식으로 경로를 만든다 |
| 3. 앱 쪽 기능 유지 | 미리보기(`start(preview=true)`, 새 위치 수신 때의 복구), 공유 경로 접근·전환, 위치 정책은 그대로다 |
| 4. 안내 문구 | 현재 위치가 건물 윤곽 안이면 앱 쪽 실내 문구. 그 밖에서 연결선이 건물을 지나면 C-1 쪽 문구 |
| 5. 시험 | 30m 대기 시험은 지우고 C-1 쪽 대응 시험으로 바꿨다. 건물 안 출발 시험은 "막지 않는다"로 고쳤다 |
| 6. 문서 | `C1_HANDOFF.md`, `D1_D2_INTEGRATION.md`, `VALIDATION.md`, `README.md` |

원칙으로 정해지지 않아 정한 것 하나: 건물 안에서 출발하면 연결선이 그 건물의 윤곽을 지나므로 `approachCrossesBuilding`이 항상 `true`가 된다. 그대로 두면 건물을 나선 뒤에도 "곧장 가는 방향에 건물이 있습니다" 문구가 남는다. 그래서 화면 코드(`follow`)에서 **출발한 건물은 빼고 다른 건물을 지날 때만** 그 문구를 쓴다. C-1의 출발 계산 코드는 고치지 않았다.

## 공개한 함수·클래스

모두 `sharing/`에 있고 Android에 의존하지 않는다(`SharedRouteStore`만 `Context`를 쓴다).

### 보관과 상태 (5.1)

```kotlin
val store = SharedRouteStore(context, campus)
store.entries()          // List<StoredRoute>: 보관된 것 전부. 쓸 수 없는 경로도 빠지지 않는다
store.save(route)        // 서버에서 받은 경로. 저장 전 검사(지도 버전 포함), 중복·100개 한도
store.import(text)       // 파일로 받은 경로(보관 형식과 같은 JSON)
store.delete(key)        // StoredRoute.key
store.markWithdrawn(ids) // 서버 목록의 withdrawn_route_ids를 누적
store.recheck(newCampus) // 지도 교체 뒤에 부른다(아래)
```

`StoredRoute(key, shared, status, reason, route)`

| `status` | 뜻 | `route` | 화면 |
|---|---|---|---|
| `USABLE` | 지금 지도에서 쓸 수 있다 | 안내용 `Route` | 열기·안내 가능 |
| `WITHDRAWN` | 관리자가 철회했다 | 지도에 맞으면 있음(표시용) | "철회됨", 열기 차단 |
| `MAP_CHANGED` | 지금 지도에 맞지 않는다 | `null` | "지도 변경으로 사용 불가", 열기 차단 |
| `UNREADABLE` | 저장된 내용을 읽을 수 없다(`shared == null`) | `null` | "읽을 수 없음", 삭제만 가능 |

- `reason`에 사용자에게 보여 줄 사유가 들어 있다. `USABLE`이면 `null`이다.
- 목록을 그릴 때 `resolve`를 다시 부르지 말고 `status`와 `route`를 쓴다. 목적지는 `firstOrNull`로 찾는다(지도에 없을 수 있다).
- 순수 로직은 `SharedRouteArchive(storage)`에 있다. `SharedRouteStorage`를 메모리로 구현하면 `Context` 없이 시험할 수 있다(`SharedRouteArchiveTest`).
- 보관 형식(키 이름)은 예전 그대로다: `schemaVersion`, `id`, `title`, `destinationId`, `mapVersion`, `nodeIds`, `polyline`, `startLabel`, `note`. 옛 자료를 옮기는 처리가 필요 없다.
- 항목은 원문 JSON 그대로 들고 있다가 다시 쓴다. 그래서 쓸 수 없거나 읽을 수 없는 항목도 다른 경로를 저장·삭제할 때 그대로 남는다.

### 안내 시작 차단 (5.2)

`CampusViewModel.startShared(shared): String?`이 철회됨과 지도 변경으로 사용 불가를 막는다. 막으면 사유를 돌려주고 `state.message`에도 넣는다. 시작을 받아들였으면 `null`이다. 화면을 새로 만들어도 이 함수만 부르면 된다.

철회 ID는 생성자의 `withdrawnRouteIds: () -> Set<String>`으로 시작할 때마다 읽는다. `MainActivity`가 보관소에 연결해 두었다.

### 검색과 정렬 (5.3)

```kotlin
val hits = searchRoutes(entries, destinationId, query, here)   // List<RouteSearchHit<T>>: item, distanceMetres
// entries: catalog.routes.map { it.searchEntry() }  또는  store.entries().mapNotNull { it.searchEntry() }
// destinationId: 고른 목적지 ID 또는 null(전체)
// here: 유효한 현재 위치의 GeoPoint 또는 null
```

규칙은 지시서 4.5 그대로다. 위치가 없으면 `distanceMetres`는 `null`이다(거리를 지어내지 않는다). 거리는 반지름 6,371,000m의 하버사인(`haversineMetres`)이다. 검색 조건과 위치는 서버로 보내지 않는다.

### 시작 판정 (5.4)

```kotlin
when (val start = decideSharedStart(campus, route, position)) {
    is SharedStart.OnRoute -> ...       // 선 30m 이내. alongMetres, midEntry
    is SharedStart.Approach -> ...      // departure(기본 경로), campus, targetNodeId, target
    is SharedStart.StraightLine -> ...  // distanceMetres, bearingRadians(북쪽 0, 동쪽 양수), walkwayNearStart
}
```

- 접근 구간의 목표는 공유 시작점에서 30m 이내의 **보행로 위의 점**이다. `approachCandidates(campus, 시작점)`의 순서대로 시도하고, 이어지지 않는 보행로는 건너뛴다.
- 목표가 보행로 구간의 중간이면, 그 구간을 둘로 나누는 임시 지점을 넣은 지도(`Approach.campus`)에서 `planFromPosition`을 부른다. 접근 중 다시 계산할 때도 이 지도와 `targetNodeId`를 쓴다. 원래 지도는 바뀌지 않는다.
- `startShared`가 이 함수를 쓴다. 화면 상태에 실린 것:
  - `CampusState.sharedMidEntry`: 공유 경로를 중간에서 들어갔으면 `true`.
  - `CampusState.sharedStraightLine`: 접근 경로가 없어 시작하지 못했을 때의 거리와 방향. `clearMessage()`, 목적지 변경, 안내 종료에서 지운다.

### 기준 상수

`routing/GuidanceCriteria.kt`에 추가했다. 기존 상수의 값은 바꾸지 않았다.

| 상수 | 값 | 쓰는 곳 |
|---|---|---|
| `SHARED_ENTRY_MAX_OFFSET_METRES` | 30.0 | 경로 선에서 이 거리 이내면 그 자리부터 |
| `SHARED_START_SWITCH_METRES` | 30.0 | 접근 중 시작점에서 이 거리 이내면 공유 경로로 전환 |
| `SHARED_START_TO_WALKWAY_METRES` | 30.0 | 시작점에서 접근 목표 보행로까지 |
| `SHARED_POLYLINE_END_TO_DESTINATION_METRES` | 30.0 | 샛길 끝점과 목적지 지점 |
| `SHARED_MAX_STORED_ROUTES` | 100 | 보관 한도 |

## 설계문서 대조 보완 (2026-12-02)

설계문서 세 개(01 요구사항 명세서, 02 시스템 아키텍처, 03 API 명세, 2026-11-29)와 공유 경로 코드를 대조해, 요구사항에는 있는데 화면에 없던 것을 채웠다. 새 화면을 만들지 않고 기존 화면에 글자와 입력을 더했다.

| 요구사항 | 빠져 있던 것 | 고친 내용 |
|---|---|---|
| RF-67, API-12 | 서버 목록이 예전 방식(목적지 이름까지 한 문자열로 검색, 지도 좌표의 평면 거리, 서버 순서)이었다 | `RouteExchangeScreen`이 `searchRoutes`를 쓴다. 검색어는 경로 이름·출발 위치 설명만 본다. **목적지 이름을 검색어로 찾던 동작은 없어지고, 목적지 선택(정확히 같은 목적지 ID)으로 바뀌었다.** 유효한 위치가 있으면 시작점까지 하버사인 거리순, 없으면 이름순이고 거리를 표시하지 않는다. 결과가 없으면 "조건에 맞는 경로 없음" |
| RF-67, UC-04 1a | 서버에 닿지 않을 때 저장한 경로에 같은 검색을 쓸 수 없었다. 실패해도 앞서 받은 목록이 화면에 남았다 | 받은 경로 목록(`SharedRoutesScreen`)에 같은 검색어·목적지 선택·정렬을 넣었다. 서버 목록은 새로고침이 실패하거나 연결이 끊겨 상세를 받지 못하면 앞서 받은 목록을 지우고, 저장한 경로는 받은 경로 목록에서 쓸 수 있다고 알린다 |
| RF-56 | 저장한 경로를 열어도 시작점·끝점 표시가 없었다 | `CampusMapPanel`이 공유 경로(`RouteOrigin.SHARED`)의 시작점에 초록 고리, 끝점에 초록 점을 그린다. 3D 화면에는 넣지 않았다 |
| RF-46, RF-47 | 샛길 포함 경로에 "경로 보기"·"따라가기" 문구가 없었다 | 받은 경로 상세에 "샛길 포함 경로 · 경로 보기", 버튼 "따라가기", 이탈만 알리고 다시 계산하지 않는다는 설명. 미리보기 화면의 버튼은 "샛길 따라가기". 받은 경로 목록에도 "샛길 포함"을 표시한다 |
| RF-68, API 6.5 | 중간에서 들어가도 알림이 없었다 | 안내 화면 머리말이 `state.sharedMidEntry`일 때 "공유받은 경로 안내 · 중간 진입, 남은 구간만 안내" |
| UC-04 5b | "다시 받도록 안내"가 없었다 | 지도 변경으로 쓸 수 없는 경로 카드에 "삭제한 뒤 ‘서버에서 경로 받기’로 다시 받아 주세요" |
| API-12 | 지도 버전이 다른 줄의 문구가 명세와 달랐다 | "지도 묶음 업데이트 필요" |
| 아키텍처 7.1 | 출발 위치 설명과 통행 조건을 보관만 하고 보여 주지 않았다 | 받은 경로 목록과 상세에 출발 위치 설명, 상세에 통행 조건(`note`) |

더한 함수: `CampusViewModel.validPosition()`(안내에 쓸 수 있는 유효 위치일 때만 좌표를 준다), `destinationChoices(entries, name)`(목록에 나온 목적지를 이름순으로), `RouteSearchControls`(검색어와 목적지 선택 입력), `Campus.destinationLabel(id)`.

### 설계문서와 코드가 다르지만 고치지 않은 것

내 담당이 아니거나 팀이 이미 달리 정한 것이다.

- **출발 가능한 보행로까지 30m**(RF-15, UC-02 5c): 설계문서는 30m 넘게 떨어지면 계산하지 않고 "보행로에서 벗어나 있음"을 표시한다. 코드는 C-1 결정대로 거리 제한 없이 직선으로 잇는다(합치기 원칙 1).
- **건물 안 출발**(UC-02 5a): 설계문서는 출발지를 직접 고르게 한다. 코드는 합치기 원칙 2대로 건물 안에서도 그대로 계산한다.
- **유효 위치의 출처**(RF-55): 설계문서는 `gps` 출처만 유효다. 코드의 `isValidFix`는 `network` 출처도 받는다. 위치 정책은 손대지 않는 범위라 그대로 두었고, 목록의 거리순 정렬도 같은 판정을 쓴다.
- **지도 묶음 교체**(RF-26~29, 54): 앱이 아직 내장 지도만 읽는다. 저장본 재검사는 함수(`recheck`)까지만 있다.
- **길이 검사**: API-13은 `length_m`이 0 이상의 유한한 수이기만 하면 된다. 코드는 계산한 길이와 2m 또는 1% 넘게 다르면 저장하지 않는다(예전부터 있던 더 엄격한 검사).

## 화면 담당이 이어서 할 일

- **직선 방향 표시**: `state.sharedStraightLine`의 `bearingRadians`로 화살표를 그릴 수 있다. 지금은 문구에 8방위(예: "북서쪽 직선 391m")만 넣었다.
- **3D 화면의 시작점·끝점 표시**: 2D 지도에만 넣었다.
- 접근 구간의 첫 구간(현재 위치 → 보행로)은 지도에 없는 직선이다. `C1_HANDOFF.md`의 같은 항목을 따른다.
- 이번에 더한 문구와 입력은 기존 화면에 글자로만 넣었다. 배치와 문구 체계는 손보지 않았다.

## 지도 교체 담당이 부를 함수

폰의 지도를 새 묶음으로 바꾼 뒤 `SharedRouteStore(context, 이전 또는 새 campus).recheck(newCampus)`를 부른다.

- 저장된 경로를 모두 새 지도로 판정해 `List<StoredRoute>`로 돌려준다. `MAP_CHANGED`인 것을 사용자에게 알리는 데 쓰면 된다.
- 아무것도 지우거나 고쳐 쓰지 않는다. 상태는 저장하지 않고 읽을 때마다 지금 지도로 계산하므로, 새 지도로 만든 `SharedRouteStore`의 `entries()`도 같은 결과를 준다.
- 판정 기준: 지도 위 경로는 지점이 모두 있고 순서대로 통행 가능하게 이어지며 마지막 지점이 목적지 지점인가. **지도 버전 문자열은 비교하지 않는다.** 좌표선 경로는 지도 버전과 무관하다.

## 지시서와 다르게/추가로 정한 것

- **저장된 경로는 지도 버전을 비교하지 않는다.** 저장 전 검사(4.2)는 `map_version`이 같아야 하지만, 이미 저장된 경로는 4.6대로 구조만 본다(`resolve(campus, requireMapVersion = false)`). 그래서 지도 버전이 바뀌어도 그대로 이어지는 경로는 쓸 수 있고, 깨진 경로만 `MAP_CHANGED`가 된다.
- **좌표선 경로도 `MAP_CHANGED`가 될 수 있다.** 지도 버전으로는 판정하지 않지만, 새 지도에서 목적지가 없어지거나 선이 경계 밖이 되면 안내할 수 없으므로 같은 상태로 표시한다.
- 철회됨과 지도 변경이 겹치면 "철회됨"으로 표시한다.
- JSON 배열이 아닌 저장 내용은 버리지 않고 통째로 `UNREADABLE` 항목 하나로 남긴다.
- **쓸 수 없는 경로에 삭제 버튼을 넣었다**(`SharedRoutesScreen`). 이전에는 철회된 경로를 열 수 없어서 지울 방법도 없었다. 이제 쓸 수 없는 경로가 목록에 남으므로 필요했다.
- **중간 진입의 기준**은 지시서 4.4 그대로 "가장 가까운 점이 시작점이 아니면"이다(`isMidEntry`: 진행 거리 > 0). 시작점에서 몇 m만 지난 곳에서 시작해도 `true`다. 화면에서 문턱을 두려면 `state.travelled`를 함께 본다. 접근 뒤 전환할 때도 같은 기준으로 정한다.
- 경로 선 위에서 시작하는 경우도 접근과 같이 계산 스레드를 거친다(`state.planning`이 잠깐 켜진다).
- `startShared`가 `String?`을 돌려준다. 호출하는 쪽은 그대로 써도 된다.
- 파일 가져오기와 보관 형식 읽기를 `org.json`에서 Gson으로 바꿨다(`Context` 없이 시험하려면 필요했다). 읽는 형식은 같다.
- `schema_version`은 숫자 1만 받는다. 문자열 `"1"`은 거절한다.
- 규칙보다 엄격하지만 그대로 둔 검사: `length_m`를 계산값과 비교(2m 또는 1%), 좌표선 경로에 `map_version`이 있으면 거절, `start_label`이 비어 있으면 거절.

## 하지 못한 것과 이유

- 기기와 야외 보행 확인: 기기와 현장이 필요하다. 단위 시험과 빌드로만 확인했다.
- 실제 서버와의 통신 확인: 하지 않았다. 지시서의 예제 응답을 앱의 기본 지도로 읽는 시험만 있다.
- 지도 교체와의 연결: 교체 자체가 다른 담당의 일이고 `MainActivity`는 아직 내장 지도만 읽는다. 재검사 함수만 만들었다.
- 서버 목록의 `current_map_version`, `created_ms`는 읽지 않는다. 규칙에 쓰이지 않는다.

## 검증 방법

`campus-route/`에서 둘 다 실행한다.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
python -m unittest discover -s tools -p 'test_*.py'
```

- 2026-12-02: 둘 다 통과. JVM 시험 278개(합치기 전 앱 쪽 200개, 합친 뒤 204개, 2단계에서 74개 추가). lint 오류 0. Python 8개.
- 2026-12-02 설계문서 대조 보완 뒤: 둘 다 통과. JVM 시험 281개(새 시험 3개, 기존 시험은 그대로). lint 오류 0, 경고 17. Python 8개. 화면에 더한 글자·입력·지도 표시는 기기에서 보지 못했다.
- 한글 Windows에서는 Python을 `python -X utf8 -m unittest ...`로 실행한다(`C1_HANDOFF.md`에 적힌 기존 제약).
- 저장소가 한글이 든 경로(예: `바탕 화면`)에 있으면 AGP가 구성을 거부하고, 옵션으로 넘겨도 시험 프로세스가 클래스를 읽지 못한다. 드라이브 문자 연결(`subst`)로도 풀리지 않았다. 한글이 없는 경로에 두고 실행한다. 이번 검증은 소스를 그런 경로로 복사해 실행했다.

새 시험 파일: `SharedRouteArchiveTest`(보관·상태·옛 형식), `RouteSearchTest`(4.5 표), `SharedStartTest`(시작 판정), `ServerRouteCodecTest`(저장 전 검사와 사유, 지시서 예제). `CampusViewModelTest`에 시작 차단과 시작 판정의 화면 상태 시험을 더했다.
