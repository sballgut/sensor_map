# CAMPUS ROUTE

충북대학교 개신캠퍼스 안에서 건물까지 걸어가는 길을 안내하는 Android 앱과 그 팀 서버다. 폰에 들어 있는 지도와 보행로로 경로를 계산하고 폰의 위치 기능(GPS·네트워크)으로 안내하므로 인터넷이 없어도 길 안내가 된다. 걸은 길을 동의를 받아 기록해 팀 서버에 제출하면 관리자가 검토해 공유 경로로 공개하고, 다른 사람이 그 경로를 받아 따라갈 수 있다. 캠퍼스에 설치된 BLE 센서의 광고를 모아 위치 추정 모델과 수신 구역 지도를 만드는 수집·평가 기능이 함께 들어 있다. BLE 추정 위치는 비교와 평가에만 쓰고 길 안내에는 쓰지 않는다.

오픈소스개발프로젝트 4팀의 결과물이다.

## 폴더 구조

| 폴더 | 내용 |
|---|---|
| `campus-route/` | 통합 Android 앱(Kotlin, Compose). 지도, 검색, 경로 계산, 길 안내, 이동 기록과 공유 경로, BLE 위치 추정과 비교 표시. `android/`의 수집 코드를 빌드할 때 함께 가져온다 |
| `android/` | BLE 수집 앱(Java). 센서 광고 수신과 저장, 서버 전송, 지도 묶음 받기. 이 폴더만으로도 빌드된다 |
| `server/` | 팀 서버(Python 표준 라이브러리, SQLite)와 관리자 웹 화면. `server/knn/`은 서버에서 도는 KNN 학습 |
| `tools/` | PC에서 쓰는 도구. 공용 센서 기록 받기, BLE 모델 학습·평가, 수신 구역 계산, 시험용 자료 |
| `deploy/` | 라즈베리파이 설치 스크립트와 systemd 유닛, 운영 절차 |
| `docs/` | 역할별 인계 문서, 현황표, 기기 확인 목록 |

`campus-route/`의 빌드와 시험은 `android/`와 `tools/fixtures/`를 읽는다. 저장소 전체를 받아야 한다.

## 빌드, 실행, 시험

필요한 것: Android Studio(내장 JDK), Android SDK 37, Python 3.10 이상. Python 쪽은 설치할 외부 패키지가 없다.

### 통합 앱 (`campus-route/`)

Android Studio에서 `campus-route` 폴더를 열고 `app`을 실행한다. 명령줄에서는 다음과 같다.

```sh
cd campus-route
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
python -m unittest discover -s tools -p 'test_*.py'
```

APK는 `campus-route/app/build/outputs/apk/debug/`에 생긴다. Windows 명령 프롬프트에서는 `./gradlew` 대신 `gradlew.bat`을 쓴다.

### 수집 앱 단독 (`android/`)

```sh
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

### 서버와 도구

저장소 최상위에서 시험한다.

```sh
python -m unittest discover -s server -v
python -m unittest discover -s tools -v
```

Windows에서 인코딩 오류가 나면 `python -X utf8 -m unittest ...`로 돌린다.

서버를 PC에서 띄우려면 `server/`에서 다음과 같이 한다. 두 토큰은 서로 다른 긴 임의 값으로 정한다.

```powershell
$env:APP_TOKEN = '앱 전용 토큰'
$env:ADMIN_TOKEN = '관리자 전용 토큰'
python api.py --host 127.0.0.1 --port 8080 --data data
```

관리자 화면은 `http://127.0.0.1:8080/admin`이다. API와 관리자 화면 설명은 [server/README.md](server/README.md), 라즈베리파이 설치와 운영은 [deploy/raspberry-pi/README.md](deploy/raspberry-pi/README.md)에 있다.

### 폰에서 서버 연결

앱의 공유 경로 화면에서 서버 주소와 앱 토큰을 넣는다. 관리자 토큰은 앱에 넣지 않는다. 서버 주소와 앱 토큰이 저장돼 있으면 앱을 켤 때 새 지도 묶음이 있는지 확인해 받는다.

## 문서

| 문서 | 내용 |
|---|---|
| [docs/FINAL_STATUS.md](docs/FINAL_STATUS.md) | 요구사항별 현황표 |
| [docs/DEVICE_CHECKLIST.md](docs/DEVICE_CHECKLIST.md) | 기기, 현장, 서버에서 사람이 확인할 목록과 팀이 정할 것 |
| [campus-route/docs/VALIDATION.md](campus-route/docs/VALIDATION.md) | 날짜별 검증 기록 |
| [docs/A_HANDOFF.md](docs/A_HANDOFF.md) | 수집 인계 |
| [docs/B_HANDOFF.md](docs/B_HANDOFF.md) | BLE 위치 추정 인계. 실제 자료로 모델을 만들어 발행하는 순서 |
| [campus-route/docs/C1_HANDOFF.md](campus-route/docs/C1_HANDOFF.md), [C2_HANDOFF.md](campus-route/docs/C2_HANDOFF.md) | 지도·경로와 공유 경로 인계 |
| [campus-route/docs/D_HANDOFF.md](campus-route/docs/D_HANDOFF.md) | 화면 인계 |
| [docs/E_HANDOFF.md](docs/E_HANDOFF.md) | 서버 인계 |
| [campus-route/README.md](campus-route/README.md) | 통합 앱 사용법과 화면 설명 |
| [campus-route/docs/SHARED_ROUTES.md](campus-route/docs/SHARED_ROUTES.md), [SERVER_ROUTE_SHARING.md](campus-route/docs/SERVER_ROUTE_SHARING.md) | 공유 경로의 저장·검색·안내 규칙과 서버 연동 |
| [docs/INTEGRATION.md](docs/INTEGRATION.md), [docs/updates.md](docs/updates.md), [docs/BACKGROUND_COLLECTION.md](docs/BACKGROUND_COLLECTION.md) | 수집 데이터 계약, 지도 묶음 업데이트, 백그라운드 수집 |
| [tools/README.md](tools/README.md) | PC 도구 |
| [README-AE.md](README-AE.md), [README-D1.md](README-D1.md) | 초기 단계의 수집 앱·서버 설명과 목적지 검색 화면 메모. 당시 기록으로 남겨 둔다 |

## 지도 자료 출처

지도, 보행로, 건물, 목적지는 OpenStreetMap 자료에서 만들었다. © OpenStreetMap contributors, Open Database License(ODbL) 1.0. 가져온 시점과 가공 방법은 [campus-route/data/osm/README.md](campus-route/data/osm/README.md)에 있다. 이 자료에서 만든 `gaesin_campus.json`과 지도 묶음도 ODbL을 따른다.

## 알려진 한계

- **기기 확인이 거의 없다.** 단위 시험과 빌드는 통과하지만 실제 폰에서 걸으며 확인한 기록은 지도 표시 하나뿐이다. 볼 것은 [기기 확인 목록](docs/DEVICE_CHECKLIST.md)에 있다.
- **BLE 위치 추정은 실제 자료로 평가하지 않았다.** 앱의 기본 지도에는 모델과 수신 구역 자료가 없다. 모델을 넣은 지도 묶음을 발행해 받아야 추정과 수신 구역이 나온다.
- **길 안내는 폰의 위치 기능에 달려 있다.** 실내나 건물 사이에서는 위치가 불확실해져 진행 표시가 멈출 수 있다. BLE 추정 위치로 보완하지 않는다.
- **자동으로 보내는 것은 화면을 열 때뿐이다.** 대기 중인 이동 기록 제출은 공유 경로 탭의 "내가 기록한 경로"를 열거나 "내 제출 새로고침"을 누를 때 다시 보낸다. 백그라운드에서 보내지 않는다.
- **팀 서버는 VPN 안에서 쓰는 것을 전제로 한다.** 서버 프로그램이 접속 범위를 스스로 제한하지 않는다. HTTP이고 토큰 두 개로만 인증한다.
- **운영 장비와 저장소 코드가 다를 수 있다.** 서버 인계 문서에 따르면 운영 장비에는 승인한 GPS 기록을 그대로 공개하는 패치가 걸려 있다. 저장소 코드에는 없다.
- **요구사항 중 일부만 된 것이 있다.** 기록에 동의한 안내에서 모은 BLE 관측에 위치가 붙지 않는 것, 관리자 화면에 구간별 보기가 없는 것 등이다. 전체 목록은 [현황표](docs/FINAL_STATUS.md)에 있다.
- **라이선스가 정해지지 않았다.** `LICENSE` 파일이 없다.
- Windows에서 저장소 경로에 한글이 들어 있으면 Gradle 빌드가 실패한 적이 있다. 그럴 때는 영문 경로에 두고 빌드한다.
