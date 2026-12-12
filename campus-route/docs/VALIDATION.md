# 검증 기록

## 2026-12-01 C-1 기본 길 안내와 지도 묶음

- testDebugUnitTest / assembleDebug / lintDebug 성공. JVM 시험 159개 통과, 실패/오류 0.
- Python 시험 8개 통과(기존 지도 가져오기 4개 + 묶음 내보내기 4개).
- 실제 지도의 출발·도착 12쌍 최단 거리를 별도 Python Dijkstra 값과 대조했다.
- 내보낸 묶음을 `feature/ae-base` 서버 코드로 임시 폴더에 발행하고 읽었다. 실제 서버 발행은 하지 않았다.
- 기기: 사용자가 앱 실행과 지도 표시를 확인했다고 알려 왔다(4.5 시점). 야외 보행 중 진행·이탈·재계산·도착은 미수행이다.

## 2026-11-24 접이식 목적지 패널과 하단 탭

- testDebugUnitTest / assembleDebug / lintDebug 성공.
- API 37 에뮬레이터에 최신 APK 설치 후 홈 지우기 제거, 기본 목적지 한 행, 손잡이 위 드래그 펼침, 공유 경로 탭 이동 및 지도 복귀 확인.
- 스크린샷: screenshots/compact-home.png, screenshots/expanded-destinations.png. 실제 Galaxy S26+ 확인은 미수행.
- 사용자 요청으로 GitHub 푸시하지 않음.

## 2026-11-18 위치 점과 방향 화살표

- 사람 메시를 제거하고 흰 테두리의 파란 위치 점, 작은 삼각 방향 표시, 반투명 강조 영역을 적용했다. 2D 화살표에도 흰 테두리를 적용했다.
- 위치 없음은 숨김, 불확실한 위치는 회색, 방향 미수신/불확실 상태는 화살표 숨김 정책 유지. 실제 수신 좌표 동기화 유지.
- testDebugUnitTest / assembleDebug / lintDebug 성공. 79개 테스트 통과, 실패/오류 0.
- API 37 에뮬레이터 시험 좌표로 실외 안내를 시작해 사람 제거와 점/화살표 렌더링을 확인했다. screenshots/location-dot-pointer.png. 실제 Galaxy S26+ 현장 GPS 검증은 미수행.

## 2026-11-18 흰색 사람 모형 확대

- 사람 모형을 발바닥 기준 1.4배 확대하고 흰색과 회색 음영으로 변경했다. 둥근 손과 높인 시점을 유지하고 방향 화살표 길이를 비례 조정했다.
- testDebugUnitTest / assembleDebug / lintDebug 성공. 기존 79개 테스트 통과.
- API 37 에뮬레이터의 시험 위치로 실외 경로 안내를 시작해 흰색 모형과 크기를 확인했다. screenshots/avatar-large-white.png. 실제 Galaxy S26+ 및 현장 GPS 검증은 미수행.

## 2026-11-18 둥근 손 · 사람 비율 · 높은 시점

- 머리/목/몸통/골반/다리/발을 이어진 사람 비율로 조정하고 팔 끝에 둥근 손을 추가했다. 남색과 실제 위치 동기화는 유지한다.
- 안내 카메라 높이 15→19m, 전방 주시 거리 13→11m로 조정했다.
- testDebugUnitTest / assembleDebug / lintDebug 성공, 기존 79개 테스트 통과.
- API 37 에뮬레이터에서 실외 경로 시작 후 사람 모형, 둥근 손, 높아진 시점을 시각 확인했다. screenshots/avatar-round-hands-raised-camera.png. 실제 단말 GPU 확인은 별도다.


## 2026-11-18 실내 출발 · 정보 블록 정리 · 둥근 아바타

- 실외/실내 출발 선택, 현재 건물 검색/선택, 출구 밖 새 위치 확인 뒤 경로 계산을 연결했다. 건물 외곽 내부에서 임의 보행로로 붙이는 출발을 거부한다. 실내 경로/검증 출입구 자동 안내는 미구현이다.
- 지도 하단 상태 문구 블록을 제거하고 필수 권한/서비스 버튼과 출처 표기를 유지했다.
- OpenGL 둥근 남색 사람과 발밑 앵커에 연결된 방향 화살표로 변경했다. 위치 동기화 정책은 유지한다.
- 최종 testDebugUnitTest / assembleDebug / lintDebug 성공. JVM 79개 통과(건물 외곽/실외 확인 7개 추가), 실패/오류 0개.
- API 37 에뮬레이터에서 목적지 선택→실내 선택→NH관 선택→실외 확인 후 123학군단 인근 경로 시작, 최종 APK의 실외 출발과 아바타 화면을 확인했다. 좌표는 시험 주입값이며 실제 건물에서 걸어나온 실측이 아니다.
- screenshots/indoor-departure.png, screenshots/rounded-avatar.png. 실제 출입구·실내 측위·Galaxy S26+ 현장 검증은 별도다.


## 실제 위치 동기화 · Galaxy S26+ 대응

- LiveLocationGate로 지도/3D/진행 입력을 통일하고 3D 좌표의 독립 보간 지연을 제거했다. 새 측위 없이 진행하지 않는다.
- JVM 72개 통과(동기화 게이트 8개 추가), assembleDebug/lintDebug 성공.
- 1440×3120 / 시험 밀도 560dpi / 글자 100%, 130%에서 홈·상세·3D 안내 버튼과 영역을 확인했다. 스크린샷: s26plus-home-large.png, s26plus-navigation-large.png.
- 에뮬레이터 위치 서비스 중단 및 약 900m 좌표 점프에서 수신 대기로 바뀌고 남은 거리 602m를 유지함을 확인했다. 원래 좌표/화면 설정을 복원하고 이번에 시작한 시험 에뮬레이터를 종료했다.
- 실제 Galaxy S26+는 연결되어 있지 않았다. One UI·실외 GPS 보행 및 센서 지연은 현장 확인 전이다.


## 받은 공유 경로 탭

- 하단 탭, 빈 목록, 파일 선택기 JSON 가져오기, 목록/상세 지도, 공유 경로 안내, 삭제 확인을 추가했다.
- assembleDebug / testDebugUnitTest / lintDebug 성공. JVM 64개 통과(공유 경로 검증 8개 추가), 실패/오류 0개.
- API 37 에뮬레이터에서 시험 JSON을 시스템 파일 선택기로 가져오기, 상세 표시, 시작점 근처에서 공유받은 경로 안내 시작, 앱 재설치/재시작 후 목록 유지, 삭제 후 빈 목록을 확인했다. 시험 자료는 검증 후 삭제했다. AndroidRuntime 오류 없음.
- screenshots/shared-routes-list.png 및 shared-route-detail.png는 실제 타인 기록이 아닌 시험 자료 화면이다. 실제 서버·링크 수신 및 현장 보행 검증은 아니다.


## 공유 경로 색상 변경

- RouteOrigin.SHARED는 2D/3D에서 초록색, LOCAL은 파란색으로 표시한다. 공유 수신 기능 자체는 미연결이다.
- assembleDebug / testDebugUnitTest / lintDebug 성공. 기존 56개 테스트 통과. 공유 수신 화면의 기기 검증은 수행하지 않았다.

## 2026-11-17 D-1/D-2 실제 위치 안내 통합

- d1-ui 0590c14의 Java 검색/상세창을 가져와 D-2 Compose/OpenGL 지도와 연결했다. 원본 검색 테스트 12개 유지.
- assembleDebug / testDebugUnitTest / lintDebug --offline 성공. JVM 56개 통과: 기존 34개 + D-1 12개 + 실제 위치 경로/도착 10개. 실패/오류 0개. Lint 오류 0개, 경고 8개(버전 알림 6, 가져온 Java View의 생성자/문자열 경고 2).
- API 37 에뮬레이터에서 검색 목록→123학군단 선택→현재 위치 출발 3D 안내 확인. 약 601m 경로에 46개 시험 위치를 순서대로 주입해 남은 거리/회전 안내 갱신과 목적지 인근 도착 메시지를 확인했다. 이 시험은 실제 현장 GPS 측정이 아니다.
- 최종 APK 재설치 후 동일 출발 위치로 3D 안내 재실행, 위치 서비스 끄기→정확한 위치 수신 대기, 다시 켜기, 2D 지도 전환을 확인했다. 설정은 복원했다. AndroidRuntime 오류 로그 없음.
- 화면: screenshots/d1-d2-home.png, screenshots/d1-d2-route-map.png.
- 실제 단말 방향 센서 정확도·GPS 보행 품질·전체 접근성/작은 화면·프로세스 복원은 추가 검증이 필요하다. A/B BLE 융합·기록 공유·서버 연동 완료를 의미하지 않는다.



## 2026-11-17 D-2 현재 위치 표시

- CampusMapPanel에 위치 상태를 입력받도록 분리하고, 독립 앱에 포그라운드 위치 권한/Android LocationManager 어댑터를 연결했다. 기존 A/E 앱과 TeamBridge는 변경하지 않았다.
- 최종 assembleDebug, testDebugUnitTest, lintDebug --offline 성공. JVM 34개 통과(위치 상태/좌표 변환 10개 추가), 실패 0개. Lint 오류 0개·경고 6개.
- API 37 에뮬레이터에서 권한 전 현재 위치 없음, Android 위치 권한 승인, 주입한 개신캠퍼스 좌표 수신 후 점/정확도 반경 표시를 확인했다. 이는 에뮬레이터 시험 좌표이며 실제 휴대폰 GPS 현장 검증이 아니다.
- 오래된 last-known 위치에 신호 공백 표시, 위치 서비스 끄기에 실시간 위치 아님 안내를 확인했다. 검증 후 위치 서비스를 다시 켜고 최종 APK를 설치했다.
- 최신 화면: `screenshots/d2-location.png`. 위치는 메모리에서만 사용하고 저장/전송하지 않는다.
- 실제 단말의 GPS 품질, 대략적 권한/영구 거부 전체 시나리오, 백그라운드 복귀 및 D-1/A/B 통합은 추가 검증이 필요하다. 길찾기 이동은 기존 시뮬레이션이다.

아래는 이전 변경의 검증 기록이다.


## 최신 수정: 확대 클리핑·3D 둘러보기 (2026-11-17)

- 지도 컨테이너와 Canvas에 clipToBounds를 적용했다. 최대 확대에서도 검색창/하단 패널 침범이 없음을 Pixel 10 API 37 에뮬레이터에서 캡처로 확인했다.
- 실제 OpenGL `3D 둘러보기`를 추가했다. 확대 버튼과 3D→경로 안내 전환을 실행하고 렌더링을 확인했다.
- 건물 방향별 명암·바닥 투영 그림자·일반적인 층 구분선을 추가했다. 실측 창문/외관 모델은 아니다.
- 먼 거리 도로 깊이 충돌을 발견해 24비트 깊이 버퍼, 카메라별 near/far 및 평면 레이어 순서로 수정했다. 수정 후 캡처에서 도로 연속 표시를 확인했다.
- 확대 도로의 마디 모양 테두리는 전체 외곽/내부를 각각 한 레이어로 그려 수정했다.
- JVM 24개 통과. 최종 assembleDebug/lintDebug --offline 성공, 오류 0개, 버전 알림 경고 6개.
- APK를 테스트 에뮬레이터에 업데이트 설치했다. 앱 시작/3D 둘러보기/3D 경로 안내 확인, AndroidRuntime 오류 로그 없음.
- 캡처: `docs/screenshots/zoom-clipping.png`, `overview-3d.png`, `navigation-3d.png`. 확대 캡처는 도로 테두리 추가 수정 전이며 클리핑 결과를 기록한 것이다.
- 실제 휴대폰 GPU/성능, 모든 화면 크기 및 전체 경로 완주는 미검증이다.

아래는 이전 변경의 검증 기록이다.


## 최신 변경: 개신캠퍼스 실제 좌표·무채색 지도

2026-11-17: OSM 원본과 SMASH-CBNU의 ODbL 건물 윤곽을 연결했다. 기본 지도는 gaesin_campus.json으로 변경했다. 2D·3D를 밝은 무채색으로 통일하고 경로/위치만 파란색으로 유지했다.

- 건물 157개, 노드 1,572개, 간선 1,745개, 목적지 98개.
- Python 데이터/경계 테스트 4개 통과. 경계를 벗어나는 간선, 가짜 목적지 연결을 검사했다.
- JVM 테스트 24개 통과: A* 11개, 경로 재생 9개, 오목 건물 윤곽 삼각분할 4개.
- 최종 assembleDebug / testDebugUnitTest / lintDebug --offline: BUILD SUCCESSFUL (4초).
- Lint 오류 0개, 버전 업데이트 알림 6개.
- 목적지는 실제 출입구가 아닌 기존 경로의 건물 인근 지점이다. GPS/BLE는 여전히 미연결이다.
- 기기 화면 렌더링·터치·실제 보행 통행 가능 여부는 미검증이다.
- 추가 파일: tools/import_osm.py, tools/test_import_osm.py, data/osm/*, data/smash-cbnu/*, assets/gaesin_campus.json, assets/MAP_LICENSES.txt, rendering/FootprintMesh.kt, rendering/FootprintMeshTest.kt(테스트 소스).

아래는 초기 가상 지도 MVP의 이전 검증 기록이다.


일자: 2026-11-17 (Asia/Seoul)

## 환경

- 초기 작업 폴더는 비어 있었음. 기존 프로젝트/사용자 코드를 덮어쓰지 않음.
- macOS arm64, Android Studio JBR 25.0.2
- Android SDK Platform 37.0, Build Tools 36.0.0
- Gradle Wrapper 9.5.0, AGP 9.3.2, Kotlin/Compose compiler 2.2.10

## 실제 실행 결과

1. `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug`: BUILD SUCCESSFUL.
2. 회전 지점 표시 및 아이콘/백업 정책 수정 후 같은 작업을 `--offline`으로 실행: BUILD SUCCESSFUL.
3. 구형 Android 백업 설정 추가 후 `:app:assembleDebug :app:lintDebug --offline`: BUILD SUCCESSFUL (3초).
4. JVM 테스트: AStarTest 11개 + RoutePlaybackTest 9개 = **20개 통과**, 실패/오류/건너뜀 0개.
5. 최종 lint: **오류 0개, 경고 6개**. 모두 Gradle/라이브러리 새 버전 알림이며, 현재 빌드한 고정 버전을 유지함.
6. APK 생성: `app/build/outputs/apk/debug/app-debug.apk` (약 10MB), application ID `kr.ac.campusroute`, version 0.1.0, minSdk 26, targetSdk 37.
7. `aapt dump badging`으로 패키지와 런처 Activity(`kr.ac.campusroute.MainActivity`) 확인. 위치/BLE/카메라/인터넷 권한 없음. AndroidX 내부 receiver 보호용 권한만 포함.

## 단위 테스트 범위

- A*: 정상/예상 최단 경로, 단절, 출발=목적, 간선 비용, 직선거리보다 저렴한 간선의 최적성, 통행 금지, 일방향, 역방향, 미등록 ID, 음수 비용 거부, 비용 갱신.
- 재생/안내: 위치 보간, 회전 지점 진행, 도착 범위 제한, 1개 노드, 음수 진행 거리, 359→1도 각도 래핑, 각도 평활화, 직진 중간 노드 생략, 길이 0인 구간 처리.
- KNN/융합/QR 테스트는 해당 기능이 이번 1단계 범위에 없으므로 작성하지 않음.

## 수행하지 못한 검증

ADB 조회 결과 연결 기기 없음. 설치된 AVD 및 시스템 이미지 없음.
따라서 앱 설치/실행, 2D 터치, 실제 GPU의 3D 화면, 화면 회전/백그라운드 복귀, 도착 화면 전환, 비행기 모드에서의 실행은 **수동 검증 전**이다.
오프라인 Gradle 빌드 성공은 앱의 기기 오프라인 통합 테스트와 다르다.
README의 수동 검증 절차로 실제 기기에서 확인해야 한다.

## 생성 파일

- 루트: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `.gitignore`, Gradle Wrapper (`gradlew`, `gradlew.bat`, `gradle/wrapper/*`), `README.md`, `AGENTS.md`
- 로컬 환경: `local.properties` (버전 관리 제외)
- 앱 설정: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`
- 리소스: `res/values/styles.xml`, `res/drawable/ic_campus_route.xml`, `res/xml/data_extraction_rules.xml`
- 지도: `app/src/main/assets/sample_campus.json`
- 앱 진입: `MainActivity.kt`
- 모델/저장소: `domain/model/Campus.kt`, `data/repository/CampusRepository.kt`
- 알고리즘: `routing/AStar.kt`, `routing/RoutePlayback.kt`
- UI: `ui/CampusViewModel.kt`, `ui/map/HomeScreen.kt`, `ui/navigation/NavigationScreen.kt`
- 렌더러: `rendering/CampusRenderer.kt`
- 테스트: `app/src/test/java/kr/ac/campusroute/routing/AStarTest.kt`, `RoutePlaybackTest.kt`
- 검증 문서: `docs/VALIDATION.md`

Kotlin 파일의 기준 디렉터리는 `app/src/main/java/kr/ac/campusroute/`이며 리소스는 `app/src/main/` 아래에 있다.

## 2026-11-18 지도 정보 접기·펼치기
- 기본 펼침, 버튼으로 펼침/접힘, rememberSaveable로 화면 재생성 시 상태 보존.
- 출처 표시와 링크도 함께 접기·펼치기. 위치 상태·권한 버튼은 펼쳤을 때 표시.
- testDebugUnitTest: 72 tests, 0 failures, 0 errors. assembleDebug 및 lintDebug 성공.
- 실기기 터치·화면 회전·2D/3D 전환 시 표시 확인은 미수행.


## 2026-11-30 BLE 경로 패턴 확인

- 로컬 브랜치 feature/ble-route-pattern-check. 원본 ae-base a707789에서 SensorIdentity와 BLE 스캔 방식을 가져와 독립 어댑터로 연결했다.
- ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug --offline 성공. 단위 테스트 89개 실패/오류 0. BLE 신규 테스트 10개: 연속 확인, 단일 센서, 위치 없음, 구간 모호성, 다른 구간, 자료 없는 구간, 순서 역행/점프, 오래된/중복/지연 패킷, 별칭 식별, 거리 제한.
- 비중첩 창 경계 보완 중 테스트 입력이 이전 창 종료 시각과 같아 실패한 항목을 다음 창 시각으로 수정하고 전체 필수 검증 재통과했다.
- git diff --check 통과. 지도·경로 데이터와 A*는 변경하지 않았다. 추가된 데이터는 별도 BLE 비교 asset이며 지도 가져오기 스크립트는 실행하지 않았다.
- adb devices에 연결 기기가 없어 실제 BLE·권한 화면·보행·Galaxy S26+ 레이아웃 검증은 수행하지 못했다. 빌드 성공은 현장 수신 성공이나 경로 확인 정확도 검증이 아니다.
- APK: app/build/outputs/apk/debug/app-debug.apk. 구체적인 동작·출처·한계는 BLE_ROUTE_PATTERNS.md 참조.
- 사용자 지시에 따라 GitHub push는 수행하지 않는다.

## 2026-12-01 GPS 우선·네트워크 대체

- testDebugUnitTest / assembleDebug / lintDebug --offline 성공. 단위 테스트 99개 실패/오류 0.
- 제공자별 시각 분리, 최근 network보다 GPS 우선, 5초 경계, GPS 부정확·비활성 대체, GPS 복구, 대략적 권한·미측정 정확도·미래 시각·출처 전환 점프를 검증했다.
- GitHub 푸시는 하지 않음. work/c1-guidance 미병합. 이 수정의 현장 GPS/네트워크 전환과 실제 단말 화면 검증은 미수행.


## 2026-12-01 C-1 + BLE 안내 통합

- 브랜치 feature/c1-ble-guidance-integration. C-1 43a043f + BLE/GPS 우선 f1f49f7 통합.
- Gradle testDebugUnitTest / assembleDebug / lintDebug 성공. 단위 테스트 183개, 실패 0, 오류 0.
- Python unittest discover -s tools -p 'test_*.py' 8개 통과. OSM 가져오기를 임시 출력으로 실행해 캠퍼스 1,572개 지점/1,745개 간선/98개 목적지 확인. 기본 지도는 덮어쓰지 않음.
- 처음 오프라인 빌드에서는 신규 Gson 간접 의존성 캐시가 없어 실패. 필요한 라이브러리를 내려받은 뒤 전체 검증 통과.
- 네트워크 대체 위치의 진행·도착·기본 경로 재탐색·공유 경로 보존·오래된 위치 출발 거부 테스트 추가. BLE 10개와 위치 선택 회귀 테스트 유지.
- 실제 기기·실외 GPS/BLE·UI 조작 검증은 이번 통합에서 미수행. 지도 묶음 서버 발행/설치 연동도 수행하지 않음.
- 사용자 지시에 따라 GitHub push 없음.

## 2026-12-01 서버 공유 경로 기록·제출·재현

- 첨부 PDF 4개에서 기록·동의·서버 후보·관리자 공개·목록/상세·오프라인 재현 규칙을 확인. 실제 구현 범위와 미지원 항목은 SERVER_ROUTE_SHARING.md에 기록.
- testDebugUnitTest / assembleDebug / lintDebug --offline 성공. 단위 테스트 194개, 실패/오류 0. lint 오류 0, 경고 16개(권장 개선 포함).
- Python 지도/묶음 테스트 8개 통과. git diff --check 통과.
- 실제 team04 서버 연결 및 health 정상 확인. 배포된 서버 코드·지도와 임시 DB로 제출→동일 ID 중복 제출→검토/승인→공개→상세 수신→철회/404까지 통과. 서버에서 반환한 graph 상세를 앱의 내장 지도에 적용해 지점 순서 일치 검증.
- 운영 DB 경로 수는 0개로 유지. 운영 서버 코드·서비스·공개 데이터는 변경하지 않음. 시험 경로는 운영 서버에 공개하지 않음.
- 이전 C-1의 왕복선 동률 문제에 직전 진행거리 기준을 추가하고 왕복 도착 회귀 테스트 통과.
- APK 생성 완료. 실제 휴대폰의 포그라운드 서비스·권한·화면·전송 및 두 기기 사이 보행 재현은 미검증. 서버 계약 테스트는 기기 실측 검증이 아님.
- 브랜치 feature/c1-ble-guidance-integration. 사용자 지시에 따라 GitHub push 없음.

## 2026-12-01 건물 내부 공유 경로 시작·진행

- 건물 내부 판정에 의한 출발 거부와 안내 진행 중단 제거. 실내 출발은 인근 보행로부터 계산하며 가상의 실내 연결선을 추가하지 않음.
- 공유 경로 중간 시작·진행, 보행로에서 30m 넘게 떨어진 건물 내부의 접근 및 공유선 전환, 건물 선택 후 일반 출발 회귀 테스트 추가. 기존 실내 차단 테스트는 변경된 정책에 맞춰 갱신.
- testDebugUnitTest / assembleDebug / lintDebug --offline 성공. 단위 테스트 196개 통과. git diff --check 통과. 지도 데이터 변경 없음.
- 실제 보행 및 실내 GPS 수신 정확도는 미검증. GitHub push 없음.

## 2026-12-01 길찾기 미리보기 화면

- 출발/도착 헤더, 도보 예상 시간, 지도, 전체 경로 재정렬, 거리 카드, 공유 경로/안내 시작 버튼 구현. 미리보기 중 안내 미시작 및 확인 시 최신 위치 재계산, 닫기 시 계산 취소 테스트 추가.
- testDebugUnitTest / assembleDebug / lintDebug --offline 성공. 테스트 198개 통과. 실제 폰 화면 배치 및 보행 확인은 별도 필요. GitHub push 없음.

## 2026-12-01 2D/3D 공통 공유 경로 카드

- 하단 가로 카드에서 기본/받은 공유 경로 선택 및 서버 경로 추가. 선택 경로에 따라 지도와 목적지·시간·거리를 갱신하며 3D 상태를 유지. 철회 경로는 제외.
- testDebugUnitTest / assembleDebug / lintDebug --offline 및 git diff --check 통과. 테스트 198개. 실제 폰에서 카드 스크롤·3D 화면 시각 검증은 미수행. 푸시 없음.

## 2026-12-01 조감 카메라와 건물 가림

- 안내 카메라의 19m 근접 시점을 최소 95m/최고 지붕+45m 조감 시점으로 변경. 3D 개요 확대에도 같은 높이 하한 적용. 건물 렌더링 후 경로·위치 기호를 오버레이로 표시해 가림 방지.
- 기본 경로 카드명을 알고리즘 탐색 경로로 변경. A* 비용·탐색 로직·위치 좌표 변경 없음.
- testDebugUnitTest / assembleDebug / lintDebug --offline 및 git diff --check 통과. 테스트 198개. 실제 기기 시각 검증은 별도 필요. GitHub push 없음.

## 2026-12-01 사용자 중심 지도 확대

- 미리보기 기본 사용자 중심 확대, 핀치 확대 중심 유지, 내 위치 복귀 시 확대 복원, 3D 안내 주시점 사용자 중심 적용. 전체 경로 보기 유지.
- testDebugUnitTest / assembleDebug / lintDebug --offline 및 git diff --check 통과. 198개 테스트. 실제 폰의 핀치/드래그 시각 검증은 미수행. GitHub push 없음.

2026-12-01: 3D 전환 시 유효한 현재 위치를 중심으로 최대 확대(12배, 카메라 지붕 높이 하한 유지)한다. 3D 핀치 확대도 사용자 위치를 기준으로 하며, 드래그/전체 보기는 따라가기를 해제한다. 위치 없음·불확실 상태는 자동 중심 이동하지 않는다. 2D의 기존 조작 규칙은 유지한다.

3D 사용자 중심 변경: testDebugUnitTest/assembleDebug/lintDebug 통과. 2D 복귀 시 기존 중심·확대 상태 복원. 폰 연결이 해제되어 이번 APK 설치는 실패했으며 기기 시각 검증은 미수행. 푸시 없음.

## 2026-12-01 미리보기 정리 및 시작 복구

- 요청한 상단/하단 문구 제거, 동일 목적지 공유 카드 필터, 둥근 카드 적용. 출처 설정은 접힌 출처 버튼과 전체 라이선스 대화상자를 제공.
- 위치 재수신 시 미리보기 복구 및 시작 실패 시 화면 유지 테스트 추가. testDebugUnitTest/assembleDebug/lintDebug --offline 성공, 200개 테스트 통과, git diff --check 통과. 실제 폰 보행/시각 검증은 미수행. 푸시 없음.

## 2026-12-01 지도에서 공유 경로 생성

- 지도/길찾기 미리보기 공유 경로 만들기 버튼 및 기록 확인·제출 진입 추가. 목적지 선택 후 실제 안내 시작에 성공하면 기록 동의를 제시한다. 동의 전 기록 및 자동 전송 없음. 안내 화면 기록 버튼에도 생성 명칭 적용.
- testDebugUnitTest/assembleDebug/lintDebug --offline 및 git diff --check 통과. 기존 200개 테스트 유지. 실제 폰 GPS 기록→서버 제출 전 과정은 미검증. 푸시 없음.

2026-12-01 제출 완료 화면 닫기: RecordingStore.send의 서버 ACK 검증·저장 성공 반환 후 완료 알림과 onBack을 실행한다. 실패 시 창과 오류 유지. testDebugUnitTest/assembleDebug/lintDebug 및 git diff --check 통과. 실서버 신규 제출은 수행하지 않음. 푸시 없음.

2026-12-01 공유 경로 내 기록 분리: 받은 경로/내가 기록한 경로 탭과 로컬 목록·검토·제출 연결. 서버 연결 설정 접기, 빈 기록 안내 추가. testDebugUnitTest/assembleDebug/lintDebug 및 git diff --check 통과. 실제 서버 추가 제출은 하지 않음. 푸시 없음.

2026-12-01 서버 GPS 승인 자동 공개: 운영 api.py를 기준으로 승인과 polyline 등록을 단일 트랜잭션으로 처리. GPS 원본 순서 보존, 여러 segment 연결 금지, 경계/도착 30m 검증 실패 시 승인 롤백. 임시 DB에서 자동 공개·중복 방지·분할/경계 오류 롤백·철회 통과. 기존 S1-3 승인 기록은 도착지와 77.17m 차이로 공개 검사 실패하여 원본과 상태 유지. 운영 패치는 server/deployments에 보관.

## 2026-12-02 C2 통합·카테고리·토큰 저장

- C2 be181b2 변경을 현 작업 트리에 적용했다. 기존 미커밋 서버 패치와 검증 기록은 유지했다. GitHub push와 PR/병합 커밋 없음.
- 하단 카드 156→104dp, 사용자 카테고리 생성/이름 변경/이동/삭제/필터, 서버별 암호화 토큰 저장/불러오기/삭제, 3D 시작·끝 기호, 임시 접근 점선과 직선 방향 UI 추가.
- testDebugUnitTest/assembleDebug/lintDebug --offline 성공. JVM 287개, 실패/오류 0. lint 오류 0, 경고 17. Python 도구 테스트 8개 통과. git diff --check 통과.
- 카테고리 삭제 시 다른 분류 유지/해당 경로 미분류 전환, 이름 변경 및 이동, 중복/빈 이름 거부 회귀 테스트 추가. AES-GCM 암호문 반복 생성의 IV 차이, 왕복 복호화, 다른 서버/키 및 변조 거부 테스트 추가. 테스트 토큰은 더미 문자열만 사용.
- adb 연결 기기 없음. APK 생성 완료, 실기기 UI·Android Keystore 저장 후 앱 재실행·실외 보행·실제 서버 왕복은 미검증. 서버 운영 데이터는 이 작업에서 변경하지 않음.

2026-12-02 위치 혼용·문구 정리: GPS/네트워크 유효 후보의 정확도+나이 점수 선택과 동률 GPS 규칙 적용. 혼용 선택·복귀·정확도·동률 테스트 추가/갱신. testDebugUnitTest/assembleDebug/lintDebug --offline 및 diff 검사 통과. 실제 실내외 위치 전환/보행 정확도는 미검증. 오래된 위치는 문구만 숨기고 회색·진행 중지는 유지. 푸시 없음.

2026-12-02 토큰 팝업: 인라인 입력을 토큰 설정 버튼/대화상자로 변경. 초안 취소 시 미적용, 저장 선택/실행 중만 사용/삭제 지원, 토큰 없음 시 서버 작업 대신 팝업 표시. testDebugUnitTest/assembleDebug/lintDebug --offline 및 diff 검사 통과. 기기 연결 없음으로 설치·실기기 팝업 확인 미수행. 푸시 없음.

2026-12-03 공유 경로 디자인 변경: testDebugUnitTest/assembleDebug/lintDebug --offline 통과, diff 검사 통과. Pixel 10 emulator-5554에 데이터 보존 설치 성공, MainActivity 실행 Status ok 확인. 화면 조작 도구가 시간 초과되어 실제 공유 탭 배치·폰트 확대·테마 전환의 육안 검증은 미완료. 피그마 링크 로그인 화면 확인 후 제공 이미지로 구현. 네트워크 전송·권한·기록·안내 로직 변경 없음. Git 푸시하지 않음.

2026-12-03 서버 화면 보완: 새 피그마 링크는 접근 가능했고 Dev Mode 업그레이드 안내를 닫아 일반 디자인 보기에서 두 프레임 확인. testDebugUnitTest/assembleDebug/lintDebug --offline 및 diff 검사 통과. 서버 통신 동작 변경 없음. 수정 화면의 실제 터치·배치 검증은 미완료. 푸시 없음.

2026-12-03 목록 공간 개선: 단일 LazyColumn과 기본 접힌 연결 설정 적용. testDebugUnitTest/assembleDebug/lintDebug --offline 통과, diff 검사 통과. 실기기 스크롤·큰 글꼴 육안 검증은 미수행. 서버 API/저장 계약 변경 없음. 푸시 없음.

2026-12-03 목적지 패널 드래그: 손잡이 전용 터치를 패널의 방향·스크롤 위치 기반 가로채기로 확장하고 높이 정착 애니메이션 추가. testDebugUnitTest/assembleDebug/lintDebug --offline 통과 및 diff 검사 통과. 실제 손가락 드래그·목록 맨 위 접힘·접근성 클릭 동작의 기기 확인은 미완료. 푸시 없음.

2026-12-03 미리보기 카드 겹침 배치: testDebugUnitTest/assembleDebug/lintDebug --offline 및 diff 검사 통과. 피그마 경로 미리보기·도보 안내 중 프레임을 읽고 요청 범위인 미리보기 카드 배치에 반영. 2D/3D 공통 하단 배치, 지도 출처 하단 여백 적용. 실기기 시각·터치 검증은 미수행. 점선 경로 자체와 경로 계산 로직은 변경 없음. 푸시 없음.

2026-12-03 추가 안내 디자인 교체: 피그마 6:2(3D 안내), 6:336(2D·BLE·기록 중), 6:4(기록 동의), 6:5(BLE 상세) 프레임 확인. 2D/3D 공통 안내 카드·하단 조작 카드, 기록/BLE 상태 표시·팝업 스타일 반영. 최종 testDebugUnitTest/assembleDebug/lintDebug --offline 통과, diff 검사 통과. Pixel 10 데이터 유지 설치 성공. 실기기 화면·2D/3D 전환 중 기록/BLE 유지의 동작 검증은 미완료. 피그마 모의 상태 문구는 실제 기능에 복사하지 않음. 푸시 없음.

## 2026-12-05 A·E 통합 APK

- `:app:testDebugUnitTest` 단위 테스트 325개 통과. A·E 설치 파일명으로 지도 묶음을 읽고 잘못된 목적지 참조를 거부하는 사례를 포함한다.
- `:app:assembleDebug` 및 APK 서명 검증 통과. 패키지는 `kr.ac.campusroute`이며 홈 액티비티, A·E 실험실, BLE 수집 서비스, GPS 경로 기록 서비스를 APK 매니페스트에서 확인했다.
- `:app:lintDebug` 오류 0개, 경고 29개. 실제 휴대폰에서 권한 승인·거부, 화면을 끈 상태의 BLE 기록, 라즈베리파이 업로드 및 지도 업데이트는 별도 검증 대상이다.

## 2026-12-05 RF-29 / RF-65 통합 검증

Android 단위 테스트 327개, 서버 단위 테스트 35개 통과. 일반 안내와 미리보기의 잠금 차이, 잠금 소유자가 겹칠 때 설치·복구 거부와 해제를 검사했다. 서버는 잘못된 참조·버전·RSSI 길이로 발행을 시도한 뒤 기존 배포와 후보 승인 상태가 유지되는지, 같은 버전 이름으로 수정본을 다시 발행할 수 있는지 검사했다. APK 빌드·서명 검증 통과, lint 오류 0개·경고 21개. 실기기와 운영 Pi 검증은 별도다.

## 2026-12-07 — feature-app_main과 feature/ae-base 병합 검증

로컬 work/merge-ae-base에서 두 브랜치를 병합했다. 아래는 각 버전의 통과 건수다.

| 시험 | feature-app_main (0c12606) | feature/ae-base (095745d) | 병합 후 |
| --- | ---: | ---: | ---: |
| 통합 앱 JVM | 288 | 327 | 327 |
| 수집 앱 JVM | 36 | 49 | 49 |
| 지도 도구 | 8 | 8 | 8 |
| 서버 | 17 | 35 | 35 |
| 이력 도구 | 5 | 5 | 5 |

- 병합 과정에서 시험을 삭제하거나 기대값을 변경하지 않았다. 통합 앱은 수집 앱 시험도 가져오므로 행별 건수에 중복이 있다.
- 병합 소스를 별도 작업 폴더에 복사해 두 앱의 assembleDebug와 testDebugUnitTest를 실행했다. 모두 성공했다. 통합 앱 lintDebug는 오류 0건, 경고 21건이었다. Windows에서 지도 도구 시험은 Python UTF-8 모드로 실행했다.
- 코드로 설치 지도 우선 로딩과 내장 지도 대체, 지도 버전별 화면 상태, 안내 중 업데이트·복구 잠금, 수집 서비스와 권한, 소스·시험 연결 및 화면 호출부를 확인했다.
- 홈 수집 버튼은 지도·목적지 패널 영역과 하단 탭 사이에 별도 행으로 배치된다. 실제 기기에서 화면 겹침, 동의·권한 거부 흐름, 지도 교체와 복구 동작은 이번에 검증하지 않았다.

## 2026-12-08 D 화면 보완 (`work/d-screens`)

- 기준 `d8b55be`에서 지도/팔레트/하단 탭/경로 카드 구조를 유지하고 출발지 변경, 위치 표시 상태, 안내 상태 줄, 내 제출 조회·철회를 추가했다. 상세 인계는 `D_HANDOFF.md`.
- 통합 앱 `testDebugUnitTest`: 333개, 실패/오류 0. 새 시험 6개: 수동 출발 미리보기와 실제 위치 재계산, 위치 만료 경계 및 실제 fix 시각, HTTP 상태 조회 50개 분할/서버 분리/unknown, 404 대체, 철회 실패 상태 보존 및 성공 처리.
- 통합 앱 `assembleDebug`, `lintDebug`: 성공. 첫 임시 검증의 SDK 경로 이스케이프 오류는 검증 환경에서 수정한 후 다시 통과했다.
- A/E 앱 `testDebugUnitTest`, `assembleDebug`: 성공. A/E 소스 변경 없음.
- 지도 Python 도구: `python -X utf8 -m unittest discover -s tools -p 'test_*.py' -v`, 8개 통과. Windows 기본 cp949 실행은 인코딩 오류가 있어 UTF-8 모드로 검증했다.
- 위치 추정/경로 정책, `server/`, `android/`는 변경하지 않았다.
- 서버에 새 조회·철회 API가 없으므로 가짜 HTTP 서버로 앱 계약을 검사했다. 라즈베리파이 실서버와 폰 UI/권한 동작은 미검증이다.
- GitHub push, USB 설치는 하지 않았다. 로그/시험 보고서와 APK는 저장소 밖 `outputs/D_screens_verification_20261208/`에 둔다.
- 최종 표시 문구 수정 이후 `assembleDebug`, `lintDebug --offline` 재검증 성공. Lint 오류 0건, 경고 29건(의존성 업데이트 권고, 기존 Java View 접근성·문자열·KTX 등의 항목 포함).

### 지도 오버레이 접기·펼치기
- 공유 경로 만들기와 지도 출처에 독립적인 접기·펼치기 조작 및 상태 저장 추가. 지도/경로 계산 변경 없음.
- testDebugUnitTest 333 개, 실패 0 개. assembleDebug 및 lintDebug 성공. 기기 터치·레이아웃은 미검증.
- 결과: outputs/Map_fold_20261208/CampusRoute_MapFold.apk (저장소 밖).

### feature-app_main 업로드 준비
- 원격의 팀원 서버 변경 3522174 위에 D UI 변경을 충돌 없이 재배치했다. 서버 상태 조회·철회 API 요청/응답을 대조했다.
- 서버 전체 unittest 48개 통과. Android 소스는 기존 333개 시험/빌드/lint 검증 이후 변경 없음. 라즈베리파이 실배포는 미확인.

2026-12-09 A 수집 연동: 통합 앱 testDebugUnitTest, assembleDebug, lintDebug 통과. 수집 앱 단독 testDebugUnitTest, assembleDebug도 통합 앱 Gradle 래퍼로 통과했다. RSSI 중앙값·유효 시간 및 지도 좌표 투영·경계 제외를 시험했다. 연결된 기기가 없어 교내 온라인 조회와 오프라인 재표시는 미검증이다.

2026-12-09 지도 우상단 작업 메뉴 및 선택 취소·출처 배경 변경 후 통합 앱 단위 테스트, APK 빌드, lint 통과. 실기기 터치와 화면 배치는 미확인.

## 2026-12-10 B 위치추정 (`work/b-positioning`)

BLE KNN 추정기(폰), 평가 모드 비교 표시, 수신 구역 표시, PC 학습·평가 도구와 수신 구역 도구를 더했다. 상세는 [B 인계 문서](../../docs/B_HANDOFF.md).

| 검증 | 결과 |
| --- | --- |
| 통합 앱 `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` | 성공. 44개 묶음, 385개 시험, 실패·오류·건너뜀 0. lint 오류 0, 경고 31(B가 고친 파일에서 새로 생긴 경고 없음) |
| 수집 앱 단독 `:app:testDebugUnitTest :app:assembleDebug` | 성공. 10개 묶음, 50개 시험, 실패 0. `android/` 변경 없음 |
| `python -m unittest discover -s tools -v` (저장소 최상위) | 98개 OK(`fetch` 리다이렉트 차단, `server/knn/train.py` 대조, `evaluate-server-model` 시험 포함) |
| `python3 -m unittest discover -s server -v` | 48개 OK. `server/` 변경 없음 |
| `python -X utf8 -m unittest discover -s tools -p "test_*.py"` (campus-route) | 8개 OK |
| `git diff --check` | 통과 |

- 단위 시험이 확인하는 것: 지시서의 KNN 시험 입력 세 줄(폰·PC가 같은 시험 파일 `tools/fixtures/knn_cases.synthetic.json`을 읽음), 거리 동률이면 앞선 지문, 모델 없으면 추정 안 함, 세션이 학습·시험 양쪽에 들어가지 않음, 조건 밖 정답(출처·20m·3초) 제외, 네 수신 구역, 멈춘 스캔 창 제외, 도구가 낸 `model.json`·`map.json`이 서버 `validate_release_assets`와 앱 `checkBundle`/`loadBundle`을 통과, 폰은 A의 `RssiPattern.from`으로 패턴을 만들고 공용 시험 파일의 패턴 기대값을 A의 Java와 Python이 함께 맞춤, 안내 코드가 BLE 추정을 참조하지 않음, RSSI -104~0 거르기(폰·PC가 공용 시험 파일의 같은 경우로 확인, 범위가 `server/knn/train.py`와 같음), `train.py`의 `model.json`이 KNN 파서와 발행 검사를 통과함, `evaluate-server-model`의 같은 자료 확인(`input_sha256`)과 세션 검사.
- 시험 자료는 모두 꾸민 것이다. 단계마다 규칙을 일부러 깨 시험이 실패하는지 확인했다.
- 인계 문서의 묶음 폴더 명령(학습 → 수신 구역 → 네 파일 모으기 → 발행 전 검사)을 꾸민 자료로 그대로 돌려 통과를 확인했다.
- **미검증**: 실제 서버 자료로 한 학습·평가·수신 구역(관리자 토큰은 사용자가 직접 다룸, `fetch`는 실제 서버에 붙여 보지 않음), 실기기에서 BLE 추정·비교 표시·수신 구역 그림·버튼 배치·15초 만료·묶음 설치 후 모델 다시 읽기. 빌드 성공은 기기 동작 확인이 아니다.
- BLE 추정 오차는 검증되지 않았다. 길 안내는 GPS만 쓴다.

## 2026-12-13 최종 점검 (`work/final-check`)

`feature/app-main`에서 갈라 `work/b-positioning`을 합친 뒤, 세 요구사항의 빈 곳을 채우고 문서를 정리했다. 요구사항별 판정은 [현황표](../../docs/FINAL_STATUS.md), 사람이 기기에서 볼 것은 [기기 확인 목록](../../docs/DEVICE_CHECKLIST.md)에 있다.

| 단계 | 커밋 | 내용 |
| --- | --- | --- |
| 1 | `e8e3a07` | `work/b-positioning` 합치기. 충돌 없음 |
| 2 | `6784052` | RF-26: 앱을 켤 때 새 지도 묶음을 한 번 확인해 받는다 |
| 3 | `6d31599` | RF-11: 위치를 확인할 수 없을 때 마지막 위치와 그 시각을 구분해 보여 준다. 표시만 바꿨다 |
| 4 | `91eb6b3` | RF-34: 대기 중인 제출을 "내가 기록한 경로"를 열 때 다시 보낸다 |
| 5 | `c545487` | NRF-09: 내장 지도에서 고정한 10쌍의 경로 계산 시간을 재는 시험 |
| 5~7 | 문서 커밋 | 현황표, 최상위 README, 문서의 어긋난 문장, 주기 학습 설치 절차, 기기 확인 목록 |

마지막 상태에서 돌린 것(Windows, 한글 경로 문제로 영문 경로에 복사해 빌드):

| 검증 | 결과 |
| --- | --- |
| 통합 앱 `:app:cleanTestDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` | 성공. 50개 묶음, 420개 시험, 실패·오류·건너뜀 0. lint 오류 0, 경고 31(합치기 직후와 같은 수) |
| 수집 앱 단독 `:app:cleanTestDebugUnitTest :app:testDebugUnitTest :app:assembleDebug` | 성공. 10개 묶음, 53개 시험, 실패 0 |
| `python -X utf8 -m unittest discover -s server -v` (저장소 최상위) | 48개 OK. `server/` 코드 변경 없음 |
| `python -X utf8 -m unittest discover -s tools -v` (저장소 최상위) | 98개 OK. `tools/` 코드 변경 없음 |
| `python -X utf8 -m unittest discover -s tools -p 'test_*.py'` (campus-route) | 8개 OK |
| `git diff --check` | 통과 |

시험 수의 변화(통합 앱): 합치기 직후 385 → RF-26 뒤 402 → RF-11 뒤 411 → RF-34 뒤 419 → NRF-09 뒤 420. 수집 앱: 50 → 53(RF-26의 `ReleaseInstallerTest` 3개). 기존 시험은 지우거나 고치지 않았다.

- 새 시험: `StartupMapUpdateTest`(11), `StartupMapCheckServerTest`(3), `ReleaseInstallerTest`에 3개, `LastKnownLocationTest`(7), `LastKnownNotGuidanceTest`(2), `PendingResendTest`(8), `RoutePlanningTimeTest`(1).
- `RoutePlanningTimeTest`가 이 PC에서 잰 10쌍의 계산 시간은 2.1~8.6ms였다. 폰에서 잰 값이 아니고, 화면에 경로가 그려질 때까지의 시간도 아니다. NRF-09의 기기 측정은 하지 않았다.
- 기기 확인 목록의 NRF-12 측정 스크립트는 PC에 임시로 띄운 서버(시험용 토큰, 임시 폴더)에서 끝까지 도는 것만 확인했다. 그때의 시간은 PC 값이라 결과로 적지 않았다.
- 자동 공개 패치(`server/deployments/20261201-gps-auto-publish.patch`)는 적용하지도 지우지도 않았다. 지금의 `server/api.py`에 맞는지만 복사본에 `patch --dry-run`으로 보았고, 세 군데 중 두 군데가 맞지 않았다.
- **하지 않은 것**: 실제 폰이나 에뮬레이터에서의 실행, 팀 서버·VPN·관리자 토큰을 쓰는 확인, 라즈베리파이 접속과 배포, 실제 수집 자료를 쓰는 학습·평가, NRF-08·09·10·11·12·13·18·22의 측정. 이번에 고친 세 기능(RF-26, RF-11, RF-34)도 단위 시험으로만 확인했고 기기에서는 보지 않았다. 배포 문서에 더한 주기 학습용 systemd 유닛은 장비에 설치해 돌려 보지 않았다.
- 원격에 올리지 않았다. `main`과 다른 브랜치는 건드리지 않았다.

## 2026-12-13 필수 요구사항 보완 4건 (`work/final-check`)

최종 점검에서 "일부"로 남은 필수 요구사항 가운데 작은 것 네 개를 고쳤다. 위치 정책, 전송 규칙, 서버, 화면 구성은 바꾸지 않았다.

| 요구사항 | 커밋 | 바꾼 것 |
| --- | --- | --- |
| RF-49 | `6ecced6` | 수집 쪽 위치 요청 간격 2초 → 1초. `CollectionEngine.LOCATION_INTERVAL_MS` |
| RF-51 | `67b2102` | 이번 실행에서 받아들인 위치가 없는 동안 오래된 캐시 위치나 부정확한 위치만 들어와도 "위치 확인 중"으로 보이고 점과 마지막 위치 표식을 그리지 않는다(`displayLocation`). 대기 문구가 "위치 확인 중"으로 시작한다(`locationMessage`, 홈 화면 초기 문구). 경로 미리보기에도 대기 중 같은 문구가 나온다(`previewLocationLine`) |
| RF-20, RF-24 | `11abc92` | 안내 화면 상태 줄의 "전송 대기"에 수신 창 표본을 더하고, 서버가 거부한 관측·수신 창 표본은 "전송 실패 M건"으로 따로 보여 준다(0건이면 숨김). 문구를 만드는 부분을 `serverReach`, `transferCounts`, `navigationStatusText`로 빼냈다 |

지시서와 실제 코드가 달랐던 점:

- 지시서는 오래된 캐시 위치가 먼저 들어오면 "위치 확인 불가 · 마지막 위치 …"와 흐린 표식이 나온다고 했다. 실제로는 위치 게이트(`LiveLocationGate`)가 유효한 위치만 받아들이므로 표식은 그려지지 않았고, 문구만 "위치 확인 불가 · 현재 위치 없음"으로 나왔다. 그래서 표식이 아니라 표시 상태와 문구를 고쳤다.
- "이번 실행에서 새 위치를 받았는지"는 게이트가 이미 갖고 있다(받아들인 위치가 있는지). 기준은 지시서의 "측정 10초 이내"가 아니라 게이트의 기준(측정 5초 이내, 정확도 30m 이내)이다. 처음부터 30m보다 부정확한 위치만 들어오는 동안에도 "위치 확인 중"이다.
- 수집 화면은 관측과 수신 창의 대기·실패를 따로 보여 주고 있어 같은 문제가 없었다(`CollectionEngine.sync`). 고치지 않았다.

RF-49로 달라지는 것: 관측에 붙는 위치와 수신 창 표본의 위치가 더 최근 것이 된다. 통합 앱의 이동 기록(`RouteRecordingService`)은 원래 1초라 달라지지 않는다. 수집 앱 자체의 "안내 + 기록 동의" 기록(`GuidanceRecording`)은 최소 간격으로 거르지 않으므로 기록점이 두 배로 쌓여, 제출 한도 5,000점에 닿는 시간이 약 167분에서 약 83분으로 줄어든다.

문구가 바뀌어 고친 기존 시험: `LastKnownLocationTest.itRemainsWhenLocationIsSwitchedOffPausedOrWaitingAgain`, `LastKnownLocationTest.withoutAnyFixThereIsNoLastPositionAndTheTextSaysSo`의 대기 문구 기대 문자열 두 개("현재 위치 수신 대기 …" → "위치 확인 중 …"). 그 밖의 기존 시험은 고치지 않았다.

| 검증 | 결과 |
| --- | --- |
| 통합 앱 `:app:cleanTestDebugUnitTest :app:testDebugUnitTest :app:assembleDebug :app:lintDebug` | 성공. 54개 묶음, 436개 시험, 실패·오류·건너뜀 0. lint 오류 0, 경고 31(직전과 같은 수) |
| 수집 앱 단독 `:app:cleanTestDebugUnitTest :app:testDebugUnitTest :app:assembleDebug` | 성공. 11개 묶음, 55개 시험, 실패 0 |
| `python -X utf8 -m unittest discover -s server -v` (저장소 최상위) | 48개 OK |
| `python -X utf8 -m unittest discover -s tools -v` (저장소 최상위) | 98개 OK |
| `python -X utf8 -m unittest discover -s tools -p 'test_*.py'` (campus-route) | 8개 OK |
| `git diff --check` | 통과 |

시험 수의 변화: 통합 앱 420 → 436, 수집 앱 53 → 55.

- 새 시험: `LocationIntervalTest`(2, 두 앱 모두에서 돈다), `FirstFixDisplayTest`(6), `FirstFixNotGuidanceTest`(2), `NavigationStatusTextTest`(6).
- 빌드용 복사본에서만 세 규칙을 일부러 되돌려(대기 대신 확인 불가, 실패를 대기에 더하고 수신 창을 뺌, 위치 요청에 숫자 2000) 시험을 돌렸더니 새 시험 9개가 실패했다. 저장소 파일은 건드리지 않았다.
- **하지 않은 것**: 실제 폰이나 에뮬레이터에서의 실행. 네 요구사항 모두 단위 시험으로만 확인했다. RF-49는 상수와 소스만 대조했고 실제 갱신 간격은 재지 않았다. 안내 화면이 저장소에서 건수를 읽어 오는 부분은 단위 시험이 없다. 기기에서 볼 것은 [기기 확인 목록](../../docs/DEVICE_CHECKLIST.md) 3절(3-14~3-22)과 5절(5-13)에 더했다.
- 원격에 올리지 않았다.
