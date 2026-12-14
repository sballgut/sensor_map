# sensor_map

## D-1 / D-2 GPS 길찾기 통합 앱

`campus-route/`를 Android Studio에서 열어 실행합니다. d1-ui 검색·상세창과 무채색 2D/3D 지도, 실제 위치 출발·진행·도착 안내를 연결했습니다. 원본 A/E 앱은 `android/`에 보존됩니다.

- [통합 앱 실행 방법](campus-route/README.md)
- [가져온 코드와 연동 범위](campus-route/docs/D1_D2_INTEGRATION.md)
- [검증 기록](campus-route/docs/VALIDATION.md)

BLE 경로 패턴 보조 확인을 standalone 안내에 추가했습니다. [설계와 제한](campus-route/docs/BLE_ROUTE_PATTERNS.md)을 참고하세요. BLE 위치 융합·기록/서버 연동과 실외 보행 현장 검증은 별도입니다.

## 서버 경로 공유 연동

campus-route 앱에서 GPS 이동 기록에 동의한 뒤 기록을 검토·제출할 수 있습니다. 관리자 공개 후 다른 기기에서 경로를 받아 오프라인 재현합니다. [사용법과 실제 지원 범위](campus-route/docs/SERVER_ROUTE_SHARING.md)를 참고하세요. 휴대폰 Tailscale과 APP_TOKEN이 필요하며 관리자 토큰은 앱에 넣지 않습니다.
