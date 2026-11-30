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
| T10-P2 | P2 | PR 본문 독자 검증·push·PR 게시·원격 SHA 확인 — 부모 | T9 | URL·base/head·서버 SHA | 대기 |

## 버전과 검사 근거

- 시작 버전: `3c22c30a0aa048ab701f258c70f663b38169f2aa`.제품 코드 dirty 변경 없음. 기존 untracked `.serena/`는 작업 커밋에서 제외합니다.
- 환경 준비: Android SDK 36 / Java 17. 로컬 `local.properties`에 SDK 경로와 실제 API 호출에 사용할 수 없는 컴파일용 API 설정을 만들었으며 커밋하지 않습니다.
- 초기 환경 검사: `:feature:diary:compileDebugKotlin :core:database:testDebugUnitTest` 성공(4분 12초). 해당 검사는 최종 변경 검사를 대신하지 않습니다. 로그 `/tmp/childmomentsnap-baseline-check.log`.

## PR 상태

| 플랜 | 구현 | 검사 | 리뷰 | PR | 병합 | 실기기 |
|---|---|---|---|---|---|---|
| P1 | 완료 | 24개 테스트·앱 debug 빌드 통과 | 확정 지적 없음 | [#44](https://github.com/f-lab-edu/ChildMomentSnap/pull/44) | 미실행 | 미실행 |
| P2 | 완료 | 69개 테스트·앱 debug 빌드 통과 | 확정 지적 없음 | 미게시 | 미실행 | 미실행 |

## 리뷰 지적과 처리

P1: 독립 `codex_reviewer`가 제품 diff·직접 호출자·신규 테스트와 실제 XML/앱 빌드 로그를 확인했습니다. 확정 지적 없음. 구현 대화는 전달하지 않았습니다. P2: 별도 독립 `codex_reviewer`가 P1 대비 변경·직접 호출자·신규 테스트·전체 검사 근거를 확인했습니다. 확정 지적 없음. 실제 실행은 부모만 담당했습니다.

- 계획 문서 독자 검증: 미저장 확인 조건, 원본 컬럼 보존 범위, PR별 게시 태스크 분리를 반영했습니다.

- P1 첫 통합 검사: 기존 온보딩 `strings.xml`의 `<stirng>` 태그 때문에 `:feature:onboarding:packageDebugResources` 실패. 태그만 `<string>`으로 수정해 P1 빌드 선행 결함으로 포함합니다. 로그 `/tmp/childmomentsnap-p1-check.log`.

- P1 두 번째 통합 검사: 신규 복귀 helper의 `hasRoute` import 경로 오류로 컴파일 실패. `NavDestination.Companion.hasRoute`로 수정했으며 세 번째 검사를 진행합니다. 로그 `/tmp/childmomentsnap-p1-check-2.log`, `/tmp/childmomentsnap-p1-check-3.log`. 정적 독립 리뷰는 현재 지적 없음이며 실행 검사 완료 후 근거를 추가 검토합니다.

- P1 상태/화면/피드/내비게이션 테스트: XML 총 24개(신규 21개), 실패·오류 0. 앱 빌드는 기존 secrets plugin 2.0.1이 빈 속성의 따옴표를 제거해 Java literal을 비우는 문제로 실패했습니다. 캐시를 사용하지 않은 생성 task에서도 동일함을 확인하고, 제품 설정 코드는 유지한 채 ignored local.properties만 비어 있지 않은 컴파일 전용 값으로 바꿨습니다. 실제 API 검증에 사용하지 않습니다.

- P1 최종 앱 검사: `./gradlew :app:assembleDebug --console=plain` 성공(14초). `/tmp/childmomentsnap-p1-app-build.log`. 제품 소스 변화 없이 로컬 검사 설정만 바꿨으므로 24개 테스트 근거를 재사용합니다. 독립 리뷰도 추가 빌드 근거를 확인해 게시 전 관문 충족을 판정했습니다. 실기기/실제 API는 미실행입니다.

- P1 게시: PR #44, base `main@3c22c30`, head `codex/diary-direct-write@1f9f7a0549b647b4a646b2d6ec96dc41963458e0`. push 후 `git ls-remote`와 GitHub PR 응답 head SHA 일치를 확인했습니다. HTTPS 기본 credential helper가 없어 첫 push는 실패했고, 기존 gh 인증을 명령 단위 helper로 연결해 성공했습니다. 글로벌 인증 설정은 바꾸지 않았습니다.
- P2: 병렬 구현한 조회·본문 갱신·상세 화면을 P1 위로 통합했습니다. 상세/수정 UI 시나리오 6개와 실제 graph 상세 ID/복귀 테스트를 보강하고 전체 통합 검사를 진행합니다.

- P2 첫 통합 검사: 신규 UI 테스트에서 멤버 함수 `assertDoesNotExist`를 top-level import한 컴파일 오류를 수정했습니다. 제품 코드 실패가 아니며 실행하지 못한 일기 UI 테스트와 앱 빌드를 이어 확인합니다. 로그 `/tmp/childmomentsnap-p2-check.log`.

- P2 전체 통합 검사: `./gradlew testDebugUnitTest :app:assembleDebug --console=plain` 성공(14초). XML 총 69개, 실패·오류 0. 주요 모듈: database 10, data 6, domain 3, diary 32, feed 4, home 4. 작성/상세 Compose UI 테스트 각 6개를 포함합니다. 로그 `/tmp/childmomentsnap-p2-check-2.log`, worktree `ChildMomentSnap-worktrees/diary-detail-edit`의 각 모듈 `build/test-results/testDebugUnitTest`가 원본 근거입니다.
