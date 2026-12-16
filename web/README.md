# Moments 개인정보 안내와 계정 삭제

저장소의 [개인정보 처리방침](privacy/index.html)과 [계정 삭제 요청](account-deletion/index.html)은 출시 전 검토용입니다. 실제 문의처와 처리 조건을 확정한 뒤 아래 명령으로 만든 폴더만 공개합니다. 저장소의 `web/` 전체나 테스트용 설정을 올리면 안 됩니다.

## 운영자가 먼저 확인할 내용

[설정 양식](publication.example.json)을 저장소 밖으로 복사합니다. 문구는 이용자가 읽을 한국어 문장으로 작성합니다. 입력한 문구와 이메일은 누구나 볼 수 있습니다. 서버 키, 운영자 로그인 정보나 가족의 실제 기록은 넣지 마세요.

| 설정 항목 | 확인할 내용 |
|---|---|
| `baseUrl` | 앱의 `CMS_PUBLIC_SITE_URL`과 같은 HTTPS 주소. 하위 디렉터리가 있다면 경로까지 포함합니다. |
| `url`, `publishableKey` | 출시 앱의 `CMS_RELEASE_SUPABASE_URL`, `CMS_RELEASE_SUPABASE_PUBLISHABLE_KEY`와 같은 프로젝트 주소와 공개 키. 삭제 요청이 실제 가입한 계정 서버로 가는지 확인합니다. |
| `operator`, `privacyContact`, `email`, `effectiveDate`, `policyHistory` | 운영 주체, 개인정보 보호책임자와 담당 부서, 실제 수신하는 주소, 시행일(YYYY-MM-DD), 변경 공지와 이전 방침 확인 방법 |
| `processingBasis`, `childProtection` | 항목별 필수·선택 구분과 처리 근거, 거절 시 영향, 아동 정보에 필요한 보호 절차 |
| `providers`, `recipients` | Supabase, 인증 메일, 웹 호스팅, 음성 인식, 유료 Gemini, 가족 공유의 역할 구분. 수탁 업무, 제3자 제공 대상과 근거·항목·목적·기간을 확인합니다. |
| `transferRecipients`, `transferDetails`, `transferRetention`, `transferRefusal` | 업체별로 실제 국가, 수령자와 연락처, 항목, 목적, 근거, 시점과 방법, 보관 기간, 거부 절차와 영향을 적습니다. AI 전송 전 안내와 대조합니다. |
| `accountRetention`, `deletionTime`, `reportRetention`, `backupLogs` | 계정·가족·초대·차단·AI 내역, 신고·문의, 백업·로그의 보관 기간과 예외 근거. 삭제 작업의 실제 주기와 완료 시점도 확인합니다. 앱의 30일은 접수 여부를 재확인할 수 있는 기간입니다. |
| `reportHandling`, `rights`, `protection` | 신고 검토와 조치 기한, 권리 행사·위임·이의 제기, 안전조치, 자동 수집과 거부 방법, 파기 절차 |
| `reviewed` | 실제 서비스 동작, 계약, 운영 절차와 공개 문구를 담당자가 검토한 뒤에만 `true`로 바꿉니다. |

[개인정보 보호법 제30조](https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1006185717)에 따라 공개할 항목을 검토합니다. 만 14세 미만 아동의 정보를 처리하기 위해 동의가 필요한 경우 [제22조의2](https://www.law.go.kr/lsLinkCommonInfo.do?chrClsCd=010202&lsJoLnkSeq=1029335069)에 따른 법정대리인 동의와 확인 절차가 필요합니다. 현재 앱의 성인 확인과 가족 역할만으로 법정대리인 여부를 확인할 수 없습니다. 실제 이전 경로별로 [제28조의8](https://www.law.go.kr/lsLinkCommonInfo.do?lsJoLnkSeq=1029332483)에 따른 국외 이전 근거와 고지·동의 절차를 검토합니다.

## 로컬 검사와 정적 파일 생성

저장소 최상위에서 실행합니다. 브라우저 검사는 Playwright와 Chrome이 설치된 환경에서 가상 데이터로 진행하며 외부 요청을 차단합니다.

```sh
node --test web/build.test.mjs web/account-deletion/service.test.mjs
node web/check-browser.mjs
node web/build.mjs --config "$HOME/moments-publication.json" --check
node web/build.mjs --config "$HOME/moments-publication.json" --out "$HOME/moments-public-site"
```

`--check`는 필수 항목과 형식을 검사합니다. 법률 검토, 서버 연결, 이메일 수신과 실제 삭제 완료는 별도 확인이 필요합니다. `--out`은 새 폴더만 만들며 업로드하지 않습니다.

## 공개 주소에서 다시 확인할 내용

- `baseUrl` 아래에 생성한 `privacy/`, `account-deletion/`, `confirm/`을 함께 둡니다. 디렉터리는 `index.html`로 열고 `.mjs`는 JavaScript로 제공합니다. 다른 사이트가 로그인 화면을 삽입하지 못하도록 응답 헤더에서 `Content-Security-Policy: frame-ancestors 'none'`을 설정합니다.
- [Google Play 사용자 데이터 정책](https://support.google.com/googleplay/android-developer/answer/10144311?hl=en)에 맞춰 앱과 Play Console에서 같은 `privacy/`를 연결합니다. 로그인이나 지역 제한 없이 열리는지, 데이터 보안 양식과 실제 전송 항목이 일치하는지 확인합니다.
- [계정 삭제 요청 주소](https://support.google.com/googleplay/android-developer/answer/13327111?hl=ko)는 `account-deletion/`입니다. 앱 설치 없이 전용 시험 계정으로 접수하고 서버의 사진과 로그인 계정이 실제로 삭제되는지 확인합니다.
- `privacy/#reporting`과 `privacy/#contact`를 앱에서 열어 봅니다. [가족 게시물·사용자 신고와 차단](https://support.google.com/googleplay/android-developer/answer/9876937?hl=ko), [AI 제안 신고](https://support.google.com/googleplay/android-developer/answer/13985936?hl=ko)를 앱에서 각각 접수하고 운영자가 처리할 수 있는지 확인합니다.

## 가입 이메일 확인

[Supabase 가입 메일](https://supabase.com/docs/guides/auth/auth-email-templates)에는 [한국어 템플릿](../supabase/templates/confirmation.html)의 `{{ .ConfirmationURL }}`을 사용합니다. 메일 링크가 인증 서버를 거친 뒤 [돌아오는 주소](https://supabase.com/docs/guides/auth/redirect-urls)는 `CMS_PUBLIC_SITE_URL`에 `/confirm/`을 붙인 주소입니다. 사용자는 이 화면에서 탭을 닫고 앱에서 직접 로그인합니다.

확인 페이지는 응답의 성공 여부를 판정하지 않습니다. [인증 정보가 주소의 # 뒤에 붙을 수 있어](https://supabase.com/docs/guides/auth/sessions/implicit-flow) 첫 스크립트가 경로만 남기고 주소를 바꿉니다. 스크립트를 실행할 수 없으면 탭을 닫으라는 경고가 표시됩니다.

주소의 `?` 뒤 내용은 화면이 열리기 전에 서버로 전달됩니다. 호스팅과 프록시에서 이 경로의 쿼리 기록을 끄고, 응답에 `Cache-Control: no-store`와 `Referrer-Policy: no-referrer`를 적용합니다. 도중에 다른 주소로 보내거나 분석 스크립트를 넣지 마세요. HTML을 자동으로 압축·변환해 스크립트 본문을 바꾸면 보안 정책에서 실행을 차단할 수 있습니다.
