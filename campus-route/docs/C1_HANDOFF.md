# C-1 인계 문서 (작성 중: 4.2까지)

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
- 지도에 통행 가능한 구간이 하나도 없거나 지점 ID가 지도에 없으면 `NoConnectedPath`다.
- `routeFromPosition`은 `@Deprecated`다. 실패 이유를 알 수 없으므로 새 코드에서는 `planFromPosition`을 쓴다. 기존 시험 때문에 남겨 두었다.

## 개선 후보

- 가장 가까운 보행로 하나만 시도한다. 그 길이 끊긴 연결망에 속하면, 30m 안에 이어진 큰 길이 있어도 `NoConnectedPath`가 된다. 현재 지도는 1,543개 지점의 큰 연결망 밖에 작은 연결망이 6개(16, 5, 2, 2, 2, 2개) 있다. 과학기술도서관, 은하수식당(교직원), 특고압 변전실 인근 목적지도 큰 연결망 밖에 있다.

## 지시서와 다르게 한 것

아래는 결정된 사항이며 4.4에서 구현한다.

- 3.2의 예외: 안내 중 건물 안으로 추정되면(정확도 원 전체가 건물 윤곽 안) 유효 위치라도 판정기에 넣지 않는다. 진행을 멈추고 도착 횟수는 0으로 되돌리며 이탈 횟수는 유지한다.

## 담당별 전달 사항

- **동기화 담당:** 지도 앱은 묶음 폴더에서 `map.json`, `graph.json`, `destinations.json`, `model.json`을 읽는다. 수집 앱의 `ReleaseInstaller`는 확장자 없이 `map`, `graph`, `destinations`, `model`로 저장하므로 그 폴더를 그대로 쓸 수 없다.
- **서버 담당:** `feature/ae-base`의 발행 검사는 파일 존재, 파일당 20MiB, JSON 문법까지만 본다. 지도 버전 일치, 구간 끝 지점, 목적지 지점, 전체 80MiB, 모델 구조 검사는 발행 때 하지 않는다. `shared_routes.py`는 `distance` 0도 허용하지만 지시서는 0보다 커야 한다.
- **위치 담당:** `AndroidLocationFeed`는 gps와 network 중 최신 하나만 남기므로, 더 늦은 시각의 network 위치 뒤에 온 gps 위치가 버려질 수 있다. `LiveLocationGate`는 max(40m, 초당 6m)를 넘는 이동을 보류하므로, network 위치가 기준이 되면 정상 gps 위치가 보류될 수 있다. 이 경우 안내 판정이 늦어지거나 멈춘다.
