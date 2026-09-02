# BOOTH Signal Android 1.1.2

## 변경 사항

- 신규 다운로드 파일과 미리보기 이미지를 선택한 다운로드 폴더 아래
  `상품명-BOOTH ID` 하위 폴더에 저장한다.
- 여러 다운로드 링크가 있는 상품에서 각 파일 완료 때마다 동일한 썸네일이
  중복 저장되던 문제를 수정했다.
- 기존에 저장된 파일과 URI는 이동하거나 변경하지 않는다.

## 릴리즈 식별자

```text
versionName=1.1.2
versionCode=9
Room schema=5
minimumVersionCode=8
```

1.1.1 사용자는 계속 앱을 사용할 수 있으며 1.1.2는 일반 업데이트로 안내한다.

## 검증

- Android unit test, lint, debug APK, instrumentation APK 빌드
- APK 내부 versionName/versionCode 확인
- SAF 상품 하위 폴더 생성·재사용 기기 테스트 추가
