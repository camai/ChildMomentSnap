import { cleanup } from "./cleanup.ts";

function serverKey(): string | undefined {
  const keys = Deno.env.get("SUPABASE_SECRET_KEYS");
  if (keys) {
    try {
      const key = JSON.parse(keys)?.default;
      if (typeof key === "string" && key.startsWith("sb_secret_")) return key;
    } catch {
      return undefined;
    }
  }
  return Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
}

Deno.serve((request) =>
  cleanup(request, {
    url: Deno.env.get("SUPABASE_URL"),
    apiKey: serverKey(),
    workerSecret: Deno.env.get("FAMILY_CLEANUP_SECRET"),
  })
);
