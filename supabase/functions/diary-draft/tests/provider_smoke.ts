// Adult operator only, once the paid project, current rates and processing
// terms have been checked. This diagnostic never reads an app account, file
// or request. It bypasses Supabase, so budget this one request separately.
import { sanitizedJpeg } from "../jpeg.ts";
import { type ReadEnv, readPolicy, type Transport } from "../policy.ts";
import { generate, MAX_OUTPUT_TOKENS } from "../provider.ts";
import { syntheticJpeg } from "./synthetic_photo.ts";

const MODEL = "gemini-3.5-flash-lite";
const INPUT_RESERVE = 4096;
const DEADLINE_MS = 10_000;

// https://ai.google.dev/gemini-api/docs/pricing#gemini-3.5-flash-lite
// Standard, checked 2026-12-16. USD per million tokens: 0.30 input,
// 2.50 output including thinking. An estimate, not a provider billing cap.
function estimate(prompt: number, output: number) {
  return Math.ceil((3 * prompt + 25 * output) / 10);
}

function positive(value: unknown): value is number {
  return typeof value === "number" && Number.isSafeInteger(value) && value > 0;
}

export async function providerSmoke(
  args: string[],
  env: ReadEnv,
  send: Transport,
) {
  const denied = (error: string) => ({ ok: false, attempts: 0, error });
  if (
    args.length !== 3 || args[0] !== "--paid-one-call" ||
    args[1] !== "--model=" + MODEL ||
    !/^--max-micro-usd=[1-9]\d*$/.test(args[2])
  ) return denied("OPT_IN_REQUIRED");

  const cap = Number(args[2].split("=")[1]);
  const reserve = estimate(INPUT_RESERVE, MAX_OUTPUT_TOKENS);
  if (!positive(cap) || reserve > cap) return denied("INSUFFICIENT_CAP");
  const policy = await readPolicy(env).catch(() => null);
  if (!policy || policy.model !== MODEL) return denied("POLICY_REQUIRED");
  if (policy.callCost < reserve || policy.callCost > cap) {
    return denied("CHECK_RATE_AND_CAP");
  }
  const photo = sanitizedJpeg(syntheticJpeg);
  if (!photo) return denied("INVALID_FIXTURE");

  const signal = AbortSignal.timeout(DEADLINE_MS);
  const started = performance.now();
  const result = await generate(
    send,
    policy,
    photo,
    "작은 정사각형을 한 가지 색으로 칠했다.",
    signal,
  ).catch(() => null);
  const elapsed = performance.now() - started;
  const metrics = {
    attempts: 1,
    requestedModel: MODEL,
    providerMs: Math.ceil(elapsed),
    reservedMicroUsd: reserve,
  };
  const failed = (error: string) => ({ ok: false, ...metrics, error });
  if (signal.aborted || elapsed > DEADLINE_MS) return failed("TIMEOUT");
  if (!result) return failed("NO_VALID_DRAFT");
  if (!result.modelVersion) return failed("UNVERIFIED_MODEL");
  const { prompt, candidates, thoughts, total, tier } = result.usage;
  if (
    !positive(prompt) || !positive(candidates) ||
    (thoughts !== 0 && !positive(thoughts)) || !positive(total) ||
    total !== prompt + candidates + thoughts ||
    (tier !== undefined && tier !== "standard" && tier !== "unspecified")
  ) return failed("UNVERIFIED_USAGE");
  const output = candidates + thoughts;
  if (prompt > INPUT_RESERVE || output > MAX_OUTPUT_TOKENS) {
    return failed("RESERVE_EXCEEDED");
  }
  return {
    ok: true,
    ...metrics,
    modelVersion: result.modelVersion,
    promptTokens: prompt,
    outputTokens: output,
    estimatedMicroUsd: estimate(prompt, output),
  };
}

if (import.meta.main) {
  const result = await providerSmoke(
    Deno.args,
    (key) => Deno.env.get(key),
    fetch,
  );
  console.log(JSON.stringify(result));
  if (!result.ok) Deno.exitCode = result.attempts ? 1 : 2;
}
