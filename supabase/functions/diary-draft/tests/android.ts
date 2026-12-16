// Used only by supabase/tests/android_family.py, restricted to loopback by Deno.
import { createHandler } from "../handler.ts";
import type { Transport } from "../policy.ts";
import { fixturePolicy } from "./policy_fixture.ts";

const config = JSON.parse(await Deno.readTextFile(Deno.args[0]));
const api = new URL(config.API_URL);
if (
  api.protocol !== "http:" || api.hostname !== "127.0.0.1" ||
  Number(api.port) < 1024
) throw new Error("Requires isolated local stack");

const env = fixturePolicy(api, config);
const transport: Transport = async (url, init) => {
  if (new URL(url).origin === api.origin) return await fetch(url, init);
  // No transport to Google. Require the expected JPEG and confirmed statement.
  if (
    url !==
      "https://generativelanguage.googleapis.com/v1beta/models/gemini-synthetic:generateContent" ||
    typeof init.body !== "string"
  ) return new Response(null, { status: 400 });
  const parts = JSON.parse(init.body).contents[0].parts;
  if (
    parts.length !== 2 || parts[1].text !== "함께 본 바다" ||
    parts[0].inlineData.mimeType !== "image/jpeg" ||
    !parts[0].inlineData.data.startsWith("/9j/") ||
    init.body.includes("테스트 별명")
  ) return new Response(null, { status: 400 });
  return Response.json({
    candidates: [{
      finishReason: "STOP",
      content: { parts: [{ text: "바다를 같이 봤다." }] },
    }],
  });
};

Deno.serve({
  hostname: "127.0.0.1",
  port: 0,
  onListen: ({ port }) => console.log("http://127.0.0.1:" + port),
}, createHandler((key) => env[key], transport));
