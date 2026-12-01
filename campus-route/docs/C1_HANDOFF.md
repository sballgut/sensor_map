# C-1 인계 문서

통합 기록(2026-12-01): 아래는 원본 C-1 인계 내용이다. 통합 앱에서는 사용자 요청에 따라 GPS 우선 선택 후 네트워크 대체 위치도 안내에 허용한다. 출발 5초/30m 검사와 대기 취소 UI를 추가했다. 현재 정책은 D1_D2_INTEGRATION.md를 따른다.

C-2(공유 경로) 담당이 이어서 쓸 함수와, 다른 담당에게 전달할 내용을 적는다.

## 기준값 (4.1)

`routing/GuidanceCriteria.kt` 하나에 있다. C-2도 숫자를 직접 쓰지 말고 이 상수를 쓴다.

## 출발 계산 (4.2 · RF-15, 18, 19)

`routing/Departure.kt`

| 이름 | 쓰는 곳 |
|---|---|
| `planFromPosition(campus, position, destinationNodeId)` | 현재 위치(지도 좌표)에서 출발 |
| `planFromNode(campus, startNodeId, destinationNodeId)` | 사용자가 고른 지점에서 출발 |
| `nearestWalkway(campus, position)` | 가장 가까운 통행 가능한 보행로와 거리만 필요할 때 |

목적지는 `Destination.id`가 아니라 `Destination.nodeId`다.

```kotlin
when (val result = planFromPosition(campus, position, destination.nodeId)) {
    is DepartureResult.Found -> show(result.route, result.distanceMetres)
    is DepartureResult.OffWalkway -> show(result.nearest, result.distanceMetres, result.bearingRadians)
    DepartureResult.NoConnectedPath -> showNoPath()
    is DepartureResult.InsideBuilding -> showInside(result.building)
}
```

- `OffWalkway`는 30m를 넘을 때다. 정확히 30m는 출발할 수 있다. 방향은 라디안이며 북쪽 0, 동쪽이 양수다.
- 건물 윤곽 안이면 보행로 거리보다 `InsideBuilding`이 우선한다. 지점 ID로 시작하면 건물 검사를 하지 않는다.
- `routeFromPosition`은 `@Deprecated`다. 실패 이유를 알 수 없으므로 새 코드에서는 `planFromPosition`을 쓴다. 기존 시험 때문에 남겨 두었다.

## 안내 판정기 (4.3 · RF-16, 17)

`routing/GuidanceTracker.kt` (순수 Kotlin). 선은 지도 좌표 점의 목록이면 되고 지점 ID는 필요 없다. 선이 바뀌면 판정기를 새로 만든다.

```kotlin
val tracker = GuidanceTracker(points, OffRoutePolicy.SHOW_ONLY)   // C-2 공유 경로
// 기본 경로: GuidanceTracker(route.nodes.map { it.position }, OffRoutePolicy.RECALCULATE)

val fix = GuidanceFix(mapPoint, accuracy, elapsedRealtimeMs, valid = isValidFix(source, ageMs, accuracy))
val update = tracker.update(fix)
// update.travelledMetres / remainingMetres / offRoute / arrived / recalculate
```

| 방식 | 연속 3회 이탈 |
|---|---|
| `RECALCULATE` | `offRoute=true`, 그 갱신에서만 `recalculate=true`. 계속 벗어나 있으면 3회마다 다시 낸다 |
| `SHOW_ONLY` | `offRoute=true`만. `recalculate`는 항상 `false` |

- `valid`는 호출하는 쪽이 `isValidFix`(gps, 0~5초, 30m 이내)로 정한다. 유효하지 않은 위치는 진행과 횟수를 바꾸지 않는다.
- `measuredAtMs`는 측정 시각이다. 이미 판정한 시각과 같거나 더 이른 위치는 무시한다.
- `offRoute`는 3회째에 켜지고, 유효 위치가 선으로 한 번 돌아오면 꺼진다. 벗어난 위치는 진행을 바꾸지 않는다.
- 도착은 선의 마지막 점 기준이며 한 번 도착하면 바뀌지 않는다.
- `resetArrivalCount()`는 안내를 잠시 멈출 때 도착 횟수만 0으로 되돌린다.
- `current()`는 위치를 넣지 않고 지금 상태를 돌려준다.
- `matchRoute`는 `matchLine`(좌표의 선)을 부르고, `ArrivalTracker`는 판정기 안에서 재사용한다.

## 화면 코드에서 바꾼 곳 (4.4)

`ui/CampusViewModel.kt`만 고쳤다. 화면 배치와 색은 그대로다.

- 이탈·도착 판정을 `GuidanceTracker` 호출로 바꿨다. 직접 찾은 경로는 `RECALCULATE`, 공유 경로(`RouteOrigin.SHARED`)는 `SHOW_ONLY`다.
- 다시 계산 신호가 오면 `planFromPosition`으로 새 경로를 받아 이어서 안내한다. 2D/3D 화면 상태는 유지한다.
- 유효하지 않은 위치가 도착 횟수를 0으로 되돌리던 동작을 없앴다.
- `CampusState.offWalkway`를 추가했다. 기다리는 동안 가장 가까운 점·거리·방향이 들어 있고, 아니면 `null`이다.
- 생성자에 `nowElapsedMs`, `planningDispatcher`를 추가했다. 기본값이 있어 호출하는 쪽은 그대로다. 시험에서 시각과 계산 스레드를 정하는 데 쓴다.
- 시험용 의존성 `kotlinx-coroutines-test:1.10.2`를 추가했다(`testImplementation`).

추가하거나 바꾼 문구:

| 상황 | 문구 |
|---|---|
| 보행로에서 벗어남 | 보행로에서 벗어나 있습니다. (방향)쪽 약 (거리)m에 보행로가 있습니다. |
| 이어진 길 없음 | 목적지까지 이어진 보행로가 없습니다. |
| 건물 안 | (건물) 안으로 추정됩니다. 출구 밖에서 다시 시도해 주세요. |
| 기본 경로 이탈, 계산 중 | 경로에서 벗어났습니다. 새 경로를 찾습니다. |

공유 경로 이탈 문구는 기존 그대로다.

화면 담당이 이어서 할 일:

- `state.offWalkway`의 점을 지도에 표시하기.
- 출발 전 기다림을 취소하는 버튼. 30m 안에 들어오면 안내가 자동으로 시작되므로, 기다리는 중임을 화면에서 알 수 있어야 한다.
- 캠퍼스 경계 밖이라 다시 계산하지 않을 때의 표시. 지금은 기존 문구("길찾기는 충북대학교 개신캠퍼스 안에서 사용할 수 있습니다.")를 쓴다.
- 다시 계산하는 동안(`state.planning`)의 표시. 계산 중에 경로로 돌아오면 새 경로 없이 기존 안내가 이어진다.
- `NavigationScreen`에 남은 30m 숫자를 `GuidanceCriteria`로 바꾸기.

`startShared`의 시작점 30m와 그 안내 문구는 공유 경로 기준이라 C-2에 남겨 두었다.

## 지도 묶음 읽기와 검사 (4.5 · RF-13, 27 일부, 30)

`data/repository/MapBundle.kt`, `CampusJson.kt`, `CampusRepository.kt`

| 이름 | 하는 일 |
|---|---|
| `checkBundle(directory)` | 지시서 4.5의 표를 검사한다. 문제 목록을 돌려주며 빈 목록이면 통과다 |
| `loadBundle(directory)` | 검사한 뒤 `Campus`를 만든다. 실패하면 `InvalidBundleException`(`problems`) |
| `BundleCampusRepository(installed, fallback)` | 설치된 묶음이 쓸 만하면 그것, 아니면 `fallback` |

```kotlin
val problems = checkBundle(folder)   // 예: "graph.json: edge references missing node 6339086699"
val campus = BundleCampusRepository({ installedFolderOrNull() }, AssetCampusRepository(assets)).load()
```

- 문제는 파일 이름으로 시작한다. 전체 크기처럼 묶음 전체의 문제는 `bundle:`로 시작한다.
- JSON은 Gson 2.11.0의 엄격 모드로 읽는다. 주석, 작은따옴표, NaN, 뒤에 남은 글자, 잘못된 UTF-8을 거부한다.
- 기본 지도도 같은 읽기 코드를 쓴다. `startNodeId`가 없으면 첫 번째 지점이 된다.
- `MainActivity`는 아직 `AssetCampusRepository`만 쓴다. 설치 폴더 위치가 정해지면 동기화 담당이 위 예처럼 연결한다.
- 실제 지도의 최단 거리 시험(`BundledCampusTest`)의 기대값은 앱의 A*가 아니라 별도 Python Dijkstra로 구했다.

## 묶음 내보내기 (4.6)

```sh
python tools/export_bundle.py                      # data/bundle에 map.json, graph.json, destinations.json
python -m unittest discover -s tools -p 'test_*.py'
```

- 기본 지도가 바뀌면 다시 실행한다. 잊으면 Python 시험 `test_committed_bundle_matches_the_packaged_map`이 실패한다.
- 앱 시험 `ExportedBundleTest`가 `data/bundle`을 검사하고 읽어, 시작 지점을 빼고 기본 지도와 완전히 같은지 확인한다. 시험에서는 패턴이 0개인 `model.json`을 임시로 만들어 쓴다.
- `map.json`에는 표의 필드 외에 OSM 출처·이용 조건 필드(`source`, `license`, `attribution`, `sourceUrl`, `downloadedAt`)가 더 있다.
- `startNodeId`는 묶음 형식에 없어 뺐다. 묶음을 읽으면 첫 번째 지점이 시작 지점이 된다. 지금은 3D 둘러보기에서 목적지를 고르지 않았을 때의 기준점으로만 쓰인다.
- `feature/ae-base`의 서버 코드로 임시 폴더에 발행하고 `shared_routes.Campus`로 읽는 것까지 한 번 확인했다(지점 1,572개, 목적지 98개). 실제 서버에는 발행하지 않았다.

## 검증 방법

`campus-route/`에서 **둘 다** 실행한다. Gradle 명령만으로는 Python 시험이 돌지 않는다.

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
python -m unittest discover -s tools -p 'test_*.py'
```

- Python 시험은 표준 라이브러리의 `unittest`로 돌렸다. pytest나 다른 패키지를 설치할 필요가 없다.
- Python 3.15.2에서 8개가 통과했다. 기존 `test_import_osm.py`는 인코딩을 지정하지 않고 지도 파일을 읽으므로, 기본 인코딩이 UTF-8이 아닌 환경(한글 Windows의 Python 3.14 이하 등)에서는 `python -X utf8 -m unittest ...`로 실행한다.
- 저장소 최상위에서 실행하면 `test_import_osm.py`가 지도 파일을 찾지 못해 실패한다.
- 묶음 검증은 두 시험이 나눠 한다. `ExportedBundleTest`(Gradle)는 커밋된 `data/bundle`을 검사하고, `test_export_bundle.py`(Python)는 그 파일이 지금 기본 지도와 맞는지 확인한다.

## 하지 못한 것과 이유

- 야외에서 걸으며 하는 경로 진행·이탈·재계산·도착 확인: 기기와 현장이 필요하다. 단위 시험으로만 확인했다.
- 기기 확인은 사용자가 한 것이다(2026-12-01): 4.5 시점의 앱이 켜지고 지도가 보인다. 실내에서 길찾기를 누르면 "정확한 현재 위치가 필요합니다" 문구가 나온다.
- 서버 발행: `model.json`이 없고 이 작업의 범위가 아니다.
- `MainActivity`에 설치된 묶음 연결: 설치 폴더 위치가 정해지지 않았다.
- `network` 위치가 섞일 때 gps 위치가 판정기까지 오지 못하는 문제: `location/` 담당의 일이다(아래 전달 사항).

## 개선 후보

- `matchLine`은 선 전체에서 가장 가까운 곳을 고르고, 거리가 같으면 앞쪽을 고른다(기존 `matchRoute`와 같음). 같은 길을 되돌아오는 선이나 교차하는 선에서는 진행이 다른 구간으로 튈 수 있다. 갔다가 그대로 되돌아오는 선은 끝에서 도착하지 못할 수 있다. C-2가 이런 선을 받는다면 직전 진행 위치를 고려하는 맞추기가 필요하다.

- 가장 가까운 보행로 하나만 시도한다. 그 길이 끊긴 연결망에 속하면, 30m 안에 이어진 큰 길이 있어도 `NoConnectedPath`가 된다. 현재 지도는 1,543개 지점의 큰 연결망 밖에 작은 연결망이 6개(16, 5, 2, 2, 2, 2개) 있다. 과학기술도서관, 은하수식당(교직원), 특고압 변전실 인근 목적지도 큰 연결망 밖에 있다.

## 지시서와 다르게/추가로 정한 것

- 추가(4.2): 지도에 통행 가능한 구간이 하나도 없는 경우와 없는 지점 ID로 계산하는 경우는 `NoConnectedPath`로 처리한다.
- 추가(4.3): 이탈 표시는 연속 3회 뒤에 한다. 다시 계산 신호를 낸 뒤에도 계속 벗어나 있으면 3회마다 다시 낸다. 측정 시각이 이미 판정한 것보다 이른 위치도 무시한다. 도착은 한 번 정해지면 유지한다.
- 추가(4.4): 다시 계산이 실패하면 기존 경로를 남기고 사유를 표시한다. 캠퍼스 경계 밖에서는 다시 계산하지 않는다(출발할 때와 같은 조건). 계산하는 동안 경로로 돌아오면 새 경로를 버린다.
- 추가(4.4): 출발할 때의 위치는 기존 조건(network 허용, 30초)을 유지한다. 안내 중 다시 계산에는 신호를 낸 유효 위치를 쓴다.
- 추가(4.4): 출발 전 "보행로에서 벗어남"으로 기다리다 30m 안에 들어오면 안내가 자동으로 시작된다. 목적지를 바꾸거나, 길찾기 선택창을 다시 열거나, 탭을 바꾸면 기다림을 취소한다.
- 추가(4.5): 검사 표를 통과해도 `Campus`를 만들 수 없으면(예: 지점의 `x` 누락, 목적지 0개) 기본 지도를 쓴다. `coverage`가 아예 없는 것은 통과시키고, `boundary`가 빈 목록이면 없는 것으로 본다. `coverage`는 검사만 하고 `Campus`에 담지 않는다.
- 다름(3.2의 예외): 안내 중 건물 안으로 추정되면(정확도 원 전체가 건물 윤곽 안) 유효 위치라도 판정기에 넣지 않는다. 진행을 멈추고 도착 횟수는 0으로 되돌리며 이탈 횟수는 유지한다.

## 담당별 전달 사항

- **C-2 담당:** Gson의 `fromJson`으로 앱 클래스에 바로 담으려면, release에서 R8(minify)을 켤 때를 대비해 필드에 `@SerializedName`을 붙이거나 keep 규칙을 넣는다. 지금 코드는 JSON 트리만 쓰고 R8도 꺼져 있어 규칙이 없다.
- **동기화 담당:** 지도 앱은 묶음 폴더에서 `map.json`, `graph.json`, `destinations.json`, `model.json`을 읽는다. 수집 앱의 `ReleaseInstaller`는 확장자 없이 `map`, `graph`, `destinations`, `model`로 저장하므로 그 폴더를 그대로 쓸 수 없다. 설치를 확정하기 전에 `checkBundle`만이 아니라 `loadBundle`까지 성공하는지 확인해야, 설치해 놓고 기본 지도로 돌아가는 일을 피할 수 있다. `MainActivity`에 `BundleCampusRepository`를 연결하는 일도 동기화 담당에게 남겼다.
- **서버 담당:** 앱의 기본 지도와 같은 묶음을 먼저 발행하려면 `data/bundle`의 세 파일과 모델 담당의 `model.json`을 한 폴더에 두고 발행한다. `feature/ae-base`의 발행 검사는 파일 존재, 파일당 20MiB, JSON 문법까지만 본다. 지도 버전 일치, 구간 끝 지점, 목적지 지점, 전체 80MiB, 모델 구조 검사는 발행 때 하지 않는다. `shared_routes.py`는 `distance` 0도 허용하지만 지시서는 0보다 커야 한다.
- **위치 담당:** `AndroidLocationFeed`는 gps와 network 중 최신 하나만 남기므로, 더 늦은 시각의 network 위치 뒤에 온 gps 위치가 버려질 수 있다. `LiveLocationGate`는 max(40m, 초당 6m)를 넘는 이동을 보류하므로, network 위치가 기준이 되면 정상 gps 위치가 보류될 수 있다. 이 경우 안내 판정이 늦어지거나 멈춘다.
