# Moments 육아일기 · ChildMomentSnap

아이의 하루를 사진 한 장이나 짧은 글로 남기는 한국어 Android 앱입니다. 두 아이가 함께 나온 날은 한 번만 기록하고 두 아이의 앨범에서 같은 글을 열 수 있습니다.

[첫 정식판 총괄 이슈](https://github.com/camai/ChildMomentSnap/issues/1) · [제품 요구사항](doc/PRD.md) · [화면 설계](doc/screen_guide.md) · [구현·검사 현황](doc/plans/play-v1/TASKS.md)

![손그림 아이콘을 적용한 우리 일기, 초안 확인, 월간 앨범 웹 시안](design/preview-icons.png)

## 설치 없이 화면을 확인하려면

[웹 시안](design/index.html)을 열고 날짜를 골라 일기를 써 보세요. 새 글은 ‘나만 보기’로 시작합니다. ‘가족’을 고르면 지금과 앞으로 승인받을 가족에게 무엇이 보이는지 확인한 뒤 저장합니다. 초안과 초대는 예시로 동작하며 새로 고치면 편집 내용이 사라집니다.

**바탕화면에서 열어 보려면** 저장소 최상위에서 Node.js로 아래 명령을 실행합니다.

```sh
node release/prepare.mjs --out "$HOME/Desktop/Moments_출시검토"
```

`Moments_출시검토.html`을 열면 일기 시안과 앨범 비교 과제, 한국어 스토어 문구·그림, 개인정보 안내와 계정 삭제 화면을 볼 수 있습니다. 같은 이름의 폴더와 함께 옮기세요. 이미 파일이나 폴더가 있으면 새 이름을 지정합니다. 이 사본에는 로그인이나 삭제 요청 제출 기능이 없습니다.

[앨범 비교 과제](design/research/index.html)에서는 두 화면을 번갈아 보여주고 처음 쓴 글을 찾는 데 얼마나 걸리는지 확인합니다. 실제 아이 정보를 입력할 필요가 없습니다. 완료하거나 중단한 응답을 저장하면 그 브라우저에 남습니다. ‘진행자 기록’에서 결과표를 내려받거나 지울 수 있습니다.

## 서버 없이 시작하기

JDK 17과 Android SDK 36을 설치하고 저장소 최상위 폴더에서 실행합니다. 앱의 최소 Android 버전은 8.1(API 27)입니다.

```sh
./gradlew testDebugUnitTest :app:assembleDebug :app:lintDebug --max-workers=3
```

위 명령은 검사 후 `app/build/outputs/apk/debug/app-debug.apk`를 만듭니다. 휴대폰에 자동으로 설치되지는 않습니다. 개발자가 앱을 실행할 때는 Android Studio에서 이 폴더를 열고 `app`과 테스트용 에뮬레이터를 선택한 뒤 Run을 누릅니다.

1. 아이 별명을 입력하고 ‘내 기기에서 시작하기’를 누릅니다. 일기를 남길 날짜를 고릅니다.
2. ‘기록하기’를 누르면 ‘AI 초안’이 먼저 선택됩니다. 서버가 없을 때는 AI가 글을 만들지 않습니다. 이 화면에서 ‘사진 선택’으로 사진을 고르거나 한 줄을 적습니다. ‘직접 쓰기’로 전환할 필요는 없습니다.
3. 두 아이가 함께 나온 사진이라면 ‘+ 아이 추가’로 둘째 별명도 넣습니다. ‘나만 보게 저장’을 누른 뒤 ‘돌아보기’에서 아이와 달을 골라 같은 일기가 보이는지 확인합니다.

개인 일기와 사진은 기기에만 저장합니다. 앱을 삭제하거나 기기를 잃으면 복구할 수 없습니다. 로그인만으로 기기 일기를 가족에게 보내지 않습니다.

## 가족 공유와 AI를 확인하려면

[Supabase 로컬 설정과 검사](supabase/README.md)를 따릅니다. 가족 초대를 수락한 성인은 관리자가 승인한 뒤에만 가족 글을 읽습니다. 보호자는 본인 글만 수정·삭제할 수 있습니다. Android 음성 인식기가 만든 문장을 보호자가 확인하고 고칩니다. 기기 설정에 따라 인식기가 외부에서 음성을 처리할 수 있습니다. AI에는 동의를 받고 확인한 문장과 선택한 사진을 전송합니다. 앱은 원음을 보관하지 않습니다.

## 배포용 빌드를 준비할 때

일반 개발과 가족 공유 검사에는 업로드 키가 필요 없습니다. `./gradlew :app:bundleRelease`로 미서명 파일을 만들 수 있습니다.

1. [공개용 설정 양식](web/publication.example.json)을 저장소 밖의 `$HOME/moments-publication.json`에 복사하고 [운영자 확인 항목](web/README.md)을 채웁니다. 개인정보 안내와 계정 삭제 페이지에 들어갈 공개 정보만 사용합니다.
2. 다음 명령으로 공개용 웹 폴더를 만듭니다. 실제 사이트 게시와 이메일 링크 확인은 따로 진행합니다.

```sh
node web/build.mjs --config "$HOME/moments-publication.json" --out "$HOME/moments-public-site"
```

3. [Play 앱 서명](https://developer.android.com/studio/publish/app-signing?hl=ko)을 사용하는 경우 Play Console의 업로드 인증서에 맞는 키를 준비합니다. Google이 설치 파일에 서명하는 앱 서명 키와 구분하세요. 업로드 키 파일 경로와 비밀번호, 별칭, 키 비밀번호를 각각 `CMS_UPLOAD_STORE_FILE`, `CMS_UPLOAD_STORE_PASSWORD`, `CMS_UPLOAD_KEY_ALIAS`, `CMS_UPLOAD_KEY_PASSWORD` 환경변수로 제공합니다. 비밀값은 저장소나 명령 이력에 남기지 마세요.
4. [서명 도구](release/bundle.mjs)는 웹과 같은 설정에서 공개 사이트 주소, Supabase 주소와 공개 키를 읽습니다. `--check`는 설정 형식과 파일 경로를 검사합니다. `--sign`은 로컬에서 번들을 만들고 서명 인증서를 비교합니다. 두 명령 모두 Play에 제출하지 않습니다.

```sh
node release/bundle.mjs --config "$HOME/moments-publication.json" --check
node release/bundle.mjs --config "$HOME/moments-publication.json" --sign
```

이전 Git 이력에 Google 인증 정보와 서명 설정이 남아 있습니다. 사용 이력을 확인하고 유효한 값은 교체하세요. 새 버전에서 파일을 제외해도 과거 커밋은 남습니다.

**Google Play 정식 출시는 보류 중입니다.** 실제 AI 응답과 비용, 두 휴대폰의 동기화, 보호자 사용성, 운영자 정보와 Play 제출 조건은 [출시 확인표](doc/plans/play-v1/TASKS.md#release)에서 추적합니다.

## 코드에서 찾기

| 경로 | 역할 |
|---|---|
| [앱 시작 화면](app/src/main/java/com/jg/childmomentsnap/apps/ui/CmsApp.kt) | `MainActivity`에서 Material 3 화면으로 연결 |
| [홈](feature/home/src/main/java/com/jg/childmomentsnap/feature/home) | 일기 작성과 상세, 음성 인식, 월간 앨범, 가족과 설정 |
| [기기 저장과 서버 통신](core/data/src/main/kotlin/com/jg/childmomentsnap/core/data) | 사진 보관, 가족 공개 범위, 동기화, AI 전송 |
| [기존 일기 이전](core/database/src/main/java/com/jg/childmomentsnap/database/room/DiaryDatabase.kt) | Room 버전 1~4에서 5로 이전 |
| [서버](supabase) · [계정 삭제 요청](web/account-deletion) | 접근 권한 검사, 초안 사용량, 신고, 삭제 요청과 처리 |
