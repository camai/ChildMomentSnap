// Optional offline browser check. Requires Playwright and installed Google Chrome.
// Serve only the selected local files through route interception, never open a network socket.
import assert from "node:assert/strict";
import { mkdirSync, readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { join } from "node:path";
import { createSite } from "./build.mjs";
import { fixture } from "./test-config.mjs";

const { chromium } = createRequire(import.meta.url)("playwright");
const screenshots = process.argv[2];
if (screenshots) mkdirSync(screenshots, { recursive: true });
const input = fixture();
const release = createSite(input);
const preview = new Map([...release.keys()].map((file) => [file, readFileSync(new URL(file, import.meta.url))]));
const types = { html: "text/html; charset=utf-8", css: "text/css", webp: "image/webp", mjs: "text/javascript" };
const browser = await chromium.launch({
  channel: "chrome",
  headless: true,
  args: ["--disable-background-networking", "--disable-sync", "--host-resolver-rules=MAP * ~NOTFOUND"],
});

async function verify(files, width, colorScheme, scale = 1, javaScriptEnabled = true) {
  const live = files === release;
  const base = input.baseUrl + "/";
  const label = [live ? "export" : "preview", width, colorScheme, scale, javaScriptEnabled ? "js" : "static"].join("-");
  const context = await browser.newContext({
    viewport: { width, height: width < 500 ? 680 : 900 }, colorScheme, javaScriptEnabled, serviceWorkers: "block",
  });
  const unexpected = [];
  let confirming = false;
  await context.route("**/*", (route) => {
    const request = route.request();
    if (confirming) {
      // Never log callback details, even in a test failure. Only the initial
      // document is allowed. Any attempt to load other resources is a failure.
      const dest = new URL(request.url());
      if (request.method() !== "GET" || request.resourceType() !== "document" ||
          dest.origin + dest.pathname !== base + "confirm/") {
        unexpected.push("unexpected confirmation resource");
        return route.abort();
      }
      return route.fulfill({ status: 200, contentType: types.html, body: files.get("confirm/index.html") });
    }
    const address = request.url();
    const file = address.slice(base.length).replace(/\/$/, "/index.html");
    if (request.method() !== "GET" || !address.startsWith(base) || !files.has(file)) {
      unexpected.push(address);
      return route.abort();
    }
    return route.fulfill({ status: 200, contentType: types[file.split(".").pop()], body: files.get(file) });
  });
  const page = await context.newPage();
  page.setDefaultTimeout(5000);
  page.on("pageerror", (error) => unexpected.push(confirming ? "confirmation error" : error.message));
  page.on("console", () => { if (confirming) unexpected.push("confirmation console output"); });
  const fit = async (name) => {
    const metrics = await page.evaluate((factor) => {
      document.documentElement.style.fontSize = 100 * factor + "%";
      return [document.documentElement.scrollWidth, document.documentElement.clientWidth];
    }, scale);
    assert.ok(metrics[0] <= metrics[1], label + " " + name + " overflow " + metrics);
    if (screenshots) await page.screenshot({ path: join(screenshots, label + "-" + name + ".png") });
  };
  try {
    await page.goto(base + "privacy/");
    assert.equal(await page.locator("h1").textContent(), "개인정보 처리방침");
    assert.equal(await page.locator(".preview").isVisible(), !live);
    assert.equal(await page.locator("form, input").count(), 0);
    await fit("privacy");
    await page.keyboard.press("Tab");
    assert.equal(await page.evaluate(() => document.activeElement.textContent), "계정 삭제 요청");
    for (const anchor of ["reporting", "contact"]) {
      await page.locator('.shortcuts a[href="#' + anchor + '"]').click();
      await page.waitForURL(base + "privacy/#" + anchor);
      const heading = await page.locator("#" + anchor + " h2").boundingBox();
      assert.ok(heading && heading.y >= -1 && heading.y < 640, label + " anchor " + anchor);
      await fit(anchor);
    }
    if (live) assert.equal(await page.locator('a[href^="mailto:"]').getAttribute("href"), "mailto:" + input.email);
    await page.locator(".shortcuts a").first().click();
    await page.waitForURL(base + "account-deletion/" + (live ? "" : "index.html"));
    await page.waitForLoadState();
    await fit("deletion");
    assert.equal(await page.locator("h1").textContent(), "계정 삭제 요청");
    assert.equal(await page.locator(".preview").isVisible(), !live);
    assert.equal(await page.locator("#email").isVisible(), live && javaScriptEnabled);
    assert.equal(await page.locator("#contact-guide").isVisible(), true);
    await page.locator('a[href$="#retention"]').click();
    await page.waitForURL(base + "privacy/" + (live ? "" : "index.html") + "#retention");
    assert.equal(await page.locator("#retention h2").textContent(), "보관 기간과 삭제");
    confirming = true;
    const callback = base + "confirm/";
    const samples = javaScriptEnabled
      ? ["", "#access_token=fake-input&refresh_token=fake-input", "?error=fake-input#error_description=fake-input"]
      : [""];
    for (const sample of samples) {
      // Navigate away first so the next hash is loaded as a fresh document.
      await page.goto("about:blank");
      await page.goto(callback + sample);
      assert.ok(page.url() === callback, label + " callback address");
      assert.equal(await page.locator(".warning").isVisible(), !javaScriptEnabled);
      assert.equal(await page.locator("form, input, a").count(), 0);
      const safe = await page.evaluate(() => history.state === null && !localStorage.length &&
        !sessionStorage.length && !document.cookie && !document.body.textContent.includes("fake-input") &&
        !performance.getEntriesByType("resource").length);
      assert.ok(safe, label + " callback content or storage");
    }
    await fit("confirm");
    assert.deepEqual(unexpected, []);
    console.log("PASS", label);
  } finally {
    await context.close();
  }
}

try {
  for (const site of [preview, release]) {
    await verify(site, 320, "light");
    await verify(site, 412, "dark", 2);
    await verify(site, 1440, "light");
    await verify(site, 360, "dark", 1, false);
  }
} finally {
  await browser.close();
}
