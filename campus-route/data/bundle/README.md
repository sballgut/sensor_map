# 기본 지도와 같은 내용의 묶음

`tools/export_bundle.py`가 `app/src/main/assets/gaesin_campus.json`에서 만든 파일이다. 직접 고치지 않는다.

- 만들기: `python tools/export_bundle.py` (다른 폴더로 내보내려면 `--output 폴더`)
- 검증: `python -m unittest discover -s tools -p 'test_*.py'`, 앱 단위 시험 `ExportedBundleTest`
- `coverage`는 자료가 없어 빈 목록이다. 시작 지점(`startNodeId`)은 묶음 형식에 없어 뺐다.
- 서버에 발행하려면 같은 폴더에 `model.json`이 더 있어야 한다. 위치 추정 모델 담당이 준비하며 여기서는 만들지 않는다.
- 지도 버전은 파일 안의 `version`이다. 서버에 발행할 때 정하는 묶음 이름과는 별개다.

© OpenStreetMap contributors, Open Database License (ODbL) 1.0. 원본과 변환 내용은 [OSM 출처](../osm/README.md), [SMASH-CBNU 건물 윤곽 출처](../smash-cbnu/README.md)를 따른다. 출처 필드는 `map.json`에 들어 있다.

- https://www.openstreetmap.org/copyright
- https://opendatacommons.org/licenses/odbl/1-0/
