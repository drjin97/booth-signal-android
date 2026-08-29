# BOOTH Signal Android 1.1.1

## 변경 사항

- BOOTH 무료 알림의 포함·제외와 retention을 서버 projection의 책임으로
  옮겼다.
- 서버는 AirDrop에서 개별 상품 archive가 성공한 항목만 후보로 삼고,
  AssetCatalog와 같은 `price_min == 0` 및 실제 `downloadables` 재확인을
  모두 통과한 항목만 공개한다.
- Android의 고정 36시간 만료와 DownloadManager 404/410 기반 `EXPIRED`
  전환을 제거했다. 서버 전체 snapshot에서 빠진 대기 항목은
  `SERVER_REMOVED`로 표시한다.
- Room schema 5 migration에서 과거 클라이언트가 만든 `EXPIRED`와
  `NOT_FREE` 기록을 서버 관리 상태로 정리한다.

## 릴리즈 식별자

```text
versionName=1.1.1
versionCode=8
Room schema=5
minimumVersionCode=8
```

`1.1.0` 이하에서 이번 오류를 피하려면 1.1.1로 업데이트해야 한다.
업데이트 배너 기능이 없던 더 오래된 APK는 GitHub Release APK를 직접
설치해야 한다.

## 검증

- Android unit test, lint, debug APK, instrumentation APK 빌드 통과
- 서버 BOOTH Signal/AirDrop, AssetCatalog, feed endpoint 테스트 통과
- 외부 CI는 장시간 소요로 이번 확인 대상에서 제외했다.
- 테스트 기기는 현재 연결 해제 상태라 실기기 확인은 별도 보류했다.
