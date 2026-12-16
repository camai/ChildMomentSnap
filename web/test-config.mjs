import { readFileSync } from "node:fs";

// Synthetic data for tests only. The browser check intercepts every request.
export const example = JSON.parse(readFileSync(new URL("./publication.example.json", import.meta.url)));

export function fixture() {
  return {
    ...Object.fromEntries(Object.keys(example).map((key) => [key, "검사 문구 " + key])),
    reviewed: true,
    baseUrl: "https://site.moments.fixture/help/ko",
    url: "https://cms-web-fixture.supabase.co",
    publishableKey: "sb_publishable_not_a_real_key",
    operator: "자동 검사 전용",
    privacyContact: "검사 전용 담당자",
    email: "privacy@moments.fixture",
    effectiveDate: "2026-12-01",
  };
}
