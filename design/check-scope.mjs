// Run with Playwright + Chrome. Pass an optional exported .html file to check both versions.
import assert from "node:assert/strict";
import { createRequire } from "node:module";
import { pathToFileURL } from "node:url";

const { chromium } = createRequire(import.meta.url)("playwright");
const browser = await chromium.launch({ channel: "chrome", args: ["--disable-background-networking"] });
try {
  for (const file of [new URL("index.html", import.meta.url), ...process.argv.slice(2).map(p => pathToFileURL(p))]) {
    const page = await browser.newPage({ viewport: { width: 1460, height: 1060 }, reducedMotion: "reduce" });
    const errors = [];
    page.on("pageerror", error => errors.push(error.message));
    page.on("console", message => { if (message.type() === "error") errors.push(message.text()); });
    await page.route(/^https?:/, route => { errors.push("external request"); return route.abort(); });
    page.setDefaultTimeout(4500);
    const ui = page.locator(".device.live");
    const body = ui.locator("#body");
    const click = async (...actions) => {
      for (const key of actions) await page.locator(`button[data-do="${key}"]:visible`).first().click();
    };
    const has = async (text, expected = true) =>
      assert.equal((await ui.innerText()).includes(text), expected, text);
    const scene = async name => {
      await page.goto("about:blank");
      await page.goto(file.href + "#" + name);
      await ui.waitFor();
    };
    const expectPrivate = async () => {
      assert.equal(await ui.locator('[data-do="save"]').innerText(), "나만 보기로 저장");
      await has("나만 보기");
    };

    await scene("home");
    await click("new", "quick");
    await expectPrivate();
    await body.fill("엄마만 보는 일기");
    await click("save", "as:1");
    await has("엄마만 보는 일기", false);
    await click("as:2");
    await has("엄마만 보는 일기", false);
    assert.equal(await ui.locator('[data-do="new"]').count(), 0);
    await click("as:0");
    await has("엄마만 보는 일기");
    console.log("PASS private by default for a connected family");

    await click("new", "pick:blocks", "listen", "finish", "generate", "agree");
    await body.waitFor();
    await expectPrivate();
    await body.fill("두 아이가 쌓은 성");
    await click("tag:1", "access", "access:family", "save");
    await has("가족 일기에 저장할까요?");
    await has("아빠");
    await has("할머니");
    await has("나중에 승인받는 가족");
    await page.keyboard.press("Escape");
    assert.equal(await body.inputValue(), "두 아이가 쌓은 성");
    await click("save", "share-confirm", "as:2");
    await has("두 아이가 쌓은 성");
    await click("as:0", "new", "quick");
    await expectPrivate();
    console.log("PASS AI consent and sharing are separate, cancel keeps edits, next entry private");

    await scene("start");
    await click("start", "new", "quick");
    await expectPrivate();
    assert.equal(await ui.locator('[data-do="access"]').count(), 0);
    await body.fill("초대 전 기록");
    await click("save", "go:family", "go:invite", "role:writer", "review-invite", "make-invite",
      "accept:0", "accept-confirm", "approve:0");
    await has("‘나만 보기’로 시작해요");
    await click("approve-confirm", "as:1", "go:home");
    await has("초대 전 기록", false);
    await click("new", "quick");
    await expectPrivate();
    await body.fill("초대 뒤 기록");
    await click("save", "as:0");
    await has("초대 뒤 기록", false);
    await has("초대 전 기록");
    console.log("PASS new guardian does not change privacy of past or future entries");

    await scene("home");
    await click("as:1", "entry:1", "edit:1");
    await has("가족 일기에 저장");
    await body.fill("아빠가 바꾼 글");
    await click("save");
    await has("나중에 승인받는 가족");
    await click("share-confirm", "as:2", "entry:1");
    await has("아빠가 바꾼 글");
    assert.equal(await ui.locator('[data-do^="edit:"], [data-do^="delete:"]').count(), 0);
    console.log("PASS existing shared entry retains its audience, viewer cannot edit or delete");

    await scene("offline");
    await click("quick");
    await expectPrivate();
    await body.fill("아직 안 보인 글");
    await click("access", "access:family", "save");
    await has("공유 대기로 저장할까요?");
    await click("share-confirm", "online", "as:1");
    await has("아직 안 보인 글", false);
    await click("as:0");
    await ui.locator('[data-do^="retry:"]').first().click();
    await has("나중에 승인받는 가족");
    await click("publish-example", "as:1");
    await has("아직 안 보인 글");
    console.log("PASS offline sharing waits for a second audience check");

    await scene("unshare");
    await click("edit:0", "access", "access:private", "save", "as:2");
    await has("윤슬이 장갑");
    await click("as:0", "online", "as:2");
    await has("윤슬이 장갑", false);
    await click("as:0", "entry:0", "edit:0");
    await expectPrivate();
    console.log("PASS pending withdrawal keeps previous family version until reconnection");

    await page.setViewportSize({ width: 360, height: 800 });
    await scene("draft");
    await expectPrivate();
    await click("access", "access:family", "save");
    await has("나중에 승인받는 가족");
    await click("share-confirm");
    assert.ok(await ui.locator(".feed-card img").first().evaluate(async image => {
      await image.decode();
      return image.naturalWidth > 0;
    }));
    assert.deepEqual(errors, []);
    await page.close();
    console.log("PASS narrow screen, photo loaded, no external requests", file.pathname.split("/").at(-1));
  }
} finally {
  await browser.close();
}
