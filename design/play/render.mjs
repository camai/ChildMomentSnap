// Run with Node, Playwright, pngjs, Chrome and a Korean system font.
// node design/play/render.mjs [--check]
// https://support.google.com/googleplay/android-developer/answer/9866151?hl=ko
// https://developer.android.com/distribute/google-play/resources/icon-design-specifications?hl=ko
import assert from "node:assert/strict";
import { readFileSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const { chromium } = require("playwright");
const { PNG } = require("pngjs");
const file = name => new URL(name, import.meta.url);
const check = process.argv.includes("--check");
const outputs = [
  { id: "icon", width: 512, height: 512, colorType: 6 },
  { id: "feature", width: 1024, height: 500, colorType: 2 },
];
const captures = new Map();
const browser = await chromium.launch({
  channel: "chrome",
  // Avoid device-specific GPU scaling and partial rasterization between screenshots.
  args: ["--disable-background-networking", "--disable-sync", "--force-color-profile=srgb",
    "--host-resolver-rules=MAP * ~NOTFOUND", "--disable-gpu", "--disable-partial-raster",
    "--run-all-compositor-stages-before-draw"],
});

try {
  const page = await browser.newPage({
    viewport: { width: 1120, height: 1140 }, deviceScaleFactor: 1,
    offline: true, serviceWorkers: "block", locale: "ko-KR",
  });
  await page.goto(file("index.html").href);
  await page.evaluate(async () => {
    await Promise.all([...document.images].map(image => image.decode()));
    await document.fonts.ready;
    await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)));
  });
  const bounds = selector => page.locator(selector).boundingBox();
  const frame = await bounds("#feature");
  for (const selector of ["h1", ".photo", "figcaption"]) {
    const box = await bounds(selector);
    assert(box.x >= frame.x + 90 && box.x + box.width <= frame.x + frame.width - 90 &&
      box.y >= frame.y + 60 && box.y + box.height <= frame.y + frame.height - 60,
      `Check the margins around ${selector}`);
  }
  const headline = await bounds("h1");
  assert(headline.x + headline.width + 16 <= (await bounds("figure")).x, "Headline overlaps the photo");
  for (const { id, width, height, colorType } of outputs) {
    const capture = await page.locator("#" + id).screenshot();
    const pixels = PNG.sync.read(capture);
    assert.equal(pixels.width, width);
    assert.equal(pixels.height, height);
    assert(pixels.data.every((value, index) => index % 4 !== 3 || value === 255));
    // Play requires an alpha channel for the icon and forbids one on the feature graphic.
    const bytes = PNG.sync.write(pixels, { colorType });
    const result = PNG.sync.read(bytes, { checkCRC: true });
    assert.equal(result.depth, 8);
    assert.equal(result.colorType, colorType);
    assert(result.data.equals(pixels.data));
    if (id === "icon") assert(bytes.length <= 1024 * 1024);
    const output = file(id + ".png");
    if (check) assert(bytes.equals(readFileSync(output)), `${id}.png differs from this render`);
    captures.set(output, bytes);
    console.log(`${id}.png ${width}×${height} ${colorType === 6 ? "RGBA" : "RGB"} ${bytes.length} bytes`);
  }
} finally {
  await browser.close();
}
if (!check) for (const [output, bytes] of captures) writeFileSync(output, bytes);
