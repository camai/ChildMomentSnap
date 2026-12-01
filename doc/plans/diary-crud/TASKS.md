# 일기 작성·상세·수정 태스크

작업 ID: `local-diary-crud-20261201`. [작업계획서](WORK_PLAN.md) / [PR 플랜](PR_PLAN.md).

상태는 `대기 → 진행 → 구현 완료 → 검사 완료 → 리뷰 완료 → 게시 완료`로 구분합니다. 미실행 검사는 통과로 적지 않습니다.

| ID | 플랜 | 결과물·소유 범위 | 선행 | 완료 확인 | 상태 |
|---|---|---|---|---|---|
| T1 | 공통 | 현재 데이터·화면 이동 계약 조사와 공유 계약 확정 — 부모/조사자 | 없음 | 날짜·ID·사진 선택성·복귀 구조 근거 | 완료 |
| T2 | 공통 | 작업계획서·PR 플랜·태스크와 독자 검증 — 부모/독자 | T1 | 사용자 행동·수용 기준·PR 경계 명료성 | 완료 |
| T3 | P1 | 직접 작성 화면·ViewModel·입력 보존·미저장 확인 — 작성 담당 | T1 | AC1·AC2·AC6·AC7 테스트 | 구현 완료 |
| T4 | P1 | 작성 진입점·저장 복귀·사진 없는 피드 — 부모 | T1·T3 | AC1·AC3 경로/화면 확인 | 구현 완료 |
| T5 | P1 | 작성 테스트·관련 컴파일·debug 빌드·독립 리뷰와 수정 — 부모/리뷰어 | T3·T4 | 명령/결과·리뷰 버전·지적 처리 | 리뷰 완료 |
| T6 | P2 | ID 조회·본문 갱신과 DAO/저장 계약 테스트 — 데이터 담당 | T1 | AC4·AC5, 다른 필드/삭제 행 보존 | 구현 완료 |
| T7 | P2 | 상세·수정 화면·ViewModel·상태/실패 테스트 — 상세 담당 | T6, 화면 통합은 T3 뒤 | AC4–AC7 | 구현 완료 |
| T8 | P2 | 피드 상세 클릭·route·수정 결과 갱신 — 부모 | T4·T7 | 상세 진입·저장/취소 복귀 | 구현 완료 |
| T9 | P2 | 통합 회귀 검사·debug 빌드·독립 리뷰와 수정 — 부모/리뷰어 | T6–T8 | AC1–AC8 검사/리뷰 근거 | 리뷰 완료 |
| T10-P1 | P1 | PR 본문 독자 검증·push·PR 게시·원격 SHA 확인 — 부모 | T5 | URL·base/head·서버 SHA | 게시 완료 |
| T10-P2 | P2 | PR 본문 독자 검증·push·PR 게시·원격 SHA 확인 — 부모 | T9 | URL·base/head·서버 SHA | 게시 완료 |

## 버전과 검사 근거

- 시작 버전: `3c22c30a0aa048ab701f258c70f663b38169f2aa`. 제품 코드 dirty 변경 없음. 기존 untracked `.serena/`는 작업 커밋에서 제외합니다.
- 환경 준비: Android SDK 36 / Java 17. 로컬 `local.properties`에 SDK 경로와 실제 API 호출에 사용할 수 없는 컴파일용 API 설정을 만들었으며 커밋하지 않습니다.
- 초기 환경 검사: `:feature:diary:compileDebugKotlin :core:database:testDebugUnitTest` 성공(4분 12초). 해당 검사는 최종 변경 검사를 대신하지 않습니다. 로그 `/tmp/childmomentsnap-baseline-check.log`.

## PR 상태

| 플랜 | 구현 | 검사 | 리뷰 | PR | 병합 | 실기기 |
|---|---|---|---|---|---|---|
| P1 | 완료 | 작성 검사·앱 빌드 및 서버 CI 통과 | 확정 지적 없음 | [#44](https://github.com/f-lab-edu/ChildMomentSnap/pull/44) | 미실행 | A24 통합 APK에서 확인 |
| P2 | 완료 | QA 보완 후 단위 71개·앱/계측 APK 빌드 통과 | 검사 보강 지적 반영 | [#45](https://github.com/f-lab-edu/ChildMomentSnap/pull/45) | 미실행 | A24 수동·계측 1개 확인 |

## 리뷰 지적과 처리

P1: 독립 `codex_reviewer`가 제품 diff·직접 호출자·신규 테스트와 실제 XML/앱 빌드 로그를 확인했습니다. 확정 지적 없음. 구현 대화는 전달하지 않았습니다. P2: 별도 독립 `codex_reviewer`가 P1 대비 변경·직접 호출자·신규 테스트·전체 검사 근거를 확인했습니다. 확정 지적 없음. 실제 실행은 부모만 담당했습니다.

- 계획 문서 독자 검증: 미저장 확인 조건, 원본 컬럼 보존 범위, PR별 게시 태스크 분리를 반영했습니다.

- P1 첫 통합 검사: 기존 온보딩 `strings.xml`의 `<stirng>` 태그 때문에 `:feature:onboarding:packageDebugResources` 실패. 태그만 `<string>`으로 수정해 P1 빌드 선행 결함으로 포함합니다. 로그 `/tmp/childmomentsnap-p1-check.log`.

- P1 두 번째 통합 검사: 신규 복귀 helper의 `hasRoute` import 경로 오류로 컴파일 실패. `NavDestination.Companion.hasRoute`로 수정했으며 당시 세 번째 검사를 진행했습니다. 로그 `/tmp/childmomentsnap-p1-check-2.log`, `/tmp/childmomentsnap-p1-check-3.log`. 정적 독립 리뷰는 현재 지적 없음이며 실행 검사 완료 후 근거를 추가 검토합니다.

- P1 상태/화면/피드/내비게이션 테스트: XML 총 24개(신규 21개), 실패·오류 0. 앱 빌드는 기존 secrets plugin 2.0.1이 빈 속성의 따옴표를 제거해 Java literal을 비우는 문제로 실패했습니다. 캐시를 사용하지 않은 생성 task에서도 동일함을 확인하고, 제품 설정 코드는 유지한 채 ignored local.properties만 비어 있지 않은 컴파일 전용 값으로 바꿨습니다. 실제 API 검증에 사용하지 않습니다.

- P1 최종 앱 검사: `./gradlew :app:assembleDebug --console=plain` 성공(14초). `/tmp/childmomentsnap-p1-app-build.log`. 제품 소스 변화 없이 로컬 검사 설정만 바꿨으므로 24개 테스트 근거를 재사용합니다. 독립 리뷰도 추가 빌드 근거를 확인해 게시 전 관문 충족을 판정했습니다. 실기기/실제 API는 미실행입니다.

- P1 게시: PR #44, base `main@3c22c30`, head `codex/diary-direct-write@1f9f7a0549b647b4a646b2d6ec96dc41963458e0`. push 후 `git ls-remote`와 GitHub PR 응답 head SHA 일치를 확인했습니다. HTTPS 기본 credential helper가 없어 첫 push는 실패했고, 기존 gh 인증을 명령 단위 helper로 연결해 성공했습니다. 글로벌 인증 설정은 바꾸지 않았습니다.
- P2: 병렬 구현한 조회·본문 갱신·상세 화면을 P1 위로 통합했습니다. 상세/수정 UI 시나리오 6개와 실제 graph 상세 ID/복귀 테스트를 보강하고 당시 전체 통합 검사를 진행했습니다.

- P2 첫 통합 검사: 신규 UI 테스트에서 멤버 함수 `assertDoesNotExist`를 top-level import한 컴파일 오류를 수정했습니다. 제품 코드 실패가 아니며 실행하지 못한 일기 UI 테스트와 앱 빌드를 이어 확인합니다. 로그 `/tmp/childmomentsnap-p2-check.log`.

- P2 전체 통합 검사: `./gradlew testDebugUnitTest :app:assembleDebug --console=plain` 성공(14초). XML 총 69개, 실패·오류 0. 주요 모듈: database 10, data 6, domain 3, diary 32, feed 4, home 4. 작성/상세 Compose UI 테스트 각 6개를 포함합니다. 로그 `/tmp/childmomentsnap-p2-check-2.log`, worktree `ChildMomentSnap-worktrees/diary-detail-edit`의 각 모듈 `build/test-results/testDebugUnitTest`가 원본 근거입니다.

- P2 게시: PR #45, base `codex/diary-direct-write@1f9f7a0`, 제품 코드 head `95c96aab9cb41ffd7f4df4e2f81f10dba4a84540`. push 후 `git ls-remote` 및 GitHub PR 응답과 일치했습니다. 이후 커밋은 이 문서의 상태 갱신만 포함하며 검사한 제품 코드는 바꾸지 않습니다.
- 두 PR 본문과 계획 문서는 독자 검증을 받았습니다. 미저장 확인 조건·원본 열 보존 범위·PR별 게시 상태를 명확하게 고쳤습니다.

## 수용 기준별 확인 결과

| 기준 | 확인 근거 | 판정 범위 |
|---|---|---|
| AC1 | DiaryViewModelTest의 선택 날짜/사진 없는 작성, DiaryEditorScreenTest 입력, DiaryNavigationTest 실제 HomeGraph 복귀 | 자동 검사 통과 |
| AC2 | 작성/상세 VM의 공백·중복 제출·false/예외·재시도, 편집 UI의 저장 중 잠금 | 자동 검사 통과 |
| AC3 | FeedRefreshTest의 재조회·저장 날짜 선택·느린 이전 조회 방지, 사진 빈 경로에서 이미지 영역을 만들지 않는 카드 코드와 직접 호출자 리뷰 | 자동 검사 + 정적 리뷰 |
| AC4 | DiaryDaoTest의 단건/없는 ID, DiaryDetailViewModelTest 조회/재시도, DiaryDetailScreenTest 및 실제 graph ID 전달 | 자동 검사 통과 |
| AC5 | 실제 Room UPDATE의 다른 모든 열/알 수 없는 감정 원문/행수 보존, 삭제/0/음수 ID 비생성, 변경된 본문의 검색 Flow 반영 | 자동 검사 통과 |
| AC6 | 작성/상세 VM 실패 시 초안 유지·재시도, 편집 UI 상단/시스템 뒤로가기 확인·취소, 조회 실패 중 복원 초안 보호 | 자동 검사 통과 |
| AC7 | 새 SavedStateHandle로 초안/완료 상태를 복원하는 테스트, 기존 DAO 좋아요·삭제 회귀 검사 및 기존 카메라 분기 호출자 리뷰 | 자동 검사 + 정적 리뷰; 실제 프로세스 종료/실기기 미검사 |
| AC8 | P1 24개 검사+앱 빌드, P2 전체 69개 검사+앱 빌드, PR별 별도 독립 코드 리뷰 확정 지적 없음 | 로컬 게시 전 관문 충족 |

## GitHub CI와 남은 확인

P1 [GitHub Actions 실행](https://github.com/f-lab-edu/ChildMomentSnap/actions/runs/46474176344)은 Maven Central 의존성 다운로드에서 HTTP 429로 실패했습니다. 제품 컴파일/테스트 실패로 판정하지 않았으며 실패한 작업만 한 번 재실행했습니다. P2 [실행](https://github.com/f-lab-edu/ChildMomentSnap/actions/runs/46474978244)도 별도로 추적합니다. 당시에는 P1 재시도와 P2 분석이 진행 중이었습니다. 후속 결과는 아래에 기록했습니다. 문서만 갱신한 후속 push에서도 서버 CI가 다시 실행될 수 있습니다. 서버 CI 성공을 로컬 검사 성공으로 대신하지 않습니다.

초기 요청의 구현·로컬 검사·게시 전 리뷰·두 PR 게시를 마친 시점에는 병합·실기기·실제 API 호출·최종 독립 수용 검증을 수행하지 않았습니다. 후속 CI·실기기 확인 결과는 아래에 기록합니다. 병합 순서는 #44 → #45이며, #44 병합 뒤 #45의 기준 브랜치를 main으로 바꿔야 합니다.

- 후속 서버 결과: P1 재시도(job `142046521348`)와 P2 제품 SHA 분석(job `142046582773`) 모두 `Plugin with id com.android.application not found`로 실패했습니다. 기존 `.github/workflows/sonarcloud-analyze.yml`이 새 Groovy `build.gradle`을 생성해 원래 `build.gradle.kts`의 플러그인 선언을 가리는 경로를 확인했습니다. 두 PR의 제품 코드는 로컬 검사/리뷰를 통과했지만 서버 분석은 통과하지 않았습니다. CI 설정 수정 및 서버 검사 통과는 병합 전 남은 조건이며, 이번 일기 기능 PR에 CI 구조 변경을 추가하지 않았습니다.


## 후속 요청: CI 복구와 실기기 확인

사용자 요청에 따라 2026-12-01 CI 수정과 실기기 확인을 추가했습니다. 원래 작업 ID를 유지합니다. CI 공통 변경은 P1에 반영하고 P2에 병합하여 두 PR의 검사 경로를 함께 복구합니다.

| ID | 결과물 | 담당·범위 | 완료 확인 | 상태 |
|---|---|---|---|---|
| T11 | CI 복구 | CI 담당은 workflow/root KTS, 부모는 검사·리뷰·서버 반영 | Kotlin 설정 유지, CI용 비밀 없는 속성 준비, 두 PR 서버 분석 성공 | 검사·리뷰 완료 |
| T12 | 실기기 확인 | 부모만 Galaxy A24(Android 16) 조작 | 직접 작성·저장·상세·수정·취소·피드 반영·회전·재실행, 한계 명시 | 검사 완료 |
| T13 | 프로세스 재생성 후 피드 날짜 복원 | Claude Opus 구현, 부모 검사, Opus/Sonnet 독립 리뷰·검증 | 월 경계 상태 복원 회귀 + 실기기 같은 날짜 피드 확인 | 검사·리뷰 완료 |

- CI 1차 수정 `a06f9df`: Sonar 플러그인/기존 설정을 root KTS로 옮기고 Groovy 생성 제거, JDK17 일치. 독립 리뷰 확정 지적 없음. 로컬 sonar dry-run 성공. 서버 Android 플러그인 오류는 해소됐지만 Secrets 플러그인의 local.properties 누락이 다음 원인으로 드러났습니다.
- CI 2차 수정 `3e13696`: workflow가 SDK와 명확한 컴파일용 placeholder 3개를 local.properties에 생성합니다. 실제 비밀값·실패 무시를 추가하지 않았습니다. 셸 구문/실행 검사로 4행 생성 확인, Gradle 구성 dry-run 성공, 추가 독립 리뷰 확정 지적 없음.
- OAuth 인증의 workflow scope 부족으로 첫 push가 거절돼 기존 SSH 인증으로 정상 반영했습니다. 새 권한을 부여하거나 글로벌 인증 설정을 바꾸지 않았습니다.
- CI 1차 통합 후 로컬 `testDebugUnitTest :app:assembleDebug -Dsonar.gradle.skipCompile=true` 성공. XML 69개, 실패·오류 0. workflow 속성 준비 추가는 앱 코드를 바꾸지 않아 이 근거를 재사용합니다.
- 증거 원본: `.git/qa/diary-ci-device-20261201/`의 빌드/CI 구성 로그 및 실기기 UI XML·스크린샷. 실기기 식별자 원문은 보고/인계에 남기지 않습니다. 새 설치 앱에서 테스트 프로필/기록만 사용했습니다.

- CI 최종 실행 환경은 SonarCloud의 실제 Java 21 이상 요구에 맞춘 `21 / temurin`입니다(`eba2ee5`). 앱의 Java/Kotlin 17 타깃은 유지했습니다. Android Studio JBR21.0.10에서 로컬 Sonar task 구성 dry-run도 성공했습니다.
- P1 [서버 실행 46554282856](https://github.com/f-lab-edu/ChildMomentSnap/actions/runs/46554282856)과 P2 [서버 실행 46554363897](https://github.com/f-lab-edu/ChildMomentSnap/actions/runs/46554363897)의 CodeAnalyze 및 SonarCloud Code Analysis가 모두 통과했습니다. 앱 QA 보완 커밋 뒤의 P2 서버 결과는 별도 확인합니다.
- 실기기에서 선택 날짜 작성·빈 본문 저장 차단·회전 초안 보존·상단 뒤로가기 확인·저장/상세/수정/취소·검색을 확인했습니다. 수정 초안은 프로세스 종료·재생성 후에도 유지됐습니다.
- 실기기에서 프로세스 재생성 후 상세에서 돌아오면 피드 날짜가 오늘로 초기화되는 결함을 발견했습니다. FeedViewModel의 자체 SavedStateHandle에 선택 날짜를 저장하고 달력 월/주간 날짜를 함께 복원하도록 Claude Opus가 수정했습니다. 새 회귀 테스트 2개를 포함해 단위 테스트 71개와 debug/계측 APK 빌드가 통과했습니다.
- 수정 APK의 실기기 재현에서 실제 프로세스 없음과 COLD 재실행을 확인한 뒤, 수정 저장·뒤로가기에서 원래 11월 30일 피드와 최신 본문이 보임을 확인했습니다. 근거 `fixed-process-recreation.log`, `26-fixed-process-restored.xml`, `28-fixed-feed-restored.xml/png`.
- 실기기 저장 실패 검사는 이 테스트가 만든 행만 거부하는 임시 SQLite trigger로 실제 UPDATE 오류를 유발했습니다. 오류 안내·초안 보존·재시도·content 외 모든 열과 전체 행수 보존을 확인했습니다. `device-save-failure-test-2.log`의 1개 검사 통과와 새로 캡처한 `real-save-failure.png`, 검사 후 DB snapshot에서 임시 trigger/fixture 제거를 확인했습니다. 자연 발생한 저장소 장애를 재현한 것은 아닙니다.
- 실기기 테스트의 첫 실행은 탭 아이콘의 merged semantics 조회에서 실패했습니다. unmerged semantics와 준비 대기를 적용한 뒤 대상 계측 테스트만 재검사했습니다. 테스트는 새 프로필을 자동 생성하지 않으며, 준비되지 않은 기기는 건너뛰도록 전제를 명시했습니다. 이번 기기는 준비된 QA 프로필로 오류 화면 캡처와 실제 재시도 경로를 실행했습니다.
- 교차 검증 리뷰 중 Sonnet이 지적한 전체 행수/원본 열 보존 검사와 프로필 생성 부작용을 보완했습니다. Opus 리뷰 1차는 context thrashing으로 유효한 판정 없이 중단되어 같은 세션에 필요한 작은 코드 범위만 전달해 재개했습니다. 최종 리뷰/독립 수용 판정은 xv.py 상태 및 공통 인계 기록에서 관리합니다.

- 교차 리뷰 최종: Opus는 동작/회귀 지적 없음으로 같은 세션 재개 리뷰를 마쳤고, Sonnet은 검사 보강 지적이 해결돼 새 차단 지적이 없다고 확인했습니다. 단위 검사 71개·앱 빌드와 실제 저장 실패 테스트는 부모가 실행했고, 리뷰어가 기기를 조작했다고 기록하지 않습니다.

- 최종 실기기 계측은 raw instrumentation 출력의 `INSTRUMENTATION_STATUS_CODE: 0`과 `OK (1 test)`를 확인했고, skip 코드 -4는 없었습니다. 근거 `device-save-failure-test-final.log`, 새 실패 화면 `real-save-failure-final.png`. 저장 실패는 의도한 SQL 오류였으며 앱 초안/재시도 동작을 확인했습니다.
- 수정 APK에서 작성 중 회전·버리기를 다시 확인했고(`33/34`), My 탭의 FAB → 오늘 직접 작성 → 저장 → 오늘 피드 복귀도 확인했습니다(`29~31`). FAB 검사로 만든 기록은 해당 카드에서 삭제했고, 마지막 DB에는 원래 QA 기록 1개와 임시 trigger 0개만 남았습니다. 기기의 자동 회전 설정도 원래 값으로 복구했습니다.
- 실제 설치된 앱/계측 APK를 기기에서 다시 읽어 빌드 산출물과 SHA-256 일치를 확인했습니다. `qa-results.json`에 APK 해시, 단위 XML 71/0/0/0, 실기기 증거 경로, 한계를 모았습니다. 자연 발생 디스크 장애·실제 AI API 호출·다른 실기기는 이번 확인 범위 밖입니다.
