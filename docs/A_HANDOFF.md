# A 수집 연동

TeamBridge.patternAt(android.os.SystemClock.elapsedRealtime())은 최근 10초의 센서별 RSSI 중앙값, 횟수, 마지막 수신 후 경과 시간(ms)을 준다. B는 이것 대신 받은 관측 목록과 가장 최근 관측 시각으로 RssiPattern.from을 부른다. window_end_ms는 부팅 후 경과 시간이다. 양 끝 시각을 포함하며 수신하지 않은 센서는 생략한다. 짝수 중앙값은 기존 RoutePattern과 같은 산술평균이다. PC에서도 -65.5 같은 값을 유지하도록 rssi_median은 실수로 전달한다.

2D 지도 오른쪽에서 ‘센서 표시’를 누르면 캐시된 설치 위치를 먼저 표시하고 공용 지도 API를 조회한다. 설치 좌표는 PublicApi.SensorSnapshot의 대표 위경도를 사용하고 개신캠퍼스 경계 안의 위치만 그린다. 수신 신호 세기나 사용자 위치와 별개다. 기기에서 서버 연결 및 연결 해제 후 표시 확인은 미검증이다.
