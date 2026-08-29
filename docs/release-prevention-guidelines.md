# BOOTH Signal Android 릴리즈·마이그레이션 재발 방지 지침

이 문서는 앱 버전, Room 데이터베이스, APK, 서버 업데이트 안내가 서로
어긋나거나 잘못된 마이그레이션으로 기존 사용자가 실행조차 못 하는 일을
막기 위한 기준 문서다. 매번 실제 실행 순서는
[`release-checklist.md`](release-checklist.md)를 사용하고, 서버의 세부
명령은 [`release-operations.md`](release-operations.md)를 따른다.

## 1. 릴리즈 식별자를 하나의 묶음으로 관리한다

한 릴리즈는 다음 값을 함께 기록한다.

```text
APP_VERSION_NAME=1.1.1
APP_VERSION_CODE=8
RELEASE_TAG=v1.1.1
APK_NAME=booth-signal-1.1.1.apk
MINIMUM_VERSION_CODE=8
```

- `versionName`만 바꾸지 않는다. Android 업데이트 비교는
  `versionCode`를 사용하며, 모든 정식 릴리즈에서 이전 값보다 커야 한다.
- Git 태그, APK 파일명, APK 내부의 `versionName`/`versionCode`, 피드의
  `latestVersionCode`/`latestVersionName`/`minimumVersionCode`/`url`이
  같은 릴리즈를 가리켜야 한다.
- 버전 문자열을 코드와 서버 설정에 흩어 놓은 채 임의로 수정하지 않는다.
  Android 설정, 서버용 systemd 설정, 자동화 README, 테스트 fixture,
  릴리즈 노트를 함께 검색하고 갱신한다.
- APK를 서버 웹 루트에 복사하지 않는다. APK는 GitHub Release의 버전 태그
  자산으로만 공개하고, 서버는 업데이트 메타데이터만 제공한다.

## 2. Room 스키마와 앱 버전을 별도로 판단한다

앱 버전이 올라간다고 Room 스키마 버전을 무조건 올리지 않는다. 실제 테이블,
컬럼, 인덱스, 외래 키가 바뀔 때만 스키마 버전을 올리고, 앱 버전과 Room
버전의 관계를 릴리즈 기록에 남긴다.

- 이미 배포한 `Migration`의 동작은 임의로 고치지 않는다. 수정이 필요하면
  구버전 DB와 해당 Migration을 재현하는 테스트를 먼저 추가한다.
- Entity 선언과 SQL의 결과가 정확히 같아야 한다. 특히 인덱스·유니크 여부,
  컬럼 nullability, 기본값, 복합 primary key를 SQL에만 추가하지 않는다.
- 다음 DB 상태를 모두 테스트한다.
  - 지원하는 가장 오래된 스키마
  - 직전 릴리즈에서 생성된 스키마
  - Migration 도중 실패했지만 이전 `user_version`으로 돌아간 상태
  - 일부 테이블/인덱스만 남은 부분 상태
  - 신규 설치의 빈 DB
- Room Migration이 실패하면 트랜잭션이 롤백되어 이전 버전으로 남을 수
  있다. 따라서 “실패한 뒤 수정된 앱으로 다시 실행”하는 경로를 반드시
  테스트한다.
- 이전 앱으로 롤백할 가능성이 있으면 새 Room 스키마를 도입하기 전에
  이전 바이너리가 새 DB를 열 수 있는지 확인한다. Room은 자동 downgrade를
  제공하지 않으므로, 필요하면 스키마를 유지하거나 롤백 정책을 별도로
  결정한다.
- 데이터 삭제·초기화로 크래시를 숨기지 않는다. 기존 이벤트와 다운로드
  상태 보존이 확인된 복구 Migration을 우선한다.

## 3. 빌드 게이트를 통과한 결과만 릴리즈한다

최소 게이트는 JDK 17 이상에서 다음을 모두 통과해야 한다.

```bash
cd android
./gradlew :app:testDebugUnitTest \
  :app:lintDebug \
  :app:assembleDebug \
  :app:assembleDebugAndroidTest
```

Room 변경이 있으면 실제 기기에서 Migration instrumentation도 실행한다.
여러 기기가 연결된 환경에서는 `connectedDebugAndroidTest`처럼 모든 기기를
자동 선택하는 명령을 사용하지 말고, 선택한 기기의 serial을 모든 ADB 명령에
명시한다.

```bash
TEST_DEVICE_SERIAL="<사용자가 지정한 테스트 기기 serial>"
adb -s "$TEST_DEVICE_SERIAL" install -r android/app/build/outputs/apk/debug/app-debug.apk
adb -s "$TEST_DEVICE_SERIAL" install -r android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$TEST_DEVICE_SERIAL" shell am instrument -w -r \
  -e package com.drjin.boothsignal \
  com.drjin.boothsignal.test/androidx.test.runner.AndroidJUnitRunner
```

기기 확인, 설치, 실행, logcat, instrumentation 모두 같은 serial을 써야
한다. 다른 작업용 기기는 조회·설치·테스트 대상에 포함하지 않는다.

업데이트 메타데이터를 이미 이해하는 지원 구버전도 지정 기기에 설치해
`앱 업데이트가 필요합니다` 알림을 확인한다. 앱 업데이트 안내 기능이
존재하지 않는 더 오래된 버전은 서버 배너로 소급할 수 없으므로, 해당
버전에서 자동 알람을 기대하지 말고 새 APK 직접 설치 경로를 릴리즈 노트에
명시한다. `AppUpdateBannerDeviceTest`는 CI에서 외부 DNS에 의존하지 않도록
기본적으로 가짜 피드를 사용하고, 실제 공개 피드 검증은 지정 기기에서
`-e appUpdateFeed public`을 명시해 별도로 실행한다.

## 4. APK와 서버 메타데이터를 순서대로 공개한다

서버가 아직 존재하지 않는 APK URL을 광고하지 않도록 순서를 지킨다.

1. 테스트와 APK 내부 버전을 확인한다.
2. 소스를 커밋하고 `main`에 push한다.
3. 같은 커밋을 가리키는 GitHub Release 태그를 만든다.
4. 버전이 들어간 APK 자산을 업로드하고 실제 다운로드 URL이 HTTP 200인지
   확인한다.
5. 그 뒤에만 서버의 네 가지 `BOOTH_SIGNAL_APP_*` 값을 갱신한다.
6. systemd를 reload/restart하고 로컬·외부 피드에서 `appUpdate`가 APK와
   정확히 일치하는지 확인한다.
7. 새 버전의 실기기 실행과 데이터 보존을 확인할 때까지 직전 Release를
   삭제하지 않는다.

현재 프로젝트는 별도 release signing 설정이 없고 테스트용 debug 서명 APK를
사용해 왔다. 이 상태에서 unsigned `app-release.apk`를 배포하지 않는다.
공개 배포가 필요해지면 서명 키를 저장소 밖의 비밀로 관리하고, 같은 키로
서명된 release APK를 먼저 실기기에서 업데이트 설치한 뒤 배포한다.

## 5. 업데이트 강제 수준을 의도적으로 정한다

- `latestVersionCode`는 실제 공개된 최신 APK의 코드와 같아야 한다.
- 일반 업데이트는 `minimumVersionCode`를 이전 안정 버전으로 둔다.
- 실행 불가, 데이터 손상, 보안 결함처럼 구버전을 계속 쓸 수 없는 경우에만
  `minimumVersionCode`를 새 버전 코드로 올린다.
- 구버전이 이미 시작 단계에서 무한 크래시하는 경우 서버 배너만으로는
  복구되지 않을 수 있다. 해당 사용자에게 APK 설치 경로를 별도로 안내하고,
  새 버전의 구버전 DB 복구 테스트를 함께 제공한다.

## 6. 장애가 나면 먼저 보존하고 원인을 고정한다

- 크래시가 보고되면 앱 버전, Android 버전, DB `user_version`, 첫 fatal
  exception, 마지막으로 성공한 릴리즈를 기록한다.
- 문제 APK를 새 릴리즈로 덮어쓰지 말고, 직전 Release와 서버 메타데이터를
  유지한 채 재현 fixture를 만든다.
- 잘못된 Migration은 “이번 버전에서만 통과”시키지 말고, 실패 상태에서
  재실행하는 회귀 테스트를 추가한다.
- 수정 후에는 코드, APK, Git 태그, 서버 피드, 위키 기록의 다섯 가지가
  동일한 릴리즈를 가리키는지 다시 확인한다.

## 7. 완료 정의

릴리즈 완료는 APK가 빌드됐다는 뜻이 아니다. 다음이 모두 확인되어야 한다.

- 단위 테스트·Lint·APK/테스트 APK 빌드 통과
- 필요한 경우 지정 기기에서 Migration과 실행 확인
- 지원 구버전에서 업데이트 알람 표시 확인 또는 직접 설치 경로 기록
- Git 커밋·태그·GitHub Release 자산 일치
- Release 자산 URL HTTP 200
- 서버 systemd active 및 public feed의 `appUpdate` 일치
- 직전 릴리즈와 롤백 방법 보존
- 이번 변경과 남은 위험을 릴리즈 문서/위키에 기록

## 8. BOOTH 신호 유효성은 서버가 소유한다

- Android는 `detectedAt + N시간` 같은 자체 만료 규칙을 만들거나, BOOTH
  다운로드 URL의 404/410을 신호 만료로 바꾸지 않는다. 서명된 직접 다운로드
  URL은 신호의 유효기간과 별개로 실패할 수 있다.
- 무료/유료 여부도 Android가 다시 판정하지 않는다. 서버가 Catalog의
  `price_min == 0`과 AirDrop의 실제 다운로드 가능 링크 검사를 통과시킨
  항목만 앱으로 보낸다. 앱은 받은 항목의 링크를 해석하고 허용된 호스트만
  다운로드한다. 페이지가 바뀌어 링크가 사라지면 다운로드 실패로 기록하고,
  다음 서버 snapshot이 신호의 포함 여부를 결정한다.
- 서버 projection은 AirDrop 번들의 `booth_ids` 전체를 신호로 복사하지 않는다.
  번들 하나에 성공·실패 항목이 함께 들어갈 수 있으므로, 성공적으로 보관된
  개별 item만 후보로 사용한다.
- 후보는 AssetCatalog와 같은 `price_min == 0` 규칙을 현재 BOOTH 페이지에
  적용하고, AirDrop의 실제 `downloadables` 탐색까지 통과한 경우에만 공개한다.
  유료·상품 삭제·다운로드 링크 없음은 서버에서 제외하고, timeout/5xx 같은
  일시 오류는 직전 확인 결과를 잠시 보존한다.
- 앱은 매 refresh 때 서버의 전체 bounded snapshot을 읽는다. snapshot에 없는
  대기 항목은 앱이 만료 판정하는 대신 `SERVER_REMOVED`로 표시하고 자동 큐에서
  제외한다. 서버가 다시 보내면 다시 대기할 수 있다.
- 무료 판정 parser를 변경할 때는 AssetCatalog와 Booth Signal 양쪽 fixture에
  일반 무료, 유료 variation, 수정용 무료 variation, 가격 미확인, 링크 없음
  사례를 함께 추가한다. 공개 projection에는 쿠키, AirDrop token, 직접 URL,
  로컬 경로가 절대 들어가지 않는다.
- 서버 projection을 바꾼 뒤에는 실패/무시 항목이 빠지고 최근 정상 무료 항목만
  남는지 확인한 다음 앱을 배포한다. 앱을 먼저 배포하거나 CI의 외부 BOOTH
  접속 성공을 필수 게이트로 만들지 않는다.
