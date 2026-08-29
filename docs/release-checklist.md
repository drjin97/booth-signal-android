# BOOTH Signal Android 릴리즈 실행 체크리스트

이 파일은 복사해서 매 릴리즈마다 채우는 실행 목록이다. 원칙은
[`release-prevention-guidelines.md`](release-prevention-guidelines.md),
서버 명령과 롤백은 [`release-operations.md`](release-operations.md)에
있다.

## 0. 릴리즈 변수 확정

- [ ] `APP_VERSION_NAME`을 확정했다: `___.___.___`
- [ ] 이전보다 큰 `APP_VERSION_CODE`를 확정했다: `___`
- [ ] `RELEASE_TAG`를 확정했다: `v___`
- [ ] APK 파일명을 확정했다: `booth-signal-___.___.___.apk`
- [ ] 일반 업데이트인지, 강제 업데이트인지 결정했다.
- [ ] 강제 업데이트라면 `MINIMUM_VERSION_CODE`를 새 코드로 올릴 근거를
      릴리즈 노트에 적었다.
- [ ] 테스트할 기기 serial을 하나 지정했다. 여러 기기가 연결돼 있으면
      모든 ADB 명령에 `-s <serial>`을 붙인다.

## 1. 변경 범위와 버전 참조 확인

- [ ] `git status --short --branch`로 기존 사용자 변경을 확인하고, 이번
      릴리즈와 무관한 파일을 커밋 대상에서 제외한다.
- [ ] `android/app/build.gradle.kts`의 `versionCode`와 `versionName`을
      갱신했다.
- [ ] 다음 검색 결과에서 이번 릴리즈에 영향을 주는 오래된 값이 남아 있지
      않다. 과거 릴리즈를 설명하는 문서의 이력 값은 예외로 보존한다.

```bash
rg -n "versionCode|versionName|BOOTH_SIGNAL_APP_|booth-signal-[0-9]" \
  android docs
rg -n "BOOTH_SIGNAL_APP_|booth-signal-[0-9]" \
  /path/to/container_ubuntu/checkin_dashboard \
  /path/to/container_ubuntu/booth_auto_downloader
```

- [ ] Room Entity, DAO, Migration을 변경했다면 스키마 변경 여부와
      롤백 가능성을 판단했다.
- [ ] 마이그레이션 테스트 fixture에 구버전·실패/부분 상태·현재 상태·신규
      DB가 포함되어 있다.
- [ ] BOOTH Signal 변경이라면 `processed_items`의 개별 `archived`만 후보로
      삼고, AssetCatalog의 `price_min == 0` 및 AirDrop의 실제
      `downloadables` 검사를 서버에서 수행하는지 확인했다. bundle/failure
      기록은 공개 projection에 들어가지 않는다.
- [ ] Android에 `detectedAt` 기반 신호 만료, 무료/유료 재판정, 또는
      DownloadManager 404/410을 `EXPIRED`로 바꾸는 코드가 없다.

## 2. 빌드와 자동 테스트

- [ ] JDK 17 이상을 선택했다.
- [ ] 아래 명령이 모두 성공했다.

```bash
cd android
./gradlew :app:testDebugUnitTest \
  :app:lintDebug \
  :app:assembleDebug \
  :app:assembleDebugAndroidTest
```

- [ ] APK 내부 버전이 변수와 일치한다.

```bash
apkanalyzer manifest application-id app/build/outputs/apk/debug/app-debug.apk
apkanalyzer manifest version-name app/build/outputs/apk/debug/app-debug.apk
apkanalyzer manifest version-code app/build/outputs/apk/debug/app-debug.apk
```

- [ ] Room 변경이 있으면 지정한 기기 하나에만 테스트 APK를 설치하고
      instrumentation을 실행했다.

```bash
TEST_DEVICE_SERIAL="<지정한 기기 serial>"
adb -s "$TEST_DEVICE_SERIAL" install -r app/build/outputs/apk/debug/app-debug.apk
adb -s "$TEST_DEVICE_SERIAL" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s "$TEST_DEVICE_SERIAL" shell am instrument -w -r \
  -e package com.drjin.boothsignal \
  -e appUpdateFeed public \
  com.drjin.boothsignal.test/androidx.test.runner.AndroidJUnitRunner
```

- [ ] 같은 지정 기기에서 앱을 강제 종료 후 실행했다.
- [ ] 새 실행의 logcat에 `FATAL EXCEPTION`, `Migration didn't properly
      handle`, `Process: com.drjin.boothsignal` fatal이 없다.
- [ ] 데이터베이스 변경이 있으면 구버전 데이터 보존과 재실행 결과를
      확인했다.

## 3. 소스·태그·APK 공개

- [ ] 변경 diff와 `git diff --check`를 검토했다.
- [ ] 소스를 커밋하고 `main`에 push했다.
- [ ] push된 커밋을 기준으로 `RELEASE_TAG`를 만들었다.
- [ ] APK가 같은 커밋의 빌드 결과이고 파일명이 버전과 일치한다.
- [ ] GitHub Release에 APK를 업로드했다.
- [ ] GitHub Release가 draft/pre-release가 아니며, 직전 Release를 보존했다.
- [ ] 공개 APK URL을 확인했다.

```bash
gh release view "$RELEASE_TAG" --repo drjin97/booth-signal-android
curl -fIL "https://github.com/drjin97/booth-signal-android/releases/download/$RELEASE_TAG/booth-signal-${APP_VERSION_NAME}.apk"
```

## 4. 서버 업데이트 안내 배포

- [ ] `container_ubuntu/checkin_dashboard/checkin-dashboard-app-update.conf`
      를 다음 네 값으로 갱신했다.
  - `BOOTH_SIGNAL_APP_LATEST_VERSION_CODE=$APP_VERSION_CODE`
  - `BOOTH_SIGNAL_APP_LATEST_VERSION_NAME=$APP_VERSION_NAME`
  - `BOOTH_SIGNAL_APP_MINIMUM_VERSION_CODE=$MINIMUM_VERSION_CODE`
  - `BOOTH_SIGNAL_APP_UPDATE_URL` = 실제 GitHub Release APK URL
- [ ] `booth_auto_downloader/README.md`와
      `checkin_dashboard/test_booth_signal_endpoint.py`의 현재 예시도 함께
      갱신했다.
- [ ] 서버 설정을 바꾸기 전에 GitHub APK URL HTTP 200을 확인했다.
- [ ] 서버에 설정을 설치하고 `checkin-dashboard.service`를
      `daemon-reload` 후 재시작했다.
- [ ] 서비스가 `active/running`이다.
- [ ] 로컬 loopback API와 외부 HTTPS API의 `appUpdate` 네 값이 APK와
      정확히 같다.
- [ ] 실패 시 새 네 값을 이전 값으로 복원하고 서비스를 재시작할 수 있다.
- [ ] 서버 projection을 재생성한 뒤 최근 개별 성공 항목만 남고, 실패·무시
      항목과 유료·삭제·다운로드 링크 없는 항목이 빠지는지 확인했다.

## 5. 릴리즈 후 확인과 기록

- [ ] 지정한 기기에서 업데이트 설치 후 앱이 실행된다.
- [ ] 기존 계정/설정/Room 데이터/다운로드 상태가 보존된다.
- [ ] 업데이트 안내 기능이 있는 지원 구버전을 설치해
      `앱 업데이트가 필요합니다`가 표시되는지 확인했다. 기능이 없던 더
      오래된 버전은 직접 설치 경로를 릴리즈 노트에 기록했다.
- [ ] CI의 `AppUpdateBannerDeviceTest`는 네트워크 없는 가짜 피드로도 통과하고,
      지정 기기에서는 `appUpdateFeed=public`으로 실제 공개 피드를 확인했다.
- [ ] 새로고침, 알림, 필요 시 무료 상품 다운로드를 확인했다.
- [ ] 크래시와 서버 오류 로그를 짧게 관찰했다.
- [ ] 릴리즈 노트에 변경·테스트·알려진 제한을 기록했다.
- [ ] `docs/release-operations.md`와 재발 방지 지침이 이번 작업으로
      낡지 않았는지 확인했다.
- [ ] 필요한 경우 `/Users/drjin/Documents/container_ubuntu`의 위키에
      릴리즈 사실, 원인, 검증 결과, 남은 위험을 기록했다.

## 중단 조건

다음 중 하나라도 발생하면 서버 메타데이터를 새 버전으로 바꾸지 않고
릴리즈를 중단한다.

- `versionCode`가 이전보다 크지 않음
- Migration 테스트 또는 지정 기기 실행 실패
- APK 내부 버전·Git 태그·파일명이 불일치
- GitHub APK URL이 아직 없거나 HTTP 200이 아님
- 서버 `appUpdate`가 APK와 다름
- 기존 사용자 데이터 손실 또는 롤백 불가
