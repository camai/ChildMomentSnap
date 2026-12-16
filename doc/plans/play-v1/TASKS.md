# Google Play 첫 정식판 개발 순서

[camai의 총괄 이슈 #1](https://github.com/camai/ChildMomentSnap/issues/1)에 세부 이슈 14개와 선행 관계 17개를 연결했습니다. [PRD의 네 기능](../../PRD.md)과 [화면 S0~S9](../../screen_guide.md)는 로컬에서 구현과 검사를 진행했습니다. **정식 공개는 보류합니다.** 실제 AI로 초안이 나오고 두 휴대폰에서 공유한 글과 사진이 정확히 보이는지 같은 출시 후보에서 확인해야 합니다.

## 어디까지 확인했나

2026년 12월 16일 기준 통합본은 로컬 브랜치 `codex/play-v1`에 있습니다. GitHub에는 이슈와 선행 관계를 등록했습니다. 아직 푸시하거나 PR을 올리지 않았습니다. 아래의 ‘남은 확인’까지 통과한 뒤 각 이슈를 닫습니다.

기존 사용자의 기록을 지키는 #2와 #3부터 확인합니다. #4를 적용하면 #5에서 서버 없이 일기를 쓸 수 있습니다. #6을 기준으로 가족 초대와 AI 사용량을 따로 검사합니다. #10에서 기기와 서버의 변경을 합친 뒤 #11의 앨범과 #14의 삭제 범위를 대조합니다. #12의 사용성 조사와 #13의 출시 준비는 기능 개발 중에도 할 수 있습니다.

| 이슈 | 먼저 필요한 이슈 | 로컬 변경과 확인 근거 | 남은 확인 |
|---|---|---|---|
| [#2 기존 일기·초안](https://github.com/camai/ChildMomentSnap/issues/2) | 없음 | [Room 1~4에서 5로 이전할 때 건수·날짜·본문·즐겨찾기·초안·사진 주소 대조](../../../core/database/src/test/java/com/jg/database/DatabaseMigrationTest.kt) | 배포 이력이 있는 실기기의 업데이트 |
| [#3 사진 보존](https://github.com/camai/ChildMomentSnap/issues/3) | #2 | [일기와 초안이 같은 사진을 쓸 때, 접근 만료·같은 주소 재선택·복사 중 편집·저장 실패 검사](../../../core/data/src/test/kotlin/com/jg/childmomentsnap/core/data/journal/JournalLocalTest.kt) | 실제 사진 선택 권한 만료와 재부팅 |
| [#4 Material 3](https://github.com/camai/ChildMomentSnap/issues/4) | 없음 | [손그림 아이콘, 세 탭, 넓은 화면, 밝고 어두운 테마와 큰 글자 렌더링](../../../core/ui/src/main/kotlin/com/jg/childmomentsnap/core/ui/component/home/MomentsShell.kt)와 [인터넷 없이 돌아온 읽기 전용 화면에서 가족 별명과 쓰기 버튼 숨김](../../../app/src/test/java/com/jg/childmomentsnap/ViewerStartupTest.kt) | 실기기 글꼴·TalkBack·폴더블 전환 |
| [#5 기록·재열기](https://github.com/camai/ChildMomentSnap/issues/5) | #3 · #4 | [앱 시작부터 아이 추가, 날짜 선택, 저장, 재열기, 수정 실패·재시도와 삭제 확인](../../../app/src/test/java/com/jg/childmomentsnap/MomentsAppTest.kt) | [화면 재생성 검사](../../../app/src/test/java/com/jg/childmomentsnap/ExternalPickerRecoveryTest.kt)와 별도로 실기기에서 촬영·프로세스 종료 확인 |
| [#6 가족별 권한](https://github.com/camai/ChildMomentSnap/issues/6) | #2 | [한국어 가입 메일과 확인 전 로그인 거부](../../../supabase/tests/confirm_email.py), [다른 가족의 원문·사진 접근과 읽기 전용 계정의 쓰기 거부](../../../supabase/tests/family_http.py) | 외부 메일 수신, 성인과 법정대리인 확인 절차 |
| [#7 초대·승인](https://github.com/camai/ChildMomentSnap/issues/7) | #6 · #4 | [읽기 전용 기본값, 같은 이름의 신청자 구별, 수락과 승인 분리, 관리자 이전과 접근 회수](../../../feature/home/src/test/java/com/jg/childmomentsnap/feature/home/family/FamilyScreenTest.kt)와 [권한 변경 중 화면 이탈과 차단·새로고침 실패 뒤에도 쓰기 제한 유지](../../../core/data/src/test/kotlin/com/jg/childmomentsnap/core/data/journal/JournalServiceTest.kt) | 두 기기의 승인 전후와 재접속 |
| [#8 AI 사용량](https://github.com/camai/ChildMomentSnap/issues/8) | #6 | [동의, 월 한도·잔여 횟수, 중복 요청, 취소·실패·철회, 수신 확인 한 번만 차감](../../../supabase/functions/diary-draft/tests/local.ts) | 실제 모델 계약·비용과 월 한도 결정 |
| [#9 음성·AI 편집](https://github.com/camai/ChildMomentSnap/issues/9) | #5 · #8 | [전사문 수정 후 재확인, 동의, 초안 복원, 원문 비교·수정·신고, 두 번 눌러도 한 건 저장](../../../app/src/test/java/com/jg/childmomentsnap/DraftReviewFlowTest.kt) | 기기 음성 인식과 실제 생성 시간·정확도 |
| [#10 가족 동기화](https://github.com/camai/ChildMomentSnap/issues/10) | #5 · #7 | [편집 중 연결이 끊겨도 불러온 사진과 글을 함께 저장](../../../app/src/test/java/com/jg/childmomentsnap/FamilyOfflineEditTest.kt), [기기별 저장소에서 재연결 후 공유·권한 회수·비공개 전환 확인](../../../core/data/src/localTest/kotlin/com/jg/childmomentsnap/core/data/journal/AndroidFamilyLocalTest.kt) | 실제 두 휴대폰의 충돌·재부팅·망 전환 |
| [#11 아이별 앨범](https://github.com/camai/ChildMomentSnap/issues/11) | #10 | [형제자매 일기 한 편, 월 경계, 첫·최근 글, 예전 시각, 넓은 화면의 숨김과 원문 재열기](../../../feature/home/src/test/java/com/jg/childmomentsnap/feature/home/album/MonthlyAlbumTest.kt)과 [보호자 둘과 읽기 전용 한 명의 아이별 합계·첫 글·최근 글 대조](../../../core/data/src/localTest/kotlin/com/jg/childmomentsnap/core/data/journal/AndroidFamilyLocalTest.kt) | 실제 가족이 각자 기기에서 확인 |
| [#12 다자녀 가정 과제](https://github.com/camai/ChildMomentSnap/issues/12) | 없음 | [월초 첫 글 찾기, 공개 범위 이해, 중단과 결과 내보내기](../../../design/research/index.html), [익명 응답의 순서별 집계와 중복 검사](../../../design/research/summarize.cjs) | 실제 참여자와 35일 관찰 결과 |
| [#13 자동 검사·서명](https://github.com/camai/ChildMomentSnap/issues/13) | 없음 | [포크 전용 자동 검사](../../../.github/workflows/sonarcloud-analyze.yml), [웹·앱 공개 설정 대조와 임시 키 서명 검증](../../../release/bundle.mjs) | 원격 CI, Play Console 요건과 실제 업로드 키 |
| [#14 신고·삭제](https://github.com/camai/ChildMomentSnap/issues/14) | #9 · #10 | [가입 확인·개인정보 안내와 웹 삭제 접수](../../../web/README.md), [계정 전환 뒤 삭제 확인](../../../core/data/src/test/kotlin/com/jg/childmomentsnap/core/data/journal/JournalServiceTest.kt), [신고 처리 권한](../../../supabase/functions/diary-draft/tests/local.ts) | 실제 문의처, 공개 주소, 운영자 처리와 보관 기한 |
| [#15 공개 판단](https://github.com/camai/ChildMomentSnap/issues/15) | #11 · #13 · #14 | [한국어 스토어 문구와 그래픽 검사](../../../release/prepare.mjs), [로컬 빌드 결과](#local-checks) | 서명 후보에서 네 기능을 확인하고 실제 화면을 촬영한 뒤 스토어 제출 조건 대조 |

<a id="local-checks"></a>
### 검사 환경과 결과

**직접 쓰기와 아이별 앨범은 서버 없이 확인할 수 있습니다.** 가족 공유 검사는 이 컴퓨터에서 실행한 [로컬 Supabase](../../../supabase/README.md)를 사용했습니다. AI 응답에는 예시 문장을 썼습니다. 아래 APK와 AAB에는 운영 서버 설정이 없어서 가족 공유와 실제 AI 생성을 쓸 수 없습니다.

- **Android**는 [실제 앱 진입점](../../../app/src/main/java/com/jg/childmomentsnap/apps/ui/CmsApp.kt)에서 일기, 돌아보기, 가족 탭으로 연결됩니다. [Robolectric 검사](../../../app/src/test/java/com/jg/childmomentsnap/ExternalPickerRecoveryTest.kt)에서는 사진과 카메라 결과를 모의로 돌려주고 화면을 다시 만들어 입력이 남는지 확인했습니다. [AI 편집 검사](../../../app/src/test/java/com/jg/childmomentsnap/DraftReviewFlowTest.kt)에서는 확인한 문장과 사진만 전송하고, 신고 뒤 수정한 글이 한 편만 저장됐습니다. 계정을 바꾼 뒤 현재 계정 조회가 실패해도 이전 계정의 삭제 확인을 마칠 수 있게 했습니다.
- **서버**는 기존 변경 10개에 [11번째 권한 회수 처리](../../../supabase/migrations/20261216120900_access_revocation.sql)를 추가하는 경우와 빈 환경에서 11개를 모두 적용하는 경우로 나눠 검사했습니다. 두 환경에서 각각 SQL 검사 336건이 통과했습니다. 별도로 Deno 검사 26건이 통과했습니다. 동시에 같은 초안을 두 번 요청하고 두 번 수신 확인해도 한 번만 차감됐습니다.
- **인증과 가족 공유**는 로컬 메일함에서 가입 링크를 확인하고, 별도 계정으로 가입 전후의 접근 범위를 검사했습니다. 보호자 둘과 읽기 전용 한 명이 두 아이의 앨범에서 같은 기록을 확인했습니다. 시험용 가족을 닫을 때 요청 직전·응답 직후에 연결이 끊긴 경우를 재현했습니다. 장애가 계속되면 관리자 계정을 남기고 복구한 뒤 정리했습니다. 마지막 검사 후 임시 로그인, 가족, 사진과 정리 대기 건은 0건입니다.
- **웹과 출시 도구**는 Node.js 검사 42건이 통과했습니다. Chrome에서 삭제 요청 41가지 상황은 모의 응답으로 확인했습니다. 별도로 로컬 서버에 일반 계정과 마지막 관리자의 실제 삭제 요청을 각각 한 건씩 접수했습니다. 개인정보 안내와 이메일 확인 화면은 8가지 조건에서 확인했습니다.
- **바탕화면 검토본**은 Chrome과 macOS WKWebView에서 너비 320·414·1280으로 열었습니다. ‘나만 보기’ 기본값과 읽기 전용 화면, 지난달 원문과 스토어 자료를 확인했습니다. Chrome에서는 재연결 후 편집 화면에서 저장하는 경우와 상세 화면에서 다시 반영하는 경우를 따로 검사했습니다. 실제 참여자의 의견과 재방문 기록은 아직 없습니다.

### 앱 빌드와 서명

- JDK 17과 21에서 각각 같은 단위 검사 260건이 통과했습니다. 실패와 건너뜀은 없습니다. 일곱 모듈의 Lint 결과는 오류 0건, 경고 103건, 참고 1건입니다. Debug 앱과 기기 검사 APK를 빌드했습니다. 기기 설치는 진행하지 않았습니다.
- [포크의 자동 검사 설정](../../../.github/workflows/sonarcloud-analyze.yml)은 actionlint를 통과했습니다. JDK 21로 빌드 명령을 로컬에서 실행했습니다. GitHub Actions 실행과 Sonar 품질 판정은 남았습니다.
- 앱 식별자는 `com.jg.childmomentsnap`, 버전은 `1.0 (1)`입니다. 최소 API 27, 대상 API 36입니다. APK 정렬과 64비트 네이티브 라이브러리 8개의 적재 정렬, 번들의 `PAGE_ALIGNMENT_16K`를 확인했습니다. [16KB 기기 실행](https://developer.android.com/guide/practices/page-sizes?hl=ko)은 아직 확인하지 못했습니다.
- 이전 Google 인증 파일이 앱 리소스에 들어오면 빌드가 중단됩니다. 업로드 서명을 요청한 경우에는 서명값이 빠져도 중단됩니다. 별도 시험 폴더에서 일회용 키로 APK와 AAB를 서명해 인증서를 대조한 뒤 키를 폐기했습니다. 아래 Release 파일은 기본 설정으로 만든 미서명 파일입니다. 이전 공개 이력의 Google 인증 정보와 서명 설정은 사용 이력을 확인하고 유효한 값을 교체해야 합니다.

| 최종 로컬 파일 | SHA-256 |
|---|---|
| Debug APK | `162d458cdf6f733e87ffdc2afbeeaad1e5932c47ef776fcd0f0c1cf2dbd01d9c` |
| 미서명 Release APK | `9437cef595448e08e6e3b4747672401203393ddc568c7af2ee746f60ca887e14` |
| 미서명 Release AAB | `1692471f8a6f6ab7ae6af2add810aac9e2743418f67f7653fff8234c792052cb` |

검사한 입력 527개의 SHA-256은 `19673d87b8bf16d2c4081a1d5208dcfe4aeead5b3213e06e74bbe2e588b90aa0`입니다. 문서와 로컬 비밀 설정을 제외한 앱·서버·웹·출시 도구·빌드 파일의 경로와 해시를 정렬해 계산했습니다. 검사한 컴퓨터에는 파일별 목록이 `.git/qa/play-finish-20261216/tested-sources.json`에 있습니다.

### 로컬에서 나눈 검토 순서

브랜치 이름 앞에 `codex/`를 붙입니다. `play-build` 이후 Android, 서버, 화면 시안을 각각 검토할 수 있습니다. Android 검사 수는 해당 단계에 포함된 전체 건수입니다.

| 브랜치와 커밋 | 기준 | 확인할 변경 |
|---|---|---|
| `play-build` · `119f39b` | camai의 `main` | 포크 자동 검사, 기기·서버 설정 분리, 인증 파일 제외. 71건 통과 |
| `play-compat` · `53a91f4` | `play-build` | 기존 사진·음성 경로와 Android SDK 호환. 110건 통과 |
| `play-preserve` · `429611a` | `play-compat` | 기존 일기와 사진 이전. 139건 통과 |
| `play-journal` · `16f0ff4` | `play-preserve` | 오프라인 쓰기, 동기화와 앨범 집계. 195건 통과 |
| `play-android` · `a7e8d99` | `play-journal` | Material 3 화면, AI 편집, 권한과 계정 전환. 260건 통과 |
| `play-server` · `fe7bd8c` | `play-build` | 가입 메일, 권한, AI 사용량, 신고와 삭제 |
| `play-privacy` · `96ee67c` | `play-server` | 개인정보 안내와 브라우저의 가입 확인·계정 삭제 |
| `play-preview` · `a01b95e` | `play-build` | 웹 시안, 앨범 비교와 스토어 그림 |

`codex/play-v1`은 기존 작업 위에 각 변경을 모아 확인한 로컬 통합본입니다. Android와 서버 양쪽을 쓰는 [연동 검사](../../../supabase/tests/android_family.py), [검토본 생성](../../../release/prepare.mjs)과 [서명 도구](../../../release/bundle.mjs)는 관련 브랜치의 변경을 함께 적용한 뒤 검토합니다. 통합본 전체를 하나의 PR로 올리지 않습니다.

## 출발한 코드와 이전 작업

기준은 [camai/ChildMomentSnap의 main, a148461](https://github.com/camai/ChildMomentSnap/tree/a148461aac2b10cc69a16401fad6ef16ec30bcb2)입니다. 이 작업 공간의 `origin`과 GitHub CLI는 포크를 가리킵니다. 원본은 `upstream`입니다. 과거 [직접 작성·상세 작업](../diary-crud/TASKS.md)과 [제품 후속 작업 T1~T7](../product-followup/TASKS.md)은 당시 상태를 보존합니다. 후속 작업표는 로컬 `64c56bb`에 있고 포크 기준 커밋에는 없습니다. T6은 실제 AI 응답과 생성 시간 측정, T7은 변경 단위별 PR과 서버 커밋·자동 검사 결과 확인입니다.

| 포크의 기준 커밋에서 확인한 차이 | 재사용할 범위와 새로 확인할 일 |
|---|---|
| 직접 쓰기는 선택한 날을 넘깁니다. 사진 경로는 [CmsApp](../../../app/src/main/java/com/jg/childmomentsnap/apps/ui/CmsApp.kt)에서 날짜를 넘기지 않고 [VoiceRecordingViewModel](../../../feature/moment/src/main/kotlin/com/jg/childmomentsnap/feature/moment/viewmodel/VoiceRecordingViewModel.kt)이 현재 시각으로 저장합니다. [피드](../../../feature/feed/src/main/java/com/jg/childmomentsnap/feature/feed/screen/FeedScreen.kt)는 사진 대신 아이콘을 표시합니다. | 첫 수정은 날짜 보존과 실제 사진 재열기입니다. 사용자가 고른 기록일과 저장 시각을 별도 값으로 관리합니다. |
| [일기 테이블](../../../core/database/src/main/java/com/jg/childmomentsnap/database/entity/DiaryEntity.kt)에 작성자·가족·아이 연결이 없고 [기존 DB](../../../core/database/src/main/java/com/jg/childmomentsnap/database/room/DiaryDatabase.kt)는 마이그레이션 경로가 없으면 데이터를 지울 수 있습니다. 가족 공유 버튼의 동작은 비어 있습니다. | 보호자 프로필 T2 `931cb97`은 입력·수정 화면에 참고합니다. [원본 PR 46](https://github.com/f-lab-edu/ChildMomentSnap/pull/46)은 원본에 열려 있습니다. 가족 계정·권한·사진 동기화는 새로 필요합니다. |
| T1 `64c56bb`은 AI 실패 후 복구, T4 `4795194`는 임시 저장과 DB v3 이전을 다룹니다. T4에는 T1이 들어 있습니다. | 두 브랜치의 공통 변경을 중복 적용하지 않습니다. 저장·재시도 처리를 살리고 연결 복구 때 AI 자동 전송은 빼야 합니다. 실제 AI 응답과 10초 목표는 검증되지 않았습니다. |
| T3 `bbe4fff`에는 T2와 월간 통계가 있습니다. T5 `14ff480`은 출시 최적화 작업입니다. | 월 경계와 빈 달 처리를 재사용하고 새 권한·아이별 집계로 교체합니다. 예전 테스트용 서명 빌드는 실제 배포 서명 확인과 구분합니다. |

## 구현 단위와 종료 조건

먼저 `P0`에서 데이터 보존과 권한 모델을 정합니다. 이후 `P1`과 `P2`를 나눠 진행합니다. [요구사항 R1~R4](../../PRD.md)와 [화면 S0~S9](../../screen_guide.md)를 각 단계에 연결했습니다. 기존 작업의 T 번호는 과거 검사 근거를 찾을 때 씁니다.

| 순서 · 연결 | 담당 영역과 선행 조건 | 이 단위를 마치는 근거 |
|---|---|---|
| **P0 기존 기록 보존** · R1/R3/R4 · S0 | Android 데이터·서버 설계. 기존 사용자와 아이, 일기, 사진, 초안의 소유 관계부터 확인합니다. | 기존 DB와 v3 초안 DB 사본을 올려 원문·날짜·사진·즐겨찾기·작성 시각과 건수를 대조합니다. 가족이 불명확한 글은 기기 비공개로 보존합니다. 자동 업로드와 파괴적 초기화가 없어야 합니다. |
| **P1 직접 저장과 재열기** · R1 · S0/S1/S2/S5/S6 | P0 뒤 Android 공통 테마, 작성, 피드, 사진 보관을 연결합니다. | 어제를 고르고 사진이나 글만 저장합니다. 재시작·재부팅 뒤에도 같은 날짜에서 원본을 열고 수정·삭제합니다. 저장 연타·공간 부족·사진 권한 철회·마이크 거절을 확인합니다. |
| **P2 계정과 가족 권한** · R4 · S0/S8/S9 | P0 뒤 서버의 성인 계정, 가족 구성원, 사진 보관, 초대, 탈퇴 계약과 Android 진입을 연결합니다. | 서로 다른 기기에서 관리자·보호자·읽기 전용·가족 외 계정으로 같은 일기와 사진을 확인합니다. 중복 수락, 만료, 회수, 다른 가족 접근은 거부합니다. 관리자도 남의 글을 고치지 못해야 합니다. |
| **P3 AI 일기** · R2 · S2~S5/S9 · 기존 T1/T6 | P1의 편집 상태와 P2의 인증·사용량 계약이 필요합니다. 음성 확인과 실패 복구는 서버 연결 전에 점검합니다. | 동의 전·거절·철회 후 AI 요청이 0건임을 확인합니다. 허용한 테스트 사진과 문장으로 실제 생성·검토·저장까지 측정합니다. 10초 초과 사례, 취소, 실패, 초안 신고, 한도 소진에 따른 복구를 기록합니다. |
| **P4 가족 동기화** · R1/R4 · S1/S5/S6/S8 · 기존 T2/T4 | P1과 P2 뒤 기기별 변경 대기, 동기화, 작성자 권한, 사진 삭제를 연결합니다. | 두 기기에서 중복 없는 작성·수정·삭제, 비공개 전환, 오프라인 작성 후 공개 확인, 권한 회수 뒤 대기 전송 차단을 검증합니다. 삭제된 글이나 사진이 늦은 응답으로 살아나면 중단합니다. |
| **P5 아이별 월간 앨범** · R3 · S1/S6/S7 · 기존 T3 | P0 뒤 날짜·필터·집계를 만들고 P4 뒤 여러 계정에서 확인합니다. | 연초에 지난달 앨범으로 바로 가는 동작, 월초·월말·윤일·시차·같은 날 여러 편·형제자매·0편·1편을 확인합니다. 비공개·접근 회수·개인별 숨김이 사진, 건수, 첫·최근 카드 모두에 반영돼야 합니다. |
| **P6 출시 후보** · R1~R4 · S0~S9 · 기존 T5/T7 | P1~P5 통합 뒤 Android, 서버, 운영, 개인정보 검토 담당이 같은 버전을 확인합니다. | 아래 [정식 공개 전 확인표](#release)에 실제 빌드·서버 버전, 검사 날짜와 결과를 남깁니다. 필수 경로가 꺼져 있거나 증거가 없으면 공개 보류입니다. |

## 일기와 사진을 다루는 기준

- **일기 한 편**에 변경되지 않는 식별자와 작성자, 가족, 기록일, 작성 시각, 공개 범위, 사진 한 장, 본문, 수정 버전을 둡니다. 아이 목록은 별도 연결표로 관리합니다. 전체 집계는 일기 식별자로 중복을 제거하고 기록일로 묶습니다. 같은 날은 작성 시각, 이어서 식별자로 순서를 고정합니다.
- **이전 데이터**는 추정으로 특정 아이나 새 계정에 붙이지 않습니다. 기존 사용자에게 아이 연결을 확인받고, 연결 전에도 개인 보관함에서 읽을 수 있게 합니다. 사진 선택기의 임시 접근에만 기대지 않고 앱 전용 사본을 확보합니다. 파일을 확보하지 못하면 성공으로 표시하지 않습니다. [Android 사진 선택기](https://developer.android.com/training/data-storage/shared/photopicker)
- **기기 비공개**는 앱의 가족 서버에 올리지 않습니다. [자동 백업](https://developer.android.com/identity/data/autobackup)과 기기 이전 규칙도 함께 점검합니다. AI 요청은 별개의 전송입니다. 기존 가족 일기를 비공개로 바꾸면 서버에서 본문과 사진 접근을 함께 회수합니다. 오프라인에서 수정·비공개 전환·삭제를 요청하면 서버가 반영할 때까지 ‘변경 대기’와 ‘가족에게 이전 글이 보여요’를 표시합니다. 새 글의 ‘공유 대기’와 구분합니다.
- **초대**는 대상 한 명, 역할 한 가지, 한 번 사용을 기본으로 합니다. 초대받은 사람이 수락한 뒤 관리자가 계정·역할·최신 공개 범위를 확인하고 승인해야 합니다. 개발 환경에서는 24시간 뒤 만료됩니다. 초대 승인 전에는 원본·썸네일·집계에 접근할 수 없습니다. 구성원이 나가거나 역할이 바뀌면 서버는 새 권한으로 허용하지 않는 요청을 즉시 거부합니다. 클라이언트는 재접속 때 공유 캐시와 대기 작업을 정리합니다. 이미 내려받은 사본과 오프라인 기기의 회수 한계를 알립니다.
- **재연결**은 동의 없이 AI를 재실행하지 않습니다. 대기 중인 가족 공유는 현재 구성원과 범위를 다시 확인합니다. 저장 요청에 같은 식별자를 재사용합니다. 같은 글을 두 기기에서 고치면 원본과 변경본을 보여주고 작성자가 고릅니다. 삭제를 나중에 도착한 수정이 덮지 않습니다.
- **가족에서 나가면** 본인이 공유한 글과 사진이 가족 공간에서 사라집니다. 다른 사람의 공유 글은 남습니다. 관리자는 다른 보호자에게 관리자를 넘기거나 가족 공간을 닫을 수 있습니다. 공간을 닫으면 모두의 공유 글과 사진이 사라집니다. 기기에서만 보관하던 개인 일기는 남습니다. 이미 공유한 글은 기기에도 별도 원본이 남는다고 보장하지 않습니다.

<a id="ai-cost"></a>
## AI 한도와 실제 생성 확인

무료 서비스의 월 예산을 먼저 정합니다. 가족 사진 보관·전송, 인증, 운영과 실패 요청의 비용을 빼고 남은 금액을 AI에 배정합니다. 테스트에서는 사진 크기, 음성 입력 방식과 길이, 초안 길이별로 실제 청구액과 실패율을 측정합니다.

보호자당 월 성공 횟수의 제안 상한은 `AI 월 가용액 ÷ 예상 월간 생성 이용자 수 ÷ 성공 1건의 보수적 비용`을 내림한 값입니다. 실패 비용을 1건 단가에 포함하면 월 가용액에서 다시 빼지 않습니다. 사용량이 예상보다 많을 때를 대비해 서버의 총비용 제한과 운영 경보도 둡니다. 운영비와 측정값 없이 횟수를 약속하지 않습니다. 시안의 ‘3회 남음’은 화면 예시입니다.

- 요청을 시작하면 잔여량을 임시로 잡고, 볼 수 있는 초안이 도착한 건만 한 번 차감합니다. 같은 요청에는 같은 수신 확인 번호를 쓰며, 서버에 초안 본문을 저장해 재전송하지 않습니다. 미완료·취소는 예약을 해제합니다. 매월 1일 0시 한국 시간에 새 기간을 시작합니다.
- 인증된 서버가 요청별 권한과 한도를 확인합니다. 앱에 운영용 비밀키를 넣지 않습니다. 기존 [ApiKeyProviderImpl](../../../app/src/main/java/com/jg/childmomentsnap/apps/di/ApiKeyProviderImpl.kt)은 더 이상 앱에서 실제 AI 키를 가져오지 않습니다. [Gemini 키 관리](https://ai.google.dev/gemini-api/docs/api-key)
- 기존 Gemini 사용을 그대로 확정하지 않습니다. 무료 서비스에는 개인·민감 정보를 보내지 말라는 조건이 있습니다. 성인 대상 제한, 학습 사용 여부, 처리 지역, 보관·삭제 기한, 위탁 조건을 확인한 서비스만 검토합니다. [Gemini API 약관](https://ai.google.dev/gemini-api/terms)
- 기존 10초 목표는 **부모가 초안 생성을 요청한 시각부터 편집 가능한 결과가 뜰 때까지**입니다. 실제 출시 후보에서 네트워크·기기·사진 크기·시도 수·최대값·실패를 함께 기록합니다. 10초를 넘긴 시도는 목표 미달입니다. 예시 응답의 시간으로 대체하지 않습니다.

## 어떤 데이터를 어디서 처리하나

[개인정보와 계정 삭제 #14](https://github.com/camai/ChildMomentSnap/issues/14)의 로컬 확인 내용입니다. 공개 전에는 운영 환경의 로그와 백업까지 확인해 앱 고지, 처리방침과 Play 데이터 보안 양식을 맞춥니다.

| 자료 | 현재 처리와 삭제 | 공개 전에 확인할 일 |
|---|---|---|
| 아이 별명·기기 일기·사진 | Room과 앱 전용 저장소에 보관합니다. 가족 공개를 고르지 않으면 공유 서버에 올리지 않습니다. 자동 백업과 기기 이전에서 제외했습니다. | 기기 변경·앱 삭제 전에 복구 한계를 알리는지 확인합니다. |
| 음성과 전사문 | Android 음성 인식기가 음성을 처리합니다. 기기 설정에 따라 외부 처리가 가능합니다. 앱은 원음을 저장하지 않습니다. 확인한 문장만 AI 요청에 넣습니다. | 한국어 지원 기기, 인식 서비스의 처리 지역·보관 조건, 마이크 거절 후 직접 입력을 확인합니다. |
| AI 요청 | 전송에 동의한 사람이 고른 한 장을 위치 정보 없이 JPEG로 다시 만들고 확인한 문장과 함께 보냅니다. 초안 서버의 DB에는 사진·문장·응답 본문을 적지 않습니다. | [고지 문구](../../../supabase/functions/diary-draft/policy.ts)의 제공사, 처리 국가, 보관 기간을 실제 유료 계약과 대조합니다. 앱의 가족 공개 동의와 AI 전송 동의를 구분합니다. |
| 가족 일기·사진·초대 | 가족별 권한을 서버에서 확인합니다. 공개 취소나 탈퇴가 반영되면 서버의 읽기를 막고 사진 삭제를 대기열에 넣습니다. 재가입해도 계정 간 차단은 유지됩니다. | 대기열 처리 주기와 장애 경보, 원본·축소본 삭제 시점, 백업 보관 기간과 이미 받은 사본의 한계를 정합니다. |
| 신고 | 가족 글·사용자는 신고 사유와 대상 식별자로 접수합니다. AI 제안은 사유와 요청 번호로 접수합니다. 운영자용 AI 신고 목록에는 무작위 신고 번호, 사유, 시각만 표시합니다. | 응답 담당자, 조치 사유 기록과 이의 제기, 처리 기한을 정합니다. 계정 삭제 시 AI 신고는 지워지고 가족 신고는 연결 정보가 지워진 뒤에도 남을 수 있습니다. |
| 계정 삭제 | 앱과 [웹](../../../web/account-deletion/index.html)에서 요청합니다. 서버가 접수하면 접근을 차단하고 사진과 로그인 계정을 순서대로 지웁니다. 앱의 요청은 접수를 확인한 뒤 기기에서 해당 계정의 일기와 별명도 지웁니다. | 앱에서 응답이 끊기면 30일 동안 접수만 다시 확인합니다. 기한을 넘기거나 웹으로 요청했을 때 기기 사본이 남을 수 있다는 안내, [외부 삭제 요청 주소](https://support.google.com/googleplay/android-developer/answer/13327111?hl=ko)와 문의처가 필요합니다. |

## 첫 사용과 한 달 뒤에 검증할 가설

국내 30대 초반부터 40대까지의 보호자, 형제자매 양육 가정, 읽기 전용 가족을 포함해 시험합니다. 실제 아이 자료를 요구하지 말고 [사용성 비교 웹](../../../design/research/index.html)의 예시로 진행합니다. 화면을 설명하기 전에 아래 과제를 줍니다.

| 관찰할 행동 | 실패하면 무엇을 바꿀까 |
|---|---|
| 어제 사진에 한마디를 보태 저장하고 앱을 닫았다가 다시 찾습니다. | 저장일을 헷갈리면 입력 날짜와 저장 후 복귀 위치를 고칩니다. 동의나 한도에서 멈추면 직접 쓰기를 더 가까이 둡니다. |
| ‘이 글은 지금 누가 볼까요?’, ‘나중에 초대한 가족에게는 보일까요?’에 답하고 비공개로 저장합니다. | 예상과 실제 열람자가 한 명이라도 다르면 기본 공개값과 버튼 문구를 다시 검토합니다. 의도하지 않은 실제 노출은 출시를 막습니다. |
| 두 아이가 나온 일기를 양쪽 앨범에서 찾고, 조부모 계정으로 부모가 공유한 첫 글을 엽니다. | 아이 필터와 공개 범위를 혼동하면 선택 위치와 레이블을 분리합니다. |
| 한 달 뒤 다시 보고 싶은 일을 먼저 묻습니다. [첫·최근 카드가 있는 안](../../../design/index.html#month)과 [달력만 있는 안](../../../design/index.html#calendar)을 참가자마다 순서를 바꿔 보여주고 월초 원문을 찾게 합니다. | 탐색 성공·소요 시간, 다시 본 이유와 불편했던 순간을 기록합니다. 카드가 방해된다면 달력을 먼저 배치합니다. |

시안 두 개에 같은 사진이 나오므로 두 번째로 찾을 때는 이미 위치를 알 수 있습니다. 처음 보여준 화면의 결과로 탐색 시간과 성공 여부를 비교합니다. 두 번째 화면을 본 뒤에는 어떤 쪽을 다시 쓰고 싶은지와 그 이유를 묻습니다.

이번 조사는 ‘나만 보기’를 기본값으로 씁니다. ‘가족’으로 시작하던 이전 조사 결과는 브라우저에 별도로 남아 있습니다. 두 버전의 CSV를 함께 넣으면 집계를 중단합니다.

[결과 집계 도구](../../../design/research/summarize.cjs)에 브라우저마다 마지막에 내보낸 CSV 하나씩만 넣습니다. 예를 들어 `node design/research/summarize.cjs phone1.csv phone2.csv`로 전체와 제시 순서별 결과를 봅니다. 내용이 같은 익명 응답 두 개를 구분할 수 없으면 도구가 멈춥니다. 원본에서 같은 기록을 두 번 내보냈는지 확인하세요.

테스트 결과에는 30대와 40대 각각의 참여 인원, 중단한 단계, 과제별 성공 횟수를 적습니다. [PRD의 재방문 지표](../../PRD.md)로 실제 행동을 추적할 때는 별도 동의와 수집 최소화를 검토합니다. 35일 관찰이 끝나기 전에는 재방문 효과를 단정하지 않습니다.

## 한국어 스토어 자료

[이름](../../../release/ko-KR/title.txt) · [간단한 설명](../../../release/ko-KR/short_description.txt) · [전체 설명](../../../release/ko-KR/full_description.txt) · [아이콘 512×512](../../../design/play/icon.png) · [그래픽 이미지 1024×500](../../../design/play/feature.png)

`node release/prepare.mjs --check`는 소개 문구의 길이와 그림 파일의 형식을 확인합니다. [바탕화면용 검토본](../../../README.md#설치-없이-화면을-확인하려면)에는 이 자료와 함께 앱 시안과 개인정보 안내 초안을 담았습니다.

[스토어 미리보기](https://support.google.com/googleplay/android-developer/answer/9866151?hl=ko)는 네 기능이 모두 켜진 실제 후보에서 예시 자료를 넣고 기록일 선택, 초안과 원문, 두 아이의 앨범, 가족 승인 순서로 촬영합니다. 웹 시안과 자동 검사 화면은 제출 자료에서 제외합니다. 심사자는 성인 보호자와 읽기 전용 계정으로 같은 글을 열어 봅니다. 심사용 계정과 초대 코드는 공개 저장소에 남기지 않습니다.

<a id="release"></a>
## 정식 공개 전 확인표

아래는 출시 후보에서 다시 확인할 항목입니다. PR 게시, 병합, Google Play 프로덕션 접근 승인, 실제 공개는 서로 다른 단계입니다.

| 영역 | 확인할 자료와 판단 기준 |
|---|---|
| 포크와 자동 검사(CI) | `camai/ChildMomentSnap`의 실제 PR 대상과 서버 커밋 식별자(SHA)를 확인합니다. [SonarCloud 워크플로](../../../.github/workflows/sonarcloud-analyze.yml)는 포크에서 빌드와 단위 검사를 먼저 수행합니다. 분석을 사용하려면 `SONAR_PROJECT_KEY`, `SONAR_ORGANIZATION`과 비밀값 `SONAR_TOKEN`을 포크에 설정해야 합니다. 분석 생략은 품질 검사 통과에 포함하지 않습니다. |
| 빌드와 기기 | 각 변경의 단위·마이그레이션·UI 검사와 필수 독립 리뷰·수용 검증을 마칩니다. 서명 설정이 저장소에 노출되지 않는지 점검하고, 테스트 키와 분리한 업로드 키로 Play에 제출할 Android 앱 번들(AAB)을 만듭니다. [앱 서명](https://developer.android.com/studio/publish/app-signing), [제출일 대상 API 요건](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en), [16KB 페이지 호환성](https://developer.android.com/guide/practices/page-sizes)을 확인합니다. 현재 앱 설정은 최소 API 27, 대상 API 36입니다. |
| 실제 경로 | 같은 출시 후보를 Play 테스트 경로로 설치해 신규·업데이트, 작은 화면·폴더블·큰 글씨·TalkBack·어두운 테마, 권한 거절, 기기 재시작, 두 기기 동기화, 네트워크 복구와 실제 AI를 확인합니다. 버전 코드, 빌드 해시와 서버 버전, 재현 절차, 비식별 결과를 R1~R4에 연결합니다. |
| 아동 사진과 개인정보 | 국내 성인용이라도 아이 정보 처리를 따로 검토합니다. 만 14세 미만 아동 정보 처리에 동의가 필요한 경우 법정대리인 동의와 확인 절차가 필요합니다. 앱의 ‘보호자’ 역할만으로 확인됐다고 보지 않습니다. [개인정보 보호법 제22조의2](https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1029335069)와 [국외 이전 제28조의8](https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1029332483)에 맞는 처리 근거를 검토합니다. |
| Play 데이터와 계정 | 음성 인식 서비스, 사진의 가족 서버 보관, AI 전송, 분석 SDK, 로그·백업·삭제 내역을 대조합니다. [개인정보처리방침과 앱 내 안내](https://support.google.com/googleplay/android-developer/answer/10144311?hl=en), [데이터 보안 양식](https://support.google.com/googleplay/android-developer/answer/10787469?hl=ko), [앱과 웹의 계정 삭제 요청 경로](https://support.google.com/googleplay/android-developer/answer/13327111?hl=en)를 실제 동작과 맞춥니다. [사진·동영상 권한](https://support.google.com/googleplay/android-developer/answer/16558241?hl=en)은 필요한 범위만 요청합니다. |
| 가족 글과 AI 제안 | 가족 글 게시 전에 약관을 제시하고 부적절한 글·사용자 신고, 차단, 운영자 검토와 조치를 확인합니다. AI 제안도 저장 전 앱 안에서 신고할 수 있게 합니다. [사용자 제작 콘텐츠](https://support.google.com/googleplay/android-developer/answer/9876937?hl=ko)와 [AI 생성 콘텐츠](https://support.google.com/googleplay/android-developer/answer/13985936?hl=en) 기준을 적용 화면별로 확인합니다. |
| 스토어와 운영 | 한국어 이름·설명, 실제 빌드의 캡처, 문의처, 심사용 계정과 초대 경로, [대상 연령과 콘텐츠 등급](https://support.google.com/googleplay/android-developer/answer/9867159?hl=en)을 준비합니다. Play Console 계정 유형과 생성일을 확인합니다. 2023년 11월 13일 이후 만든 해당 개인 계정은 최소 12명이 연속 14일 이상 비공개 테스트에 참여한 뒤 프로덕션 접근을 신청합니다. [Google Play 테스트 요건](https://support.google.com/googleplay/android-developer/answer/14151465?hl=ko) |
| 공개 판단 | 기록 유실·다른 가족 노출·동의 없는 전송·삭제 복구가 재현되면 공개를 중단합니다. 문제 기능을 서버에서 정지할 방법, 직접 기록 유지, 사용자 안내와 수정 빌드 배포를 미리 시험합니다. 이번 작업에 실제 게시와 배포는 포함되지 않습니다. |

출시일은 계정 요건, 서버와 AI 제공 조건, 실측 예산, 서명된 후보 빌드를 확인한 뒤 정합니다. 첫 공개 전에 네 기능 중 하나라도 막혀 있으면 해당 단계와 필요한 조치를 남깁니다.
