import { sanitizedJpeg } from "../jpeg.ts";
import type { Transport } from "../policy.ts";
import { fixturePolicy } from "./policy_fixture.ts";
import { providerSmoke } from "./provider_smoke.ts";
import { syntheticJpeg } from "./synthetic_photo.ts";

function assert(value: unknown): asserts value {
  if (!value) throw new Error("assertion failed");
}

const model = "gemini-3.5-flash-lite";
const args = ["--paid-one-call", "--model=" + model, "--max-micro-usd=5000"];
const fake: Record<string, string> = {
  ...fixturePolicy(new URL("http://127.0.0.1"), {}),
  GEMINI_MODEL: model,
  AI_CALL_COST_MICRO_USD: "5000",
};
const usage = {
  promptTokenCount: 1094,
  candidatesTokenCount: 68,
  thoughtsTokenCount: 301,
  totalTokenCount: 1463,
};
const reply = {
  modelVersion: model + "-001",
  usageMetadata: usage,
  candidates: [{
    finishReason: "STOP",
    content: {
      role: "model",
      parts: [{ text: "테스트 초안입니다." }],
    },
  }],
};

Deno.test("no paid diagnostic without exact opt-in, rate, model and policy", async () => {
  let attempts = 0;
  const denied: Transport = () => {
    attempts++;
    throw new Error("network must stay disabled");
  };
  let reads = 0;
  for (
    const flags of [
      [],
      args.slice(1),
      args.slice(0, 2),
      [...args, "--photo=anything"],
      [args[0], "--model=gemini-other", args[2]],
      [args[0], args[1], "--max-micro-usd=3788"],
      [args[0], args[1], "--max-micro-usd=NaN"],
    ]
  ) {
    const result = await providerSmoke(flags, (name) => {
      reads++;
      return fake[name];
    }, denied);
    assert(!result.ok && result.attempts === 0);
  }
  assert(reads === 0);
  for (
    const patch of [
      { AI_PAID_GEMINI_APPROVED: "false" },
      { GEMINI_API_KEY: "" },
      { GEMINI_MODEL: "gemini-other" },
      { AI_PROCESSING_COUNTRIES: "" },
      { AI_CALL_COST_MICRO_USD: "3788" },
      { AI_CALL_COST_MICRO_USD: "5001" },
      { AI_MONTHLY_BUDGET_MICRO_USD: "3000" },
    ]
  ) {
    const env: Record<string, string | undefined> = { ...fake, ...patch };
    const result = await providerSmoke(args, (name) => env[name], denied);
    assert(!result.ok && result.attempts === 0);
  }
  const result = await providerSmoke(args, () => {
    throw new Error(fake.GEMINI_API_KEY);
  }, denied);
  assert(!result.ok && !JSON.stringify(result).includes(fake.GEMINI_API_KEY));
  assert(attempts === 0);
});

Deno.test("one fixed synthetic input, no secrets or draft in diagnostic output", async () => {
  let attempts = 0;
  const send: Transport = (url, init) => {
    attempts++;
    assert(
      url ===
        "https://generativelanguage.googleapis.com/v1beta/models/" + model +
          ":generateContent",
    );
    assert(init.method === "POST" && init.redirect === "error");
    assert(init.signal && !init.signal.aborted);
    const headers = new Headers(init.headers);
    assert(headers.get("x-goog-api-key") === fake.GEMINI_API_KEY);
    assert(!headers.has("authorization"));
    const request = JSON.parse(String(init.body));
    assert(request.generationConfig.maxOutputTokens === 1024);
    assert(request.generationConfig.candidateCount === 1);
    assert(request.contents.length === 1);
    const parts = request.contents[0].parts;
    assert(parts.length === 2 && parts[0].inlineData.mimeType === "image/jpeg");
    assert(parts[0].inlineData.data === sanitizedJpeg(syntheticJpeg));
    assert(!atob(parts[0].inlineData.data).includes("Lavc"));
    assert(parts[1].text === "작은 정사각형을 한 가지 색으로 칠했다.");
    return Promise.resolve(Response.json(reply));
  };
  const result = await providerSmoke(args, (name) => fake[name], send);
  assert(attempts === 1 && result.ok && result.attempts === 1);
  assert("estimatedMicroUsd" in result);
  assert(result.providerMs >= 0 && result.reservedMicroUsd === 3789);
  assert(result.promptTokens === 1094 && result.outputTokens === 369);
  assert(result.estimatedMicroUsd === 1251);
  assert(!/[가-힣]|\/9j\/|local-synthetic-key/.test(JSON.stringify(result)));
});

Deno.test("missing proof, nonstandard rates and failures never retry or reveal payloads", async () => {
  for (
    const response of [
      () => Response.json({ ...reply, modelVersion: undefined }),
      () => Response.json({ ...reply, modelVersion: "gemini-other" }),
      () => Response.json({ ...reply, usageMetadata: undefined }),
      () =>
        Response.json({
          ...reply,
          usageMetadata: { ...usage, totalTokenCount: 1 },
        }),
      () =>
        Response.json({
          ...reply,
          usageMetadata: { ...usage, serviceTier: "priority" },
        }),
      () =>
        Response.json({
          ...reply,
          usageMetadata: {
            ...usage,
            promptTokenCount: 5000,
            totalTokenCount: 5369,
          },
        }),
      () =>
        Response.json({
          ...reply,
          usageMetadata: {
            ...usage,
            thoughtsTokenCount: 1024,
            totalTokenCount: 2186,
          },
        }),
      () => new Response("unexpected-message", { status: 429 }),
      () => new Response("unexpected-message"),
      () => {
        throw new Error("unexpected-message");
      },
    ]
  ) {
    let attempts = 0;
    const result = await providerSmoke(args, (name) => fake[name], () => {
      attempts++;
      return Promise.resolve(response());
    });
    assert(!result.ok && result.attempts === 1 && attempts === 1);
    assert(
      !/[가-힣]|unexpected-message|local-synthetic-key/.test(
        JSON.stringify(result),
      ),
    );
  }
});
