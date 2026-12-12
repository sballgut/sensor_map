# 요구사항 현황표

2026-12-13, 브랜치 `work/final-check` 기준이다. 같은 날 필수 요구사항 네 개(RF-49, RF-51, RF-20, RF-24)를 마저 고친 뒤의 상태다. 요구사항 명세의 RF-01~68과 NRF-01~22를 하나씩 코드와 시험에 대조했다.
판정은 코드와 시험을 읽고 돌려 본 결과이고, 기기에서 본 결과가 아니다. 기기에서 볼 것은 [기기 확인 목록](DEVICE_CHECKLIST.md)에 모았다.

## 요약

| 판정 | 기능(RF) | 비기능(NRF) | 합계 |
|---|---|---|---|
| 구현됨 | 56 | 12 | 68 |
| 일부 | 3 | 9 | 12 |
| 없음 | 0 | 1 | 1 |
| 설계와 다름 (팀 결정) | 5 | 0 | 5 |
| 후속 (대상 아님) | 4 | 0 | 4 |
| 합계 | 68 | 22 | 90 |

**필수 요구사항 중 구현이 끝나지 않은 것 (6개)**

| ID | 판정 | 빠진 것 |
|---|---|---|
| RF-05 | 일부 | 기록 동의만으로는 BLE를 모으지 않고 따로 체크해야 한다. 안내 화면의 BLE 경로 확인은 기록 동의 없이도 스캔한다(저장·전송은 없음) |
| RF-06 | 일부 | 기록에 동의한 안내에서 모은 관측에는 위치가 붙지 않는다 |
| RF-35 | 일부 | 관리자 화면에 구간별 보기가 없다. 제출 내용을 JSON 원문으로 보여 준다 |
| NRF-13 | 일부 | 폰과 서버의 `record_id`를 대조하는 도구가 없다. 손으로 해야 한다 |
| NRF-19 | 일부 | 서버가 모든 인터페이스(`0.0.0.0`)에서 듣는다. VPN만 열어 두는 것은 장비의 네트워크 설정에 달려 있고 저장소에 절차가 없다 |
| NRF-22 | 없음 | 기기별 GNSS 확인 기록이 없다. 적을 표는 기기 확인 목록 7절에 있다 |

필수가 아닌(보통) 항목 중 일부: NRF-08, 09, 10, 11, 12, 17, 18. NRF-17을 빼면 모두 "기능은 있고 측정 기록이 없는" 경우다.

**기기 확인**

| 기기 확인 | 수 |
|---|---|
| 됨 | 2 (RF-13, RF-30. 2026-12-01 빌드, 사용자 보고) |
| 안 됨 | 69 |
| 필요 없음 | 15 (서버·도구의 논리와 설계 검토 항목) |

후속 4개(RF-40~43)는 세지 않았다. 이번에 고친 RF-26, RF-11, RF-34도 단위 시험만 통과했고 기기에서는 보지 않았다.

**이 표를 읽는 법**

- "구현됨"은 코드가 있고 단위 시험이 있거나 코드를 따라가 확인했다는 뜻이다. 기기에서 동작했다는 뜻이 아니다.
- 측정이 통과 기준인 비기능 항목(NRF-08, 09, 10, 11, 12, 18)은 재는 대상 기능이 있어도 측정 기록이 없으면 "일부"로 적었다.
- "설계와 다름 (팀 결정)"은 팀이 설계 문서와 다르게 가기로 정한 것이다. 고칠 대상이 아니다.
- 경로 약어: `K/` = `campus-route/app/src/main/java/kr/ac/campusroute/`, `A/` = `android/app/src/main/java/com/example/sensorae/`. 시험 이름은 `클래스.메서드`로 적었다. Kotlin 시험은 `campus-route/app/src/test/java/`, Java 시험은 `android/app/src/test/java/com/example/sensorae/`, Python 시험은 `server/`와 `tools/`에 있다.

## 수집

| ID | 요약 | 판정 | 근거 | 기기 확인 | 비고 |
|---|---|---|---|---|---|
| RF-01 | 서비스 데이터 `0x181A`를 가진 BLE 광고를 받아 센서 01~34번으로 식별한다 | 구현됨 | `A/CollectionEngine.startScan`·`receive`, `A/SensorIdentity.normalize`. 시험 `DataLayerTest.canonicalIdentitiesMergeAliasesWithoutMergingOtherSensors` | 안 됨 | 광고 이름으로 식별한다. 이름이 다르면 `sensor_id`가 비어 저장된다 |
| RF-02 | 8바이트 형식과 13바이트 형식을 구분해 해석한다. 해석에 실패해도 RSSI와 원본 바이트는 저장한다 | 구현됨 | `A/PacketParser.parse`. 시험 `DataLayerTest.laboratoryPacketIsCo2FirstAndTemperatureIsSigned`, `.openSourceTrailingVerificationIsRetainedNotClaimedVerified`, `.malformedEnvironmentDoesNotEraseRawRssiOrIdentity`, `.allShortAndMismatchedLengthsRemainSafe` | 안 됨 | 실제 패킷의 필드 순서 대조는 현장 확인이 남았다 |
| RF-03 | 수신 1건마다 고유 `record_id`를 붙여 폰 DB에 저장한다 | 구현됨 | `A/CollectionEngine.receive` → `A/ObservationStore.insert` | 안 됨 | 전용 단위 시험 없음. 저장이 비동기라 강제 종료 직전 관측은 빠질 수 있다 |
| RF-04 | 최근 10초의 관측을 센서별 RSSI 중앙값, 수신 횟수, 마지막 수신 후 경과 시간으로 정리한다 | 구현됨 | `A/RssiPattern.from`, `A/TeamBridge.patternAt`. 시험 `RssiPatternTest.usesOnlyRecentValuesAndPreservesFractionalMedian`, `TeamBridgeTest.windowUsesTenSecondsAndEmitsAtMostOncePerSecond` | 안 됨 | |
| RF-05 | 안내·수집·비교 3개 모드. 시작할 때 정하고 도중에 바꾸지 않는다. BLE 관측은 수집·비교 모드와 기록에 동의한 안내에서만 수집한다 | 일부 | `A/CollectionEngine.start`, `A/GuidanceRecording.allowsBle`, `A/ObservationStore.insert`의 거부, `K/ui/shared/RouteRecordBar` → `K/sharing/RouteRecordingService` → `CollectionEngine.startRouteBle`. 시험 `GuidanceRecordingTest.bleRequiresConsentOnlyDuringGuidance` | 안 됨 | 기록 동의와 별도로 "BLE 관측도 수집"을 켜야 모은다. `K/ble/BleRoutePanel`은 기록 동의 없는 안내에서도 스캔한다(메모리만, 저장·전송 없음). 여러 파일에 걸친 구조라 남겼다 |
| RF-06 | 관측에 위치·정확도·측정 후 경과 시간·위치 출처를 함께 기록한다. 측정 후 30초 이내, 정확도 100m 이내인 위치만 기록한다 | 일부 | `A/CollectionEngine.receive` | 안 됨 | `CollectionEngine.start`가 안내 기록에 딸린 수집일 때 위치 요청을 건너뛰어, 그때 모은 관측은 위치 칸이 모두 비어 있다. 관측 쪽 단위 시험 없음 |
| RF-07 (보통) | 한곳에 서서 측정할 때 기준 지점 ID를 입력해 관측에 붙인다 | 구현됨 | `A/MainActivity`의 "기준 지점 ID" → `CollectionService` → `Observation.reference_point_id` | 안 됨 | 단위 시험 없음. 수신 창 표본에는 붙지 않는다 |
| RF-08 | 수집을 시작할 때마다 새 `session_id`를 만든다 | 구현됨 | `A/CollectionEngine.start` | 안 됨 | 단위 시험 없음. 안내 기록에서는 기록 ID를 쓴다 |
| RF-44 | 수집·비교 모드와 기록에 동의한 안내는 포그라운드 서비스로 실행해 화면을 꺼도 계속한다. 알림을 표시하고 "중지"로 끝낸다 | 구현됨 | `A/CollectionService`, `K/sharing/RouteRecordingService` | 안 됨 | 화면을 끈 채 20분 수집은 기기 확인이 남았다 |
| RF-45 | 수집·비교 모드에서 겹치지 않는 10초 창마다 시작·끝 시각, 스캔이 돈 시간, 센서별 관측 수, 위치, 중단 사유를 한 건으로 남긴다. 수신이 없던 창도 남긴다 | 구현됨 | `A/ScanWindowRecorder`, `A/ScanWindowStore.insert`, `A/CollectionEngine.windowTick`. 시험 `ScanWindowRecorderTest.delayedTickPreservesEmptyWindowsAndBoundaryPacket`, `.interruptionAcrossBoundaryAndPartialStop`, `.gpsAgeUsesWindowEndAndExpiresDuringSilence` | 안 됨 | |
| RF-62 | 학교 공용 센서 서버에서 센서 번호와 설치 위치 목록을 받아 보관하고 지도에 표시한다. 받지 못하면 마지막 목록을 쓴다 | 구현됨 | `A/PublicApi.refreshMap`·`cachedMap`·`parseMap`, `K/ui/map/CampusMapPanel`. 시험 `DataLayerTest.mapKeepsSourcesButDeduplicatesCanonicalSensors`, `InstallationPointTest.projectsEastAndRejectsOutsideBoundary` | 안 됨 | 2D 지도에만 표시한다 |

## 위치

| ID | 요약 | 판정 | 근거 | 기기 확인 | 비고 |
|---|---|---|---|---|---|
| RF-49 | 위치 제공자의 존재·활성화·권한을 확인하고 1초 간격 갱신을 요청한다. 인터넷 연결 여부로 요청을 바꾸지 않는다 | 구현됨 | 길 안내 `K/location/AndroidLocationFeed`(1000ms), 이동 기록 `K/sharing/RouteRecordingService`(1000ms), 수집 `A/CollectionEngine.requestGps`(`LOCATION_INTERVAL_MS` = 1000ms). 시험 `LocationIntervalTest.theIntervalIsOneSecond`, `.everyLocationRequestInTheEngineUsesTheNamedInterval` | 안 됨 | 시험은 수집 쪽 상수 값과 소스에서 그 상수를 넘기는지만 본다. 요청 자체와 실제 갱신 간격은 단위 시험이 없고 기기 확인이 필요하다 |
| RF-50 | 받은 위치마다 출처(`gps` / `network`)를 붙여 화면, 기록, 관측에 전달한다 | 구현됨 | `K/location/AndroidLocationFeed` → `MapFix.source`, `K/ui/map/CampusMapPanel.locationMessage`, `K/sharing/RouteRecording.append`, `Observation.gps_provider`. 시험 `PreferredLocationTest`, `ScanWindowRecorderTest.providerTracksTheAcceptedFix`, `GuidanceRecordingTest.onlyNewGpsFixesBecomeOrderedSegments` | 안 됨 | 화면의 출처 문구는 위치가 유효할 때만 나온다 |
| RF-55 ★ | 위치 선택 규칙 | 설계와 다름 (팀 결정) | `K/location/PreferredLocation.select`. 시험 `PreferredLocationTest.betterAccuracyWinsAndEqualScorePrefersGps`, `.expiredGpsFallsBackThenRecovers` | 안 됨 | GPS와 네트워크를 함께 받아 점수로 고른다. 유효 기준은 5초·30m |
| RF-51 | 첫 위치를 받기 전에는 "위치 확인 중"을 표시하고 위치 점을 그리지 않는다. 이 동안 지도·검색·출발지 직접 선택을 쓸 수 있다 | 구현됨 | `K/location/DisplayLocation.displayLocation`, `K/ui/map/CampusMapPanel.locationMessage`, `K/ui/map/RoutePreviewScreen.previewLocationLine`, `K/ui/CampusViewModel.previewFromDeparture`. 시험 `FirstFixDisplayTest.anOldCachedPositionBeforeAnyNewOneStillWaitsAndDrawsNothing`, `.aPositionTooOldOrTooInaccurateToAcceptIsNotAFirstPositionEither`, `.afterOneNewPositionTheLastOneIsKeptWhenItCanNoLongerBeConfirmed`, `.waitingAgainAfterAPositionKeepsItsTimeAndStartsWithTheSameWords`, `FirstFixNotGuidanceTest.onlyAnOldPositionLeavesGuidanceWithoutOneWhileTheScreenWaits`, `.guidanceStartsAndAdvancesFromRealPositionsExactlyAsBefore` | 안 됨 | "새 위치"의 기준은 위치 게이트가 받아들인 위치(측정 5초 이내, 정확도 30m 이내)다. 그 전에는 오래된 캐시 위치나 30m보다 부정확한 위치만 들어와도 "위치 확인 중"이고 아무것도 그리지 않는다. 표시만 바꿨다 |
| RF-10 | 위치를 유효·불확실·오래됨·확인 불가 4단계로 표시한다 | 구현됨 | `displayLocation`, `locationMessage`, `CampusMap`의 점 색. 시험 `DisplayLocationTest.boundariesAndMarkerExpiry`, `.oldAcceptedFixUsesItsOwnTimestampAndReasonsSurvive` | 안 됨 | |
| RF-11 | 확인 불가 상태에서는 마지막 위치와 그 시각을 표시하고 위치 점을 움직이지 않는다 | 구현됨 | `displayLocation`이 채우는 `MapLocationState.lastKnown`, `locationMessage`("위치 확인 불가 · 마지막 위치 14:03:21"), 그리는 곳 `CampusMap`·`K/ui/map/CampusOverview`·`K/rendering/CampusRenderer.userMarkerLastKnown`·`K/ui/navigation/NavigationScreen`·`K/ui/map/RoutePreviewScreen`. 시험 `LastKnownLocationTest`(7개), `LastKnownNotGuidanceTest`(2개) | 안 됨 | 이번에 구현했다. 표시만 바꾼다. 위치 선택·진행·도착·이탈·기록에는 들어가지 않는다 |

## BLE 위치 추정

| ID | 요약 | 판정 | 근거 | 기기 확인 | 비고 |
|---|---|---|---|---|---|
| RF-09 | 폰에 저장된 KNN 모델과 현재 RSSI 패턴으로 위도, 경도, 추정 범위를 계산한다. 입력은 센서 ID와 RSSI뿐이다 | 구현됨 | `K/positioning/KnnEstimator.estimateKnn`, `BlePositionTracker.onWindow`, `BundleModelLoader.loadInstalledModel`, `tools/ble_positioning.py`. 시험 `KnnFixtureTest.knnCasesMatchFixture`, `BlePositionTrackerTest.specRowsMatchFixtureThroughTracker`, `tools/test_ble_positioning.py` | 안 됨 | 기본 지도에는 모델이 없다. 묶음을 설치해야 추정이 나온다. 실제 자료 모델로 돌려 보지 않았다 |
| RF-52 | 비교 모드에서 BLE 추정 위치와 GPS 위치를 다른 모양으로 지도에 함께 표시하고 두 위치 사이의 거리를 보여 준다. 추정이 없으면 "BLE 추정 없음" | 구현됨 | `K/ui/map/BleComparisonSource`, `BleComparisonLayer`. 시험 `BleComparisonReadoutTest.noEstimateReasons`, `.distanceOnlyForValidFreshGpsFix`, `.cardLines` | 안 됨 | 홈과 경로 미리보기의 2D 지도에서만 표시한다 |
| RF-12 | 지도에 수신 가능·불안정·미수신·미조사 구역을 다른 색으로 표시한다. 켜고 끌 수 있다 | 구현됨 | `K/ui/map/CoverageLayer`, `K/data/repository/CampusJson.readCoverage`. 시험 `CoverageLayerTest.fixtureCellsShowTheirZoneAndTheRestIsUnsurveyed`, `.zonesDifferByMoreThanColour` | 안 됨 | 기본 지도에는 구역 자료가 없어 전부 미조사로 보인다 |
| RF-60 | 서버에서 받은 관측을 세션 단위로 학습용과 시험용으로 나눠 모델 파일을 내고, 시험 세션으로 오차를 계산한다 | 구현됨 | `tools/ble_train.py`, `server/knn/train.py`. 시험 `tools/test_ble_train.py`, `tools/test_server_knn_train.py` | 필요 없음 | 실제 자료로는 돌리지 않았다 |
| RF-61 | 수신 창 표본으로 25m 격자별 구역을 판정해 지도 파일의 수신 구역으로 낸다 | 구현됨 | `tools/ble_coverage.py`. 시험 `tools/test_ble_coverage.py` | 필요 없음 | 실제 자료로는 돌리지 않았다 |

## 지도와 경로

| ID | 요약 | 판정 | 근거 | 기기 확인 | 비고 |
|---|---|---|---|---|---|
| RF-13 | 폰에 저장된 지도로 캠퍼스 전체를 표시한다 | 구현됨 | `K/ui/map/CampusMapPanel`, `CampusOverview`, `K/CampusApplication.campus`. 시험 `BundledCampusTest.readsWholeMap` | 됨 | `campus-route/docs/C1_HANDOFF.md`: 2026-12-01 빌드에서 사용자가 앱 실행과 지도 표시를 확인했다고 알림. 지금 빌드로는 다시 보지 않았다 |
| RF-14 | 폰에 저장된 목적지 목록에서 건물 이름으로 검색하고 선택한다 | 구현됨 | `K/ui/map/DestinationSearchScreen`. 시험 `DestinationSearchControllerTest.searchesKoreanNamesAndAliasesWithoutWhitespaceOrCaseSensitivity` | 안 됨 | |
| RF-15 ★ | 보행로 그래프에서 A*로 최단 경로를 계산해 경로 선과 거리를 표시한다 | 설계와 다름 (팀 결정) | `K/routing/AStar.find`, `Departure.planFromPosition`. 시험 `AStarTest`, `DepartureTest.noDistanceLimit`, `BundledCampusTest.shortestDistancesOnRealMap` | 안 됨 | 보행로까지 30m 제한을 두지 않고 직선 연결 구간으로 잇는다 |
| RF-16 | 안내 중 현재 위치와 남은 거리를 갱신한다. `gps` 유효 위치(정확도 20m 이내)가 목적지 지점 15m 이내이고 남은 경로가 20m 이하인 것이 연속 2회면 도착 | 구현됨 | `K/ui/CampusViewModel.updateLocation` → `K/routing/GuidanceTracker.update`. 시험 `GuidanceTrackerTest.arrivesOnSecondConsecutiveFix`, `.arrivalLimitsAreInclusive`, `CampusViewModelTest.arrivesOnSecondValidFixDespiteInvalidOnesBetween` | 안 됨 | RF-55 팀 결정에 따라 네트워크 위치도 유효 위치로 받는다 |
| RF-17 | `gps` 유효 위치가 경로에서 "20m와 정확도 반경 중 큰 값"보다 멀리 벗어난 것이 연속 3회면 다시 계산한다. 공유 경로 안내 중에는 다시 계산하지 않는다 | 구현됨 | `GuidanceTracker.update`, `CampusViewModel.replan`·`policyFor`. 시험 `GuidanceTrackerTest.thirdConsecutiveOffRouteFixSignalsRecalculationOnce`, `CampusViewModelTest.sharedRouteShowsOffRouteWithoutRecalculating` | 안 됨 | RF-16과 같다 |
| RF-18 ★ (보통) | 출발지를 직접 고른다. 위치 기능을 끄고 출발지를 골라 경로가 표시돼야 한다 | 설계와 다름 (팀 결정) | `CampusViewModel.previewFromDeparture`. 시험 `CampusViewModelTest.manualDeparturePreviewsWithoutLocationAndGuidanceReplansFromRealFix` | 안 됨 | 실내 출발을 막지 않는다. 고른 출발지는 미리보기용이고 안내 시작은 실제 위치가 필요하다 |
| RF-19 | 목적지까지 이어진 보행로가 없으면 "경로 없음"을 표시한다 | 구현됨 | `DepartureResult.NoConnectedPath`. 시험 `DepartureTest.disconnectedDestinationHasNoPath`, `CampusViewModelTest.departureWithoutConnectedPathSaysSo`, `BundledCampusTest.disconnectedRealDestinations` | 안 됨 | |

## 전송

| ID | 요약 | 판정 | 근거 | 기기 확인 | 비고 |
|---|---|---|---|---|---|
| RF-20 | 팀 서버에 닿지 않으면 관측과 수신 창 표본을 폰에 보관하고 전송 대기 건수를 표시한다 | 구현됨 | `A/ObservationStore`, `A/ScanWindowStore`, `A/CollectionEngine.status`, `K/ui/navigation/NavigationServerStatus`의 `transferCounts`·`navigationStatusText`. 시험 `BatchFailureTest.bothQueuesRetryOutagesAndOnlyRejectExplicitErrors`, `NavigationStatusTextTest.scanWindowSamplesWaitingForTheServerAreCountedAsWaiting`, `.onlyRecordingsStillOwedToAServerAreWaiting` | 안 됨 | 안내 화면의 "전송 대기"는 관측 + 수신 창 표본 + 제출 대기·응답 미확인인 이동 기록이다. 30초마다 다시 센다. 저장소에서 건수를 읽어 오는 부분은 단위 시험이 없다 |
| RF-21 | 수집 중에는 대기 관측을 최대 100건씩 약 30초마다 보낸다. 멈춘 뒤에는 전송 버튼으로 보낸다 | 구현됨 | `A/CollectionEngine.uploadTick`, `A/BatchUploader.uploadOnce` | 안 됨 | 단위 시험은 `BatchFailureTest`가 묶음 전송을 본다. 30초 주기는 기기 확인이 남았다 |
| RF-22 | 서버는 한 번에 1~200건을 받아 저장하고 관측마다 결과(저장·중복·오류)를 응답한다 | 구현됨 | `server/api.py` `Store.batch`·`validate_record`. 시험 `server/test_api.py` `test_partial_ack_and_failed_parse_rssi_are_retained` | 필요 없음 | |
| RF-23 | 같은 `record_id`가 같은 내용으로 다시 오면 저장하지 않고 중복으로 응답한다 | 구현됨 | `Store.batch`. 시험 `test_lost_ack_same_batch_and_new_batch_are_idempotent`, `test_conflicting_id_does_not_replace_original` | 필요 없음 | |
| RF-24 | 서버가 저장 또는 중복으로 응답한 관측만 전송 완료로 표시한다. 오류로 응답한 관측은 "전송 실패"로 표시하고 다시 보내지 않는다 | 구현됨 | `A/BatchUploader.classify`, `Outcomes.save`, `K/ui/navigation/NavigationServerStatus`의 `transferCounts`·`navigationStatusText`. 시험 `DataLayerTest.onlyExplicitMatchingRecordAcksAreCompleted`, `.contradictoryAckKeepsRecordPending`, `ScanWindowUploadTest.onlyUnambiguousWindowAcksFromThisBatchAreApplied`, `NavigationStatusTextTest.refusedItemsAreNotWaitingAndAreCountedApart`, `.theLineShowsWaitingAndShowsFailedOnlyWhenThereIsAny` | 안 됨 | 안내 화면은 실패가 있을 때만 "전송 실패 M건"을 대기와 따로 보여 준다. 수집 화면은 관측과 수신 창의 대기·실패를 각각 보여 준다(`CollectionEngine.sync`) |
| RF-58 | 서버는 수신 창 표본을 1~200건씩 받아 저장하고 건마다 결과를 응답한다. 같은 `window_id`는 중복 | 구현됨 | `Store.batch(windows=True)`, `server/scan_windows.py`. 시험 `server/test_scan_windows.py` | 필요 없음 | |
| RF-59 | 관리자 토큰으로 요청하면 관측과 수신 창 표본을 50건씩 차례로 내려 준다 | 구현됨 | `Store._sample_page`. 시험 `test_admin_observation_paging`, `test_admin_pages_preserve_windows_and_cursor_across_uploads` | 필요 없음 | |

## 지도 묶음

| ID | 요약 | 판정 | 근거 | 기기 확인 | 비고 |
|---|---|---|---|---|---|
| RF-25 | 지도·보행로·목적지·모델 4개 파일을 한 버전으로 발행하고 이전 버전으로 되돌린다 | 구현됨 | `Store.publish`·`rollback`. 시험 `test_publish_requires_approval_and_assets`, `test_failed_publish_preserves_current_release_and_rollback_checks_hash` | 필요 없음 | |
| RF-65 | 발행할 때 구조를 검사한다: 구간의 양 끝 지점과 목적지의 지점이 지점 목록에 있을 것, 세 지도 파일의 지도 버전이 같을 것, 모델의 센서 순서와 패턴의 길이가 같을 것 | 구현됨 | `validate_release_assets`. 시험 `test_invalid_bundle_never_replaces_current_or_publishes_candidate` | 필요 없음 | |
| RF-26 | 팀 서버에 닿는 상태로 앱을 실행하면 서버의 최신 버전을 확인한다 | 구현됨 | `K/data/repository/StartupMapUpdate`(`trigger`, `configuredTeamServer`), `K/CampusApplication.mapUpdate`, `K/MainActivity`의 `LaunchedEffect(guiding)`, `A/ReleaseInstaller.availableVersion`. 시험 `StartupMapUpdateTest`(11개), `StartupMapCheckServerTest`(3개), `ReleaseInstallerTest.availableVersionReadsOnlyTheManifestAndChangesNothing` | 안 됨 | 이번에 구현했다. 서버 주소와 앱 토큰이 저장돼 있을 때만 확인한다. 버전이 같으면 받지 않는다 |
| RF-27 | 4개 파일을 모두 받아 크기·해시·구조 검사를 통과할 때만 교체한다. 파일 하나 20MiB, 전체 80MiB를 넘으면 받지 않는다 | 구현됨 | `A/ReleaseInstaller.install`·`validateManifest`, `K/CampusApplication.validateBundle` → `K/data/repository/MapBundle.loadBundle`. 시험 `ReleaseInstallerTest.validatesCompleteRelease`, `.rejectsMissingAsset`, `.rejectsOversizedAsset`, `MapBundleTest.installerAssetNamesLoadAndRejectBrokenReferences`, `.oversizedTotalIsRefused` | 안 됨 | 받기부터 교체까지 한 번에 도는 단위 시험은 없다(기기 저장소가 필요하다) |
| RF-28 | 받기나 검사가 실패하면 기존 버전을 그대로 쓴다 | 구현됨 | `ReleaseInstaller.install`, `K/data/repository/CampusRepository.BundleCampusRepository.load`. 시험 `MapBundleTest.failedCheckUsesBasicMap`, `StartupMapUpdateTest.aFailedDownloadKeepsTheOldVersionAndIsNotRepeated` | 안 됨 | |
| RF-29 | 안내 중에는 교체하지 않고 안내가 끝난 뒤 적용한다 | 구현됨 | `ReleaseInstaller.setGuidanceActive`·`guidanceActive`, `StartupMapUpdate`. 시험 `ReleaseInstallerTest.overlappingGuidanceOwnersBlockInstallAndRollbackUntilBothEnd`, `StartupMapUpdateTest.duringGuidanceNothingIsInstalledAndItIsAppliedOnceGuidanceEnds`, `.guidanceThatStartsDuringTheDownloadPostponesTheInstallUntilItEnds`, `StartupMapCheckServerTest.installerHeldByGuidanceIsLeftAloneUntilReleased` | 안 됨 | 이번에 "끝난 뒤 적용"을 더했다. 앱 실행 시 확인에 한한다. "지도 업데이트" 버튼은 안내 중에 메뉴에 나오지 않는다 |
| RF-30 | 앱에 기본 지도를 넣어, 한 번도 받지 않아도 지도와 경로 계산을 쓴다 | 구현됨 | `assets/gaesin_campus.json`, `AssetCampusRepository`. 시험 `BundledCampusTest`, `MapBundleTest.nothingInstalledUsesBasicMap` | 됨 | RF-13과 같은 기록 |
| RF-53 | 발행하거나 되돌릴 때 공개 중인 지도 위 공유 경로를 새 보행로로 다시 검사한다. 통과하지 못하면 "재확인 필요"로 바꾼다 | 구현됨 | `Store.recheck_routes`. 시험 `server/test_shared_routes.py` `test_graph_lifecycle`, `test_admin_release_list_tracks_rollback_and_route_recheck` | 필요 없음 | |
| RF-54 | 묶음을 교체하면 폰에 저장된 지도 위 공유 경로를 다시 검사한다. 통과하지 못하면 "지도 변경으로 사용 불가"를 표시하고 안내 시작을 막는다 | 구현됨 | `K/sharing/SharedRouteArchive.judgeStoredRoute`, `CampusViewModel.startShared`. 시험 `SharedRouteArchiveTest.afterMapChangeBrokenGraphRouteStaysStoredAndIsMarked`, `CampusViewModelTest.sharedRouteThatNoLongerFitsTheMapDoesNotStartAndGivesTheReason` | 안 됨 | 목록을 읽을 때와 안내를 시작할 때 판정한다. 앱 실행 중 지도가 바뀌면 화면을 새 지도로 다시 만든다(`MainActivity`의 `key(model)`) |

## 걸은 길의 기록과 공유

| ID | 요약 | 판정 | 근거 | 기기 확인 | 비고 |
|---|---|---|---|---|---|
| RF-31 ★ | 경로 기록 동의. 동의하지 않으면 이동 기록을 남기지 않는다 | 설계와 다름 (팀 결정) | `K/ui/shared/RouteRecordBar` → `RouteRecordingService`. 시험 `ServerSharingTest.recordsOnlyPostConsentGpsAndSplitsGaps` | 안 됨 | 안내 시작 전이 아니라 안내 중에 묻는다 |
| RF-32 ★ | 동의한 경우 안내 종료까지 위치를 저장한다. 화면을 꺼도 계속한다. 기록점마다 시각, 좌표, 정확도, 상태, 구간 번호를 둔다 | 설계와 다름 (팀 결정) | `K/sharing/RouteRecordingService`, `RouteRecording.append`. 시험은 위와 같다 | 안 됨 | GPS 위치만 기록한다 |
| RF-33 | 안내가 끝나면 기록을 지도에서 확인하고 이름(필수)과 설명(선택)을 적어 보내거나 삭제한다. 기록점이 2개 미만이면 제출할 수 없다 | 구현됨 | `K/ui/shared/RouteExchangeScreen`의 "검토·제출", `K/sharing/RecordingStore.prepare` | 안 됨 | 화면 단위 시험 없음. 기록점이 2개 미만이거나 이름이 비면 사유 대신 일반 오류 문구가 나온다 |
| RF-34 | 팀 서버에 닿지 않으면 제출할 기록을 폰에 보관했다가 연결되면 보낸다. 여러 번 보내도 서버에는 한 건만 생긴다 | 구현됨 | `K/sharing/SubmissionActions.resendPending`·`submit`, `RecordingStore.resendPendingAndRefresh`, `RouteExchangeScreen`("내 기록"을 열 때와 "내 제출 새로고침"), 서버 `Store.candidate`. 시험 `PendingResendTest`(8개), `server/test_api.py` `test_candidate_retry_after_restart_returns_current_status` | 안 됨 | 이번에 자동 재전송을 구현했다. 백그라운드에서 보내지는 않는다 |
| RF-35 | 관리자가 웹 화면에서 이동 기록을 구간별로 보고 사유와 함께 승인하거나 거절한다 | 일부 | `server/admin.html` `detail()`, `Store.transition`. 시험 `test_review_requires_transition_and_keeps_history` | 안 됨 | 구간별 보기와 지도가 없다. JSON 원문으로 보여 준다. 화면 작업이라 남겼다 |
| RF-36 | 승인된 제출에 대해 관리자가 확인한 길 모양과 출발 위치 설명으로 만든 공유 경로만 목록에 올린다. 좌표선은 캠퍼스 경계 안이어야 하고, 샛길 포함 경로는 끝점이 목적지 지점 30m 이내여야 한다. 제출 한 건에 공개 중인 공유 경로는 하나다. 제출이 철회되면 함께 철회한다. 제출자의 기기·세션 정보를 넣지 않는다 | 구현됨 | `Store.create_route`, `server/shared_routes.py`. 시험 `test_graph_lifecycle`, `test_polyline_boundary_and_endpoint`, `server/test_submissions.py` `test_active_route_and_withdrawal` | 필요 없음 | 저장소 코드 기준이다. 운영 장비에는 승인 시 GPS 기록을 그대로 공개하는 패치가 걸려 있다고 서버 인계 문서가 적는다. 유지할지는 팀이 정한다 |
| RF-37 | 공유 경로 목록(이름, 출발 위치, 목적지, 거리, 샛길 포함 여부)을 본다. 현재 위치를 알면 출발 위치까지의 직선 거리도 본다 | 구현됨 | `RouteExchangeScreen`, `K/sharing/ServerRouteCodec.catalog`, `RouteSearch.searchRoutes`. 시험 `ServerRouteCodecTest.documentedCatalogIsRead`, `RouteSearchTest.withPositionOrdersByStraightDistanceToStart` | 안 됨 | |
| RF-38 | 목록에서 골라 폰에 저장한다. 지도 위 공유 경로는 지도 버전이 같고 지점이 순서대로 이어질 때만, 샛길 포함 경로는 캠퍼스 범위와 끝점 조건을 만족할 때만 저장한다 | 구현됨 | `ServerRouteCodec.detail`, `SharedRoute.resolve`, `SharedRouteArchive.save`. 시험 `ServerRouteCodecTest.graphNeedsThePhonesMapVersion`, `.graphNodesMustExistBeJoinedInOrderAndEndAtTheDestination`, `.polylineMustEndWithinThirtyMetresOfTheDestinationNode` | 안 됨 | |
| RF-39 | 저장한 지도 위 공유 경로를 미리보기로 보여 주고 그 순서대로 안내한다. 인터넷 없이 동작한다 | 구현됨 | `K/ui/shared/SharedRoutesScreen`, `CampusViewModel.startShared`. 시험 `SharedRouteArchiveTest.wholeBodyIsStoredSoTheRouteOpensWithoutAnyOtherSource`, `CampusViewModelTest.sharedCanStartAtMiddleWithoutChangingItsGeometry` | 안 됨 | |
| RF-46 | 저장한 샛길 포함 공유 경로는 관리자가 확인한 선을 지도에 표시하고 "경로 보기"로 알린다 | 구현됨 | `SharedRoutesScreen`, `CampusMapPanel`. 시험 `SharedRouteArchiveTest.polylineKeepsEveryCoordinateInOrderIncludingTheWayBack` | 안 됨 | |
| RF-47 | 샛길 포함 공유 경로의 "따라가기": `gps` 유효 위치를 선 위의 가장 가까운 점에 맞춰 남은 거리를 갱신하고 선의 끝점 기준으로 도착을 판정한다 | 구현됨 | `startShared` → `GuidanceTracker`. 시험 `GuidanceTrackerTest.progressIsMeasuredAlongAPlainPointLine`, `.showOnlyReportsOffRouteButNeverSignals` | 안 됨 | RF-55 팀 결정에 따라 네트워크 위치도 받는다 |
| RF-48 (보통) | 관리자가 공유 경로를 철회하면 다음에 목록을 받을 때 저장본에 "철회됨"을 표시하고 여는 것을 막는다 | 구현됨 | `SharedRouteStore.markWithdrawn`, `judgeStoredRoute`. 시험 `SharedRouteArchiveTest.withdrawnRouteIsMarkedButKept`, `CampusViewModelTest.withdrawnSharedRouteDoesNotStartAndGivesTheReason` | 안 됨 | |
| RF-56 | 저장한 공유 경로를 열면 시작점과 끝점을 표시한다. 경로 선에서 30m 이내면 가장 가까운 점부터, 넘으면 시작점까지의 접근 구간부터 안내한다 | 구현됨 | `K/sharing/SharedStart.decideSharedStart`, `CampusMap`, `CampusRenderer`. 시험 `SharedStartTest.thirtyMetresFromTheLineIsStillOnItAndBeyondIsNot`, `.farFromTheStartApproachesTheWalkwayPointClosestToIt` | 안 됨 | |
| RF-57 | 관리자 웹에서 모든 상태의 공유 경로 목록과 발행된 묶음 버전 목록을 보고, 철회와 되돌리기를 이 목록에서 한다 | 구현됨 | `Store.admin_routes`·`release_list`·`withdraw_route`, `server/admin.html`. 시험 `test_manager_lists_and_withdraws_active_and_invalidated_routes`, `test_admin_release_list_tracks_rollback_and_route_recheck` | 안 됨 | 화면은 브라우저에서 본 기록이 없다 |
| RF-63 (보통) | "내 기록"에서 내 제출의 상태, 거절 사유, 공개 여부를 본다. 앱을 실행하거나 이 화면을 열 때 새로 받는다 | 구현됨 | `RouteExchangeScreen`의 `LaunchedEffect(tab,token,server)`, `SubmissionActions.refreshStatuses`, 서버 `Store.submission_status`. 시험 `SubmissionActionsTest.batchesFiftyCachesUnknownAndSkipsOtherServer`, `server/test_submissions.py` | 안 됨 | 화면을 열 때 받는다. 앱 실행 때는 받지 않는다 |
| RF-64 | "내 기록"에서 내 제출을 철회한다. 그 제출로 만든 공유 경로도 함께 철회된다. 제출 요청 ID로 본인을 확인한다 | 구현됨 | `SubmissionActions.withdraw`, 서버 `Store.withdraw_submission`. 시험 `SubmissionActionsTest.withdrawalConfirmsBeforeUpdatingAndReturnsPublishedRoute`, `test_active_route_and_withdrawal` | 안 됨 | |
| RF-66 | 공유 경로를 순서 있는 지점 ID(`graph`) 또는 순서 있는 좌표선(`polyline`)으로 저장한다. 주소만 저장한 것을 저장 완료로 보지 않는다 | 구현됨 | `SharedRouteArchive.encode`·`add`. 시험 `SharedRouteArchiveTest.routeThatWasOnlyListedIsNotFoundAmongStoredRoutesAfterRestart` | 안 됨 | |
| RF-67 | 공유 경로를 목적지 일치, 이름·출발 설명 부분 검색, 시작점 근처 순으로 찾는다. 서버에 닿지 않으면 저장된 경로에 같은 검색을 적용한다 | 구현됨 | `K/sharing/RouteSearch.searchRoutes`. 시험 `RouteSearchTest.serverListingAndStoredRoutesUseTheSameRules` 등 | 안 됨 | 서버에 닿지 않으면 문구로 알리고, 받은 경로 탭에서 같은 검색을 쓴다 |
| RF-68 | 저장된 공유 구간의 순서와 방향을 유지한다. 접근 구간만 A*로 계산하고 공유 구간을 최단 경로로 바꾸지 않는다. 중간부터 시작하면 남은 부분만 안내한다고 알린다 | 구현됨 | `decideSharedStart`, `CampusViewModel.policyFor`. 시험 `SharedStartTest.onTheLinePartWayIsMidEntryFromTheClosestPoint`, `CampusViewModelTest.joiningTheSharedLinePartWayIsFlaggedAsMidEntryUntilGuidanceEnds` | 안 됨 | |
| RF-40~43 | 새 구간 등록, 보행로 반영, 경로 2종 추천, 건물 통과 표시 | 후속 (대상 아님) | 만들지 않았다 | 해당 없음 | |

## 비기능

| ID | 요약과 통과 기준 | 판정 | 근거 | 기기 확인 | 비고 |
|---|---|---|---|---|---|
| NRF-01 | 지원 대상은 Android 12 이상. 설치는 8.0부터 된다. 기준: 12~13 기기 1대와 14 이상 기기 1대에서 메인 흐름 성공 | 구현됨 | 두 앱의 `build.gradle.kts`: `minSdk = 26`, `targetSdk = 37` | 안 됨 | 두 기기의 메인 흐름은 기기 확인 목록 1절 |
| NRF-02 | 캠퍼스의 기존 센서 광고만 쓴다. 기준: 설계 검토 | 구현됨 | 수신 스캔뿐이다. 연결(`connectGatt`)과 광고 송신 코드가 없다 | 필요 없음 | |
| NRF-03 | 온라인·오프라인 모두 스마트폰 위치 기능으로 위치를 확인한다. 위치를 얻지 못했을 때 임의의 위치를 만들지 않는다. 기준: 데이터를 끈 야외에서 안내 | 구현됨 | `AndroidLocationFeed`, `LiveLocationGate`. 시험 `MapLocationTest.absentAccuracyIsNotInvented`, `LiveLocationGateTest.noNewMeasurementDoesNotAdvancePosition` | 안 됨 | |
| NRF-04 | 위치 권한을 거부하면 지도·검색·저장한 경로 보기만 제공한다. 주변 기기 권한만 거부하면 BLE 수집만 하지 않는다. 백그라운드 위치 권한은 요청하지 않는다. 기준: 권한별 거부 시 동작 | 구현됨 | `CampusViewModel.start`(유효 위치 없으면 거부), `RouteRecordBar`("근처 기기 권한 없음 · GPS만 기록"), 두 매니페스트에 백그라운드 위치 권한 없음. 시험 `LiveLocationGateTest.permissionRevocationRemovesPosition` | 안 됨 | 권한 조합별 화면 흐름은 단위 시험이 없다. 기기 확인이 필요하다 |
| NRF-19 | 팀 서버는 VPN 안에서만 열린다. 기준: 설계 검토 | 일부 | `deploy/raspberry-pi/install.py`가 `SENSORAE_HOST=0.0.0.0`을 쓴다 | 필요 없음 | 코드로 강제하지 않는다. VPN 인터페이스만 여는 설정이나 방화벽 절차가 저장소에 없다 |
| NRF-05 | 데이터를 모두 끈 상태에서 지도, 검색, 경로 계산, GPS 안내, 저장한 공유 경로 열기, 관측 저장, 이동 기록 저장이 된다. 기준: 일곱 동작 모두 성공 | 구현됨 | 지도·검색·A*·위치·`SharedRouteStore`·`ObservationStore`·`RecordingStore` 모두 폰 안에서 돈다. 시험 `SharedRouteArchiveTest.wholeBodyIsStoredSoTheRouteOpensWithoutAnyOtherSource` | 안 됨 | 비행기 모드 확인은 기기 확인 목록 2절 |
| NRF-06 | BLE 신호가 없어도 GPS가 유효하면 안내와 기록이 된다. 기준: 5분 안내, 비정상 종료 0회 | 구현됨 | 안내 경로에 BLE 의존이 없다. 시험 `BleIsolationTest.guidanceLocationEntryPointsStayGpsOnly` | 안 됨 | |
| NRF-07 | 서버에 닿지 않아도 안내는 계속되고 관측과 기록은 폰에 남는다. 기준: 다시 연결한 뒤 대기 건수 0 | 구현됨 | 먼저 저장하고 나중에 보낸다. 시험 `BatchFailureTest`, `PendingResendTest.unreachableServerChangesNothingAndDoesNotFail` | 안 됨 | |
| NRF-08 (보통) | 앱 실행 후 지도 표시 시간. 기준: 10회 중앙값 3초 이내 | 일부 | 지도는 `MainActivity`에서 읽는다 | 안 됨 | 측정 기록이 없다 |
| NRF-09 (보통) | 목적지 선택 후 경로 표시 시간. 기준: 10쌍 모두 1초 이내 | 일부 | 시험 `RoutePlanningTimeTest.tenFixedPairsAreEachPlannedWithinOneSecond` | 안 됨 | PC 참고값, 기기 측정 필요. 단위 시험은 계산 시간만 잰다 |
| NRF-10 (보통) | 야외 위치 갱신 간격. 기준: 5분 보행, 간격 중앙값 2초 이내 | 일부 | `AndroidLocationFeed`가 1초 간격을 요청한다 | 안 됨 | 측정 기록이 없다 |
| NRF-18 (보통) | 안내에 쓸 수 있는 첫 유효 `gps` 위치까지의 시간. 기준: 온라인 30초 이내, 오프라인 120초 이내 (각 5회 중 4회 이상) | 일부 | 재는 대상인 위치 수신은 있다 | 안 됨 | 측정 기록이 없다. 앱에 시간을 보여 주는 화면이 없어 시계로 잰다 |
| NRF-11 (보통) | BLE 추정 위치의 오차. 기준: 학습에 쓰지 않은 세션의 쌍 100개 이상에서 중앙값 30m 이내 | 일부 | `tools/ble_train.py` `evaluate-server-model`, `server/knn/train.py`의 `report.json`. 시험 `tools/test_server_knn_train.py` | 안 됨 | 도구는 있다. 실제 자료로 돌리지 않아 오차 값이 없다 |
| NRF-12 (보통) | 관측 100건 묶음의 서버 응답. 기준: 20회 모두 3초 이내 | 일부 | 받는 쪽 `Store.batch`는 있다 | 안 됨 | 측정 도구와 기록이 없다 |
| NRF-13 | 전송 무결성. 기준: 폰과 서버의 `record_id` 대조: 누락 0, 중복 저장 0 | 일부 | `ObservationStore.pendingPayloads`, `BatchUploader.classify`, 서버 `Store.batch`. 시험 `DataLayerTest`의 응답 처리 3개, `test_lost_ack_same_batch_and_new_batch_are_idempotent` | 안 됨 | 중복 저장 0은 서버가 보장한다. 폰 CSV와 서버를 대조하는 도구가 없다 |
| NRF-14 | 크기나 해시가 맞지 않는 파일은 설치하지 않는다. 기준: 손상 파일 설치 안 됨, 기존 버전 유지 | 구현됨 | `ReleaseInstaller.download`·`verifyInstalled`. 시험 `ReleaseInstallerTest.rejectsHashNotSha256`, `.rejectsOversizedAsset` | 안 됨 | 손상된 파일을 실제로 받아 거부하는 것은 기기 확인이 남았다 |
| NRF-15 | 앱 요청과 관리자 요청은 다른 토큰으로 인증한다. 관리자 토큰은 앱에 넣지 않는다. 기준: 토큰 없음·틀린 토큰·앱 토큰 모두 401 | 구현됨 | `server/api.py` `Application.authorize`. 앱 코드에 관리자 경로 호출이 없다. 시험 `test_admin_token_cannot_be_replaced_with_app_token`, `test_errors_and_auth` | 필요 없음 | |
| NRF-16 | 이동 기록은 동의한 안내에서만 저장·전송한다. 이름·학번을 받지 않는다. 공유 경로에 제출자 정보가 없다. 기준: 동의 없는 제출 거부 | 구현됨 | `RouteRecordBar`, `RouteRecording.payload`, 서버 `Store.candidate`. 시험 `ServerSharingTest.recordsOnlyPostConsentGpsAndSplitsGaps`, `test_candidate_requires_consent_and_same_session_evidence` | 안 됨 | |
| NRF-17 (보통) | 안내 화면에서 위치 상태, 위치 출처, 서버 연결 상태(3종), 전송 대기 건수를 본다. 기준: 네 항목이 실제 상태와 같음 | 일부 | `NavigationScreen`, `locationMessage`, `NavigationServerStatus` | 안 됨 | 서버 상태 문구가 "서버 미설정"까지 4종이다. 출처는 위치가 유효할 때만 보인다. |
| NRF-20 | 거절·철회된 제출의 기록점은 30일 뒤 서버에서 지운다. 나머지는 프로젝트 종료 후 30일 안에 지운다. 기준: 보관 기간 도구 | 구현됨 | `server/maintenance.py` `cleanup`. 시험 `server/test_maintenance.py` | 필요 없음 | 운영 장비에 타이머를 설치했다는 기록은 없다 |
| NRF-21 | 서버 DB를 하루 1회 백업하고 최근 7개를 보관한다. 주 1회 팀원 PC로 복사한다. 기준: 백업으로 띄운 서버의 건수가 원본과 같음 | 구현됨 | `maintenance.backup`·`verify`, `deploy/raspberry-pi/sensorae-maintenance.timer`. 시험 `test_rotation_and_verification`, `test_live_backup_and_restored_http_counts` | 필요 없음 | 주 1회 PC 복사는 사람이 한다. 운영 장비 설치 기록은 없다 |
| NRF-22 | 기기별 GNSS 확인: 시험 기기의 모델명·Android 버전, GNSS 탑재 여부, GPS 제공자 활성화, 정밀 위치 권한을 기록한다. 데이터를 끈 상태에서 `gps`의 새 측정 시각과 좌표가 변하는지 본다. 기준: 기기별 기록 | 없음 | 기록 문서가 없다 | 안 됨 | 적을 표를 기기 확인 목록 7절에 두었다 |
