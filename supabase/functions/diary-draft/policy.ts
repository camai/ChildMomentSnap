export type ReadEnv = (name: string) => string | undefined;
export type Transport = (url: string, init: RequestInit) => Promise<Response>;

export interface Policy {
  key: string;
  model: string;
  version: string;
  notice: string;
  monthlyLimit: number;
  callCost: number;
  budget: number;
  alert: number;
}

function positiveInteger(raw?: string): number {
  if (!raw || !/^[1-9][0-9]*$/.test(raw)) return 0;
  const n = Number(raw);
  return Number.isSafeInteger(n) ? n : 0;
}

// No default key, model, price, limit, or approval. A change to the model or
// the actual disclosure invalidates consent even if the release label is reused.
export async function readPolicy(env: ReadEnv): Promise<Policy | null> {
  if (env("AI_PAID_GEMINI_APPROVED") !== "true") return null;
  const key = env("GEMINI_API_KEY")?.trim();
  const model = env("GEMINI_MODEL")?.trim();
  const countries = env("AI_PROCESSING_COUNTRIES")?.trim();
  const details = env("AI_POLICY_NOTICE")?.trim();
  const revision = env("AI_POLICY_VERSION")?.trim();
  const monthlyLimit = positiveInteger(env("AI_MONTHLY_LIMIT"));
  const callCost = positiveInteger(env("AI_CALL_COST_MICRO_USD"));
  const budget = positiveInteger(env("AI_MONTHLY_BUDGET_MICRO_USD"));
  const alert = positiveInteger(env("AI_ALERT_MICRO_USD"));
  if (
    !key || !/^[!-~]+$/.test(key) ||
    !model || !/^gemini-[a-z0-9]+(?:[.-][a-z0-9]+)*$/.test(model) ||
    // These aliases can silently change the provider model and charge rate.
    model.endsWith("-latest") || model === "gemini-2.5-flash" ||
    model === "gemini-2.5-pro" || !countries ||
    !details ||
    !revision || !monthlyLimit || monthlyLimit > 2147483647 || !callCost ||
    !budget || !alert || alert > budget || callCost > budget
  ) return null;

  const notice = [
    "AI 초안을 만들 때 선택한 사진 한 장과 확인한 문장을 앱 서버를 거쳐 Google의 Gemini로 보내요. 유료 서비스 요금은 Moments가 부담해요.",
    "녹음 원본은 Gemini에 보내지 않아요. 사진 파일에서 촬영 위치 정보를 지워도 사진 속 얼굴과 주소, 글 속 이름은 남을 수 있어요.",
    "처리 국가 · " + countries,
    "Google은 사진과 문장, 초안을 제품 개선에 쓰지 않아요. 악용을 막고 법적 의무를 지키기 위해 55일간 보관해요. 정책 위반이 의심되면 Google 담당자가 내용을 확인할 수 있어요.",
    "동의하지 않거나 나중에 동의를 철회해도 직접 일기를 쓰고 읽을 수 있어요.",
    details,
  ].join("\n");
  const digest = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(JSON.stringify([revision, model, notice])),
  );
  const version = Array.from(
    new Uint8Array(digest),
    (n) => n.toString(16).padStart(2, "0"),
  ).join("");
  return { key, model, version, notice, monthlyLimit, callCost, budget, alert };
}
