// OWNER: server-ai. Port of app/src/test/kotlin/.../eval/ReadingEvalTest.kt (M0.4).
//
// Runs the server's real read task (read_v1 prompt, read schema, 12000 max_tokens, Haiku 5.5) on
// test photos with the REAL Claude API, and writes one result file per photo in the format of
// `scoring/score.py`.
//
// MANUAL ONLY. It costs money (about $0.001 per photo). It does nothing without ANTHROPIC_API_KEY,
// and no test or CI step runs it.
//
//   ANTHROPIC_API_KEY=sk-ant-... EVAL_EFFORT=low npm run eval:reading
//   python3 -I ~/MyApps/active/homework-checker-test/scoring/score.py \
//     --labels ~/MyApps/active/homework-checker-test/dataset/labels.json \
//     --results ~/MyApps/active/homework-checker-test/results/server-v1-low --name "server v1 low"
//
// Env: EVAL_IMAGES (a folder, default the dataset folder), EVAL_OUT (default results/server-v1-<effort>),
// EVAL_GRADE (default 4), EVAL_EFFORT (default low; the Worker always uses low),
// ANTHROPIC_BASE_URL (optional, for the mock server).
//
// Differences from the Worker: images are sent as base64 (the Worker sends signed URLs), and there
// is no taskId, budget or ai_calls row. Prompt, schema, max_tokens, model and answer handling are
// the same code (src/worker/ai/*).
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import os from "node:os";
import path from "node:path";
import type { ReadResult } from "../src/shared/api";
import { anthropicFor, buildParams, callStructured } from "../src/worker/ai/client";
import type { ClaudeOutcome, Effort } from "../src/worker/ai/client";
import { costMicroUsd, HAIKU_5_5 } from "../src/worker/ai/cost";
import { englishFocusOf, SYSTEM_PROMPT } from "../src/worker/ai/prompts";
import type { PromptName } from "../src/worker/ai/prompts";
import { READ_TASK } from "../src/worker/ai/task-defs";

const EFFORTS: readonly Effort[] = ["low", "medium", "high", "xhigh", "max"];

// Same limits as ImagePreparer.kt: Claude resizes anything bigger, so we send at most this.
const MAX_EDGE = 2576;
const MAX_VISUAL_TOKENS = 4784;
const CELL_PX = 28;
const JPEG_QUALITY = 85;

const promptsDir = path.resolve(import.meta.dirname, "../src/worker/ai/prompts");
const loadPrompt = (name: PromptName) => readFileSync(path.join(promptsDir, `${name}.md`), "utf8");

async function main() {
  const key = process.env.ANTHROPIC_API_KEY?.trim();
  if (!key) {
    console.log("ANTHROPIC_API_KEY is not set: nothing to do. This eval calls the real Claude API (costs money).");
    return;
  }
  const effort = (process.env.EVAL_EFFORT ?? "low").toLowerCase() as Effort;
  if (!EFFORTS.includes(effort)) throw new Error(`EVAL_EFFORT must be one of ${EFFORTS.join(", ")}`);
  const testRoot = path.join(os.homedir(), "MyApps/active/homework-checker-test");
  const imageDir = process.env.EVAL_IMAGES ?? path.join(testRoot, "dataset");
  const outDir = process.env.EVAL_OUT ?? path.join(testRoot, `results/server-v1-${effort}`);
  const grade = Number.parseInt(process.env.EVAL_GRADE ?? "4", 10);
  mkdirSync(outDir, { recursive: true });

  const client = anthropicFor({ env: { ANTHROPIC_API_KEY: key, ANTHROPIC_BASE_URL: process.env.ANTHROPIC_BASE_URL } });
  const system = loadPrompt(SYSTEM_PROMPT);
  const template = loadPrompt(READ_TASK.prompt);
  const files = readdirSync(imageDir)
    .filter((name) => /\.(jpe?g|png)$/i.test(name))
    .sort();
  const tmp = mkdtempSync(path.join(os.tmpdir(), "reading-eval-"));

  let calls = 0;
  let totalCost = 0;
  let totalOutput = 0;
  try {
    for (const name of files) {
      const source = prepare(path.join(imageDir, name), tmp);
      // One answer photo, no task photo: the same as ReadingEvalTest.
      // read_v1 does not use the context; it is passed because every TaskDef.text takes it.
      const ctx = { englishFocus: englishFocusOf(process.env.ENGLISH_FOCUS) };
      const text = READ_TASK.text(template, { taskId: "eval", taskPhotoIds: [], answerPhotoIds: [name], grade }, ctx);
      const params = buildParams({
        system,
        images: [source],
        text,
        schema: READ_TASK.schema,
        maxTokens: READ_TASK.maxTokens,
        effort,
      });
      const started = Date.now();
      const outcome = await callStructured(client, params, READ_TASK.result);
      const ms = Date.now() - started;
      writeFileSync(path.join(outDir, `${path.parse(name).name}.txt`), toScoreFormat(outcome));
      const cost = costMicroUsd(HAIKU_5_5, outcome.inputTokens, outcome.outputTokens);
      calls++;
      totalCost += cost;
      totalOutput += outcome.outputTokens;
      console.log(`${name}: ${outcome.ok ? "Ok" : outcome.code}, in ${outcome.inputTokens}, out ${outcome.outputTokens}, ${ms} ms`);
    }
  } finally {
    rmSync(tmp, { recursive: true, force: true });
  }
  console.log(`TOTAL ${calls} calls, cost ${totalCost} micro-USD, output tokens ${totalOutput}`);
}

/** "CHỮ:" = everything the child wrote (answer lines; the passage too, for plain text photos). */
function toScoreFormat(outcome: ClaudeOutcome<ReadResult>): string {
  if (!outcome.ok) return `CHỮ:\n\nCHỖ KHÔNG CHẮC:\n- lỗi: ${outcome.code}\n`;
  const read = outcome.result;
  const lines: string[] = [];
  if (read.passageText.trim() !== "") lines.push(read.passageText);
  for (const q of read.questions) lines.push(...q.answerLines);
  const unsure = read.questions.flatMap((q) => q.unsure);
  return (
    "CHỮ:\n" +
    lines.join("\n") +
    "\n\nCHỖ KHÔNG CHẮC:\n" +
    (unsure.length === 0 ? "- không có" : unsure.map((u) => `- ${u}`).join("\n")) +
    "\n"
  );
}

/**
 * Same size rule as ImagePreparer (ImageMath.targetSize), JPEG quality 85, no EXIF rotation.
 * Uses macOS `sips` (no npm dependency). Without sips the file is sent as it is.
 */
function prepare(file: string, tmp: string) {
  try {
    const info = execFileSync("sips", ["-g", "pixelWidth", "-g", "pixelHeight", file], { encoding: "utf8" });
    const w = Number(/pixelWidth: (\d+)/.exec(info)?.[1]);
    const h = Number(/pixelHeight: (\d+)/.exec(info)?.[1]);
    const [tw, th] = targetSize(w, h);
    const out = path.join(tmp, `${path.parse(file).name}.jpg`);
    execFileSync("sips", ["-s", "format", "jpeg", "-s", "formatOptions", String(JPEG_QUALITY), "-z", String(th), String(tw), file, "--out", out], {
      stdio: "ignore",
    });
    return { type: "base64" as const, media_type: "image/jpeg" as const, data: readFileSync(out).toString("base64") };
  } catch {
    console.warn(`${path.basename(file)}: sips failed, sending the original file`);
    const mediaType = /\.png$/i.test(file) ? ("image/png" as const) : ("image/jpeg" as const);
    return { type: "base64" as const, media_type: mediaType, data: readFileSync(file).toString("base64") };
  }
}

/** Port of ImageMath.targetSize: the biggest size with long edge ≤ MAX_EDGE and ≤ MAX_VISUAL_TOKENS. */
function targetSize(w: number, h: number): [number, number] {
  if (!(w > 0 && h > 0)) throw new Error(`Image size must be positive, got ${w}x${h}`);
  const long = Math.max(w, h);
  const short = Math.min(w, h);
  let outLong = 1;
  for (let candidate = Math.min(long, MAX_EDGE); candidate >= 1; candidate--) {
    if (visualTokens(candidate, shortEdgeFor(candidate, long, short)) <= MAX_VISUAL_TOKENS) {
      outLong = candidate;
      break;
    }
  }
  const outShort = shortEdgeFor(outLong, long, short);
  return w >= h ? [outLong, outShort] : [outShort, outLong];
}

function visualTokens(w: number, h: number): number {
  return Math.ceil(w / CELL_PX) * Math.ceil(h / CELL_PX);
}

/** The short edge that keeps the aspect ratio for this long edge, rounded to the nearest px. */
function shortEdgeFor(longEdge: number, originalLong: number, originalShort: number): number {
  return Math.max(1, Math.floor((longEdge * originalShort + Math.floor(originalLong / 2)) / originalLong));
}

main().catch((err: unknown) => {
  console.error("reading-eval failed:", err instanceof Error ? err.name : typeof err);
  process.exitCode = 1;
});
