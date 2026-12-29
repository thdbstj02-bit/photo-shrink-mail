# 사진 줄여 메일 (Photo Shrink Mail)

안드로이드용 간단한 유틸리티 앱입니다. 사진 여러 장을 한 번에 줄여서 **Gmail에 받는 사람·제목·본문·사진 첨부까지 채워진 상태로** 열어 줍니다.

## 주요 기능

- **사진 여러 장 선택**: 한 번에 최대 30장까지 고르고, 여러 번 나눠 고르거나 개별 삭제·전체 비우기도 할 수 있습니다.
- **화질 3단계 프리셋**
  - 작게: 긴 변 1280px, JPEG 품질 65%
  - 중간(기본): 긴 변 1600px, JPEG 품질 78%
  - 선명하게: 긴 변 2048px, JPEG 품질 88%
  - EXIF 회전 정보를 보정하고, 원본 대비 용량과 절감률을 보여 줍니다.
- **받는 사람 주소 저장**: 자주 쓰는 이메일 주소를 최대 20개까지 기기에 저장하고, 칩을 탭하면 바로 입력됩니다. 제목·본문도 기기에 저장됩니다.
- **Gmail로 보내기**: Gmail 앱에 받는 사람(`EXTRA_EMAIL`), 제목, 본문, 압축한 사진(`ACTION_SEND_MULTIPLE` + FileProvider URI)을 한 번에 넘깁니다. Gmail이 없으면 다른 메일 앱 선택 창을 띄웁니다.
- **다른 앱으로 보내기 / 갤러리에 저장**: 압축한 사진을 다른 앱으로 공유하거나 `Pictures/PhotoShrinkMail` 폴더에 저장합니다.
- **다크/라이트 모드**: Material 3 DayNight 테마.

## 개인정보

- 이 앱은 인터넷 권한을 요청하지 않으며, 어떤 사진이나 입력 내용도 외부로 전송하지 않습니다.
- 저장한 이메일 주소·제목·본문은 기기의 앱 전용 저장소(`SharedPreferences`)에만, 압축 사진은 앱 캐시 폴더에만 남습니다.

## 설치

GitHub 저장소의 **Actions** 탭에서 빌드된 `PhotoShrinkMail-debug` 아티팩트(`app-debug.apk`)를 내려받아 안드로이드 기기에서 설치합니다.
(출처를 알 수 없는 앱 설치를 허용해야 할 수 있습니다.)

## 직접 빌드하기

요구 사항: JDK 17, Android SDK (compileSdk 35)

```bash
gradle assembleDebug
```

빌드 결과물: `app/build/outputs/apk/debug/app-debug.apk`

GitHub에서는 `main` 브랜치에 push할 때마다 GitHub Actions가 자동으로 debug APK를 빌드해 아티팩트로 올립니다(`.github/workflows/build-apk.yml`).

## 기술 정보

- 패키지명: `com.photoshrink.mail`
- 언어: Kotlin, XML View 기반
- AGP 8.5.2, Kotlin 1.9.24, Gradle 8.7
- minSdk 26 (Android 8.0), targetSdk 35, compileSdk 35
