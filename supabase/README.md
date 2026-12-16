# 가족 공유와 AI 초안의 로컬 검사

**Supabase 프로젝트를 만들지 않아도 개인 일기와 월간 앨범을 쓸 수 있습니다.** 여러 휴대폰에서 가족 일기를 공유하거나 보호자마다 AI 초안 횟수를 집계하려면 서버가 필요합니다. 이 안내대로 실행하면 내 컴퓨터가 임시 서버가 됩니다. 이 저장소에는 Supabase 인증, PostgreSQL 권한 검사, 비공개 사진 저장소와 두 서버 함수가 있습니다.

## 1. 전용 로컬 환경 시작

아래 명령은 저장소 최상위 폴더의 같은 터미널에서 실행합니다. macOS의 Supabase CLI 3.6.0과 PostgreSQL 17에서 확인했습니다. CLI의 `stack` 명령은 실험 기능이어서 버전에 따라 달라질 수 있습니다. [로컬 개발](https://supabase.com/docs/guides/local-development)과 [프로젝트 설정](https://supabase.com/docs/guides/local-development/cli/config)을 참고하세요.

명령을 찾을 수 없다면 Node.js와 npm이 있는 환경에서 아래처럼 이 검사에 사용할 CLI를 임시 폴더에 준비할 수 있습니다.

```sh
tools_dir=$(mktemp -d)
npm install --prefix "$tools_dir" --no-save --no-package-lock supabase@3.6.0 deno@2.9.9
export PATH="$tools_dir/node_modules/.bin:$PATH"
```

이제 아래 명령으로 전용 서버를 띄웁니다.

```sh
umask 077
export SUPABASE_EXPERIMENTAL_STACK_ENABLED=1
export SUPABASE_STACK="moments-dev-$(date +%s)"
status_file=$(mktemp)
supabase config validate
supabase stack start --stack "$SUPABASE_STACK" --runtime native \
  -x realtime,studio,analytics,pooler --eager > /dev/null
supabase stack status --stack "$SUPABASE_STACK" --env > "$status_file"
supabase test db --stack "$SUPABASE_STACK" supabase/tests/database/*.sql
```

시작하면 [데이터베이스 변경](migrations) 11개가 순서대로 적용됩니다. 상태 파일은 로컬 비밀키도 들어 있는 임시 JSON입니다. 내용을 공유하거나 Git에 추가하지 마세요. 인증, 사진 저장소, 메일함(Mailpit)과 서버 함수까지 실행합니다. 이 구성에서 메일은 로컬 메일함에만 도착하고 유료 AI 호출은 꺼져 있습니다.

## 2. 임시 계정으로 검사

Python 3와 Deno 2가 필요합니다. Android 검사도 로컬 함수 실행에 `deno`를 사용하므로 같은 셸에서 실행할 수 있어야 합니다. Android 빌드에는 [JDK와 SDK](../README.md#서버-없이-시작하기)도 필요합니다.

아래 검사는 로컬 주소 `127.0.0.1`만 허용합니다. **방금 만든 빈 테스트 환경에서만** 실행하세요. 임시 계정과 가상 사진을 만들고 지웁니다. Android 검사는 Robolectric으로 서로 다른 앱 저장소를 만들고 실제 통신 코드를 호출합니다. 이때 기기에 앱을 설치하지 않습니다.

```sh
python3 supabase/tests/confirm_email.py --isolated-disposable "$status_file"
python3 supabase/tests/family_http.py "$status_file"
python3 supabase/tests/android_family.py --isolated-disposable "$status_file"
deno run --no-prompt --no-lock --allow-read="$status_file" --allow-net=127.0.0.1 \
  supabase/tests/cleanup_local.ts --isolated-disposable "$status_file"
deno test --no-lock supabase/functions
deno run --no-prompt --no-lock --allow-read="$status_file" --allow-net=127.0.0.1 \
  supabase/functions/diary-draft/tests/local.ts "$status_file"
```

[가입 확인 검사](tests/confirm_email.py)는 인증 전 로그인이 막히는지, 한국어 메일의 링크가 테스트 서버와 확인 페이지를 가리키는지 봅니다. 링크를 확인한 다음 로그인하고, 성인 프로필을 등록하기 전에는 AI를 이용할 수 없는지도 확인합니다. 검사에서 만든 사용자와 메시지는 끝나면 지웁니다.

Android 검사는 앱의 통신 코드로 초대와 역할, 사진, 오프라인 저장, 공유 취소, AI 횟수 차감과 삭제를 확인합니다. 보호자 둘과 읽기 전용 가족 한 명이 같은 네 편을 읽고 첫째 두 편과 둘째 세 편의 첫 글과 최근 글을 대조합니다. 두 아이가 함께 나온 일기는 전체에서 한 번만 셉니다.

마지막 명령은 일반 계정으로는 AI 신고 목록을 읽거나 처리할 수 없는지도 확인합니다. AI 응답은 Android 검사와 마지막 명령에서 모두 예시 문장으로 대체합니다. 실제 업체 호출과 청구액, 생성 시간은 별도 확인이 필요합니다.

승인 대기 중에는 신청자와 관리자가 같은 초대를 확인할 수 있도록 초대 ID의 앞 8자리를 표시합니다. 이 표시는 초대 코드나 인증 수단으로 쓸 수 없습니다. 관리자가 구성원을 제외하면 그 계정만 권한 회수 안내를 받습니다. 새 초대를 수락하거나 가족을 만들면 안내를 해제합니다. [초대 만료·취소·권한 회수 검사](tests/database/access_revocation.sql)에서 이 순서를 확인합니다.

## 3. 앱에서 연결할 값

**개발용 앱은 아래 두 값으로 인증과 가족 공유를 이용합니다.** 서버 함수가 떠 있어도 AI 계약·고지·한도를 설정하지 않으면 초안 생성은 꺼져 있습니다. 자동 검사에서 쓰는 예시 응답은 검사가 끝나면 종료됩니다.

1. 자동 검사가 끝나면 다음 명령으로 앱 설정 두 줄과 로컬 메일함 주소만 확인합니다. 상태 파일 전체를 출력하지 마세요.

```sh
python3 - "$status_file" <<'PY'
import json, re, sys
from pathlib import Path
s = json.loads(Path(sys.argv[1]).read_text())
port = re.fullmatch(r"http://127\.0\.0\.1:(\d+)", s["API_URL"].rstrip("/"))
mail = s["MAILPIT_URL"].rstrip("/")
key = s["PUBLISHABLE_KEY"]
if not (port and re.fullmatch(r"http://127\.0\.0\.1:\d+", mail)
        and re.fullmatch(r"sb_publishable_[a-zA-Z0-9_-]+", key)):
    raise SystemExit("로컬 서버 주소와 공개 키 형식을 확인하세요.")
print("SUPABASE_URL=http://10.0.2.2:" + port[1])
print("SUPABASE_PUBLISHABLE_KEY=" + key)
print("테스트 메일함", mail)
PY
```

2. 첫 두 줄을 저장소 최상위의 `local.properties`에 넣고 기존 `sdk.dir`은 유지합니다. 앱을 다시 빌드한 뒤 Android 에뮬레이터에서 실행합니다. `10.0.2.2`는 에뮬레이터가 개발 컴퓨터에 연결할 때 쓰는 주소입니다. 실물 휴대폰에서 시험하려면 별도의 HTTPS 개발 서버가 필요합니다.
3. 다른 터미널에서 저장소 폴더로 이동해 `python3 -m http.server 3000 --bind 127.0.0.1 --directory web 2>/dev/null`을 실행합니다. 메일의 가입 확인 링크를 열고 나면 이 컴퓨터의 `/confirm/` 화면이 열립니다.
4. 앱의 ‘가족’ 탭에서 ‘새 계정 만들기’를 누르고 시험 전용 이메일과 비밀번호를 넣어 ‘가입하기’를 누릅니다. 개발 컴퓨터에서 위에 출력한 테스트 메일함 주소를 열고 확인 링크를 누릅니다. 앱으로 돌아와 ‘기존 계정으로 로그인’을 선택해 로그인합니다. 가족에게 보일 이름을 입력하고 성인 여부와 가족 글 공유 약관을 확인한 뒤 ‘표시 이름 등록’을 누릅니다.
5. 확인 화면을 닫은 뒤 두 번째 터미널에서 Ctrl+C로 웹 서버를 끕니다. 첫 터미널의 가족 서버는 아래 종료 명령을 실행할 때까지 남습니다.

파일을 바꾸지 않고 빌드할 때는 첫 두 줄의 값을 각각 `CMS_DEBUG_SUPABASE_URL`, `CMS_DEBUG_SUPABASE_PUBLISHABLE_KEY` 환경변수로 지정합니다. 같은 터미널에서 Gradle을 실행하면 Debug에서만 위 두 값을 대신합니다. HTTP는 개발용 로컬 주소에만 허용합니다.

**Release에서는** [서명 빌드 도구](../release/bundle.mjs)가 검토한 공개용 웹 설정을 읽어 `CMS_RELEASE_SUPABASE_URL`, `CMS_RELEASE_SUPABASE_PUBLISHABLE_KEY`, `CMS_PUBLIC_SITE_URL`을 지정합니다. 도구를 사용하면 이 세 값을 따로 입력할 필요가 없습니다. Gradle에서 직접 업로드 서명을 요청할 때만 세 환경변수를 모두 지정합니다. 앱이나 웹에 서버 비밀키와 AI 키를 넣지 마세요. [가족 접근 정책](https://supabase.com/docs/guides/database/postgres/row-level-security)과 [사진 권한](https://supabase.com/docs/guides/storage/security/access-control)은 서버에서 확인합니다.

[계정 삭제 화면](../web/account-deletion/index.html)은 설정이 없으면 로그인 정보를 받지 않습니다. 개발용 사본의 `config.mjs`에 브라우저에서 접근할 서버 주소와 공개키를 넣고, 그 폴더에서 `python3 -m http.server 4173 --bind 127.0.0.1`을 실행해 확인합니다. 로컬 주소는 공개용 삭제 요청 URL로 쓸 수 없습니다.

검사를 시작한 터미널에 서버 이름과 임시 파일 위치가 남아 있습니다. 검사가 끝나면 그 터미널에서 다음 명령으로 종료합니다.

```sh
supabase stack stop --stack "$SUPABASE_STACK"
rm -f "$status_file"
```

## 4. 운영 연결 전에 정할 사항

- **가입 메일**은 프로젝트별로 설정합니다. 로컬 [인증 설정](config.toml)의 주소는 `http://127.0.0.1:3000/confirm/`입니다. 로컬 브라우저에서 안내까지 보려면 `python3 -m http.server 3000 --bind 127.0.0.1 --directory web 2>/dev/null`을 실행합니다. 운영 프로젝트에서는 이메일 인증을 켜고 Auth의 Site URL을 공개 사이트의 `/confirm/`으로 지정합니다. 하위 폴더가 있으면 해당 경로도 포함합니다. [한국어 메일](templates/confirmation.html)의 링크와 [확인 페이지](../web/confirm/index.html), 발신 도메인과 실제 메일 수신을 확인합니다. [리디렉션 주소 설정](https://supabase.com/docs/guides/auth/redirect-urls)과 [SMTP 설정](https://supabase.com/docs/guides/auth/auth-smtp)을 참고합니다.

- **가족 공유**에서 관리자 승인을 받기 전에는 가족 일기와 아이 정보를 읽을 수 없습니다. 사진은 비공개 버킷에 넣고 사용자의 인증으로만 내려받습니다. 공유 취소·탈퇴 때 읽기 권한을 먼저 막습니다.
- **삭제 처리**는 [family-cleanup](functions/family-cleanup)에서 사진을 먼저 지우고 해당 계정을 지웁니다. 서버에서만 [별도 비밀값](https://supabase.com/docs/guides/functions/secrets) `FAMILY_CLEANUP_SECRET`을 설정합니다. 32자 이상의 무작위 값이어야 합니다. [함수 인증 방식](https://supabase.com/docs/guides/functions/auth)에 따라 이 함수만 플랫폼의 사용자 토큰 검사를 끄고 함수 안에서 전용 호출자를 확인합니다. 운영 호출 주기와 실패 경보, 처리 기한은 미정입니다. 함수를 배포하는 것만으로 대기열이 비워지지 않습니다.
- **앱에서 요청한 삭제**는 [접수 확인용 함수](migrations/20261216000800_account_receipts.sql)를 거칩니다. 확인 번호의 해시와 접수 시각만 따로 저장합니다. 응답을 받지 못한 기기는 30일 안에 접수 결과만 다시 조회합니다. 접수가 확인되면 해당 계정의 기기 기록을 지웁니다. 기한 안에 접수를 확인하지 못하면 기기 기록을 자동으로 지우지 않습니다. 서버는 만료된 해시를 다음 계정 정리 때 삭제합니다. 웹에서 한 요청으로는 기기 기록을 지우지 않습니다.
- **AI 초안**은 [diary-draft](functions/diary-draft)에서 사용자 인증과 동의를 확인합니다. 서버 설정이 빠지면 생성 요청을 받지 않습니다. 일반 공개 전에 유료 API 계약, 아동 정보 처리 근거, 국가·보관 기간과 실제 요금을 검토해야 합니다. [Google 유료 서비스 약관](https://ai.google.dev/gemini-api/terms)과 [악용 방지 보관 안내](https://ai.google.dev/gemini-api/docs/usage-policies)를 실제 계약과 대조합니다.
- **신고 처리**는 서버 전용 역할에서만 호출합니다. 가족 신고는 `family_pending_reports`로 조회하고 `family_reviewed`로 마칩니다. AI 신고는 [`ai_pending_reports`와 `ai_reviewed`](migrations/20261216000900_ai_review.sql)를 사용합니다. 신고 번호와 사유, 시각을 확인한 뒤 처리한 번호만 완료로 표시합니다. 담당자 배정과 조치 기준은 남아 있습니다.
- **AI 설정**은 [policy.ts](functions/diary-draft/policy.ts)를 기준으로 관리합니다. 모델이나 고지가 바뀌면 동의를 다시 받습니다.

| 서버에서만 읽는 설정 | 결정할 값 |
|---|---|
| `GEMINI_API_KEY`, `GEMINI_MODEL`, `AI_PAID_GEMINI_APPROVED` | 검토를 마친 유료 프로젝트의 키와 모델. 승인된 경우에만 마지막 값을 `true`로 설정 |
| `AI_PROCESSING_COUNTRIES`, `AI_POLICY_NOTICE`, `AI_POLICY_VERSION` | 처리 국가와 추가 안내, 고지 버전 |
| `AI_MONTHLY_LIMIT` | 보호자당 한국 시간 기준 월 한도. 앱은 응답의 `monthlyLimit`과 잔여 횟수를 표시합니다. 이전 응답에 한도가 없으면 잔여 횟수만 표시합니다. |
| `AI_CALL_COST_MICRO_USD`, `AI_MONTHLY_BUDGET_MICRO_USD`, `AI_ALERT_MICRO_USD` | 호출당 보수적 비용, 총 월 예산, 경보 기준. 단위는 100만분의 1 미국 달러 |

앱이 초안을 받았다고 확인하면 해당 월의 사용량을 한 번 올립니다. 앱이 확인을 보내지 않으면 120초 후 예약이 풀립니다. 변조된 앱이 확인을 생략하면 개인별 성공 횟수로는 호출을 모두 제한할 수 없습니다. 서버는 생성 시도 비용도 별도로 합산합니다. 실제 과금 대조와 운영 경보는 [출시 전 확인표](../doc/plans/play-v1/TASKS.md#release)에 남겨 둡니다.

### 실제 모델을 한 번 확인할 때

[공급자 연결 검사](functions/diary-draft/tests/provider_smoke.ts)는 기본으로 외부 요청을 보내지 않습니다. 유료 계약과 처리 국가, 현재 [요금](https://ai.google.dev/gemini-api/docs/pricing), 이번 한 건의 지출 한도를 승인받은 경우에만 실행합니다. 실제 가족 사진이나 계정 대신 합성 이미지와 정해진 한 문장을 씁니다. 이 호출은 가족별 사용량 집계를 거치지 않습니다. 키는 서버의 비밀 저장소에서만 주입하세요.

아래 5,000은 예시 상한인 미화 0.005달러를 100만분의 1달러 단위로 적은 값입니다. 실행 전 계산한 예상액과 서버의 건당 예산이 상한 이내여야 요청합니다. 공급자 청구액을 강제로 제한하는 장치는 아닙니다. 실제 지출은 공급자 사용 명세와 대조합니다.

```sh
deno run --no-prompt --no-lock \
  --allow-env=GEMINI_API_KEY,GEMINI_MODEL,AI_PAID_GEMINI_APPROVED,AI_PROCESSING_COUNTRIES,AI_POLICY_NOTICE,AI_POLICY_VERSION,AI_MONTHLY_LIMIT,AI_CALL_COST_MICRO_USD,AI_MONTHLY_BUDGET_MICRO_USD,AI_ALERT_MICRO_USD \
  --allow-net=generativelanguage.googleapis.com \
  supabase/functions/diary-draft/tests/provider_smoke.ts \
  --paid-one-call --model=gemini-3.5-flash-lite --max-micro-usd=5000
```
