# BOOTH Signal Android

BOOTH 한정 무료 상품 신호를 받아 휴대폰의 BOOTH 로그인 세션으로 저장하는 Android 클라이언트입니다.

## 주요 기능

- 디시인사이드 게시물별 무료 상품 피드와 BOOTH 썸네일 표시
- WebView 최초 로그인 및 Android Keystore 기반 세션 보관
- WorkManager·DownloadManager 기반 백그라운드 자동 다운로드
- Wi-Fi 전용, 충전 중 다운로드, BOOTH ID 필터
- 실패 시 회당 3회 재시도 후 10분 간격 재예약
- 사용자 선택 폴더에 상품 ZIP과 미리보기 이미지 저장
- 게시물 단위 로컬 묶음 ZIP 생성
- 서버가 관리하는 현재 무료·다운로드 가능 이벤트 목록과 백그라운드 동기화 감시
- 피드에서 BOOTH 파일 서버 목록을 갱신하고, 새로 허용된 주소의 실패 상품 자동 재시도
- 상품별 실패 원인과 시각 표시, 로그인·다운로드 주소 오류 및 버전별 업데이트 알림
- 한국어 UI, 라이트·다크 테마, 상품 상태 배지

## 개인정보 보호

- BOOTH 쿠키와 로그인 세션은 휴대폰 밖으로 전송하지 않습니다.
- 피드 서버는 공개 이벤트 메타데이터만 제공합니다.
- 다운로드 URL은 허용된 BOOTH HTTPS 호스트만 사용합니다.
- 공개 BOOTH 상품 메타데이터 요청에는 로그인 쿠키를 첨부하지 않습니다.

상세한 경계와 설계는 [`docs/security.md`](docs/security.md) 및
[`docs/architecture.md`](docs/architecture.md)를 참고하세요. 무료 여부와
신호 유효성은 앱이 아니라 서버 projection이 결정합니다.

## 빌드

Android Studio의 JBR 또는 JDK 17 이상이 필요합니다.

```bash
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

개발용 APK는 `android/app/build/outputs/apk/debug/app-debug.apk`에 생성됩니다.

새 버전 배포 시에는 [실행 체크리스트](docs/release-checklist.md)와
[재발 방지 지침](docs/release-prevention-guidelines.md)을 먼저 따르고,
[서버 배포 절차](docs/release-operations.md)의 `appUpdate` 갱신 및 롤백
절차를 적용합니다.

## 서버 계약

기본 피드는 `GET https://wasans.cloud/api/booth-signal/v1/events`입니다. 서버가 Catalog의 무료 가격 판정과 AirDrop의 다운로드 가능 판정을 통과한 항목만 목록으로 관리합니다. 앱은 전체 서버 snapshot을 받아 목록에서 제외된 대기 항목을 정리합니다. 피드는 공개 상품 정보와 `appUpdate`, `downloadHosts`를 제공합니다.
