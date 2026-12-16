// Synthetic values for tests which intercept the vendor request.
export function fixturePolicy(
  api: URL,
  settings: Record<string, string>,
): Record<string, string> {
  return {
    SUPABASE_URL: api.origin,
    SUPABASE_PUBLISHABLE_KEYS: JSON.stringify({
      default: settings.PUBLISHABLE_KEY,
    }),
    SUPABASE_SECRET_KEYS: JSON.stringify({ default: settings.SECRET_KEY }),
    AI_PAID_GEMINI_APPROVED: "true",
    GEMINI_API_KEY: "local-synthetic-key",
    GEMINI_MODEL: "gemini-synthetic",
    AI_PROCESSING_COUNTRIES: "테스트 국가",
    AI_POLICY_NOTICE: "테스트용 처리 조건",
    AI_POLICY_VERSION: "local-1",
    AI_MONTHLY_LIMIT: "1",
    AI_CALL_COST_MICRO_USD: "1",
    AI_MONTHLY_BUDGET_MICRO_USD: "100000",
    AI_ALERT_MICRO_USD: "80000",
  };
}
