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
    const quota = (left, month = 1) =>
      `예시 · 이번 달 3회 중 ${left}회 남음 · ${month}월 1일 갱신 (한국 시간)`;
    const inviteMark = async () => {
      const mark = (await ui.getByRole("dialog").innerText()).match(/초대 확인 표시 ([0-9A-F]{4}-[0-9A-F]{4})\b/);
      assert.ok(mark, "expected a confirmation mark for this invitation");
      return mark[1];
    };
    const expectNoFamilyContent = async () => {
      assert.doesNotMatch(await ui.innerText(), /하루|윤슬|가족 일기 \d+개|함께 보는 일기|눈오리/);
      assert.equal(await ui.locator(".strip img, .hero img, [data-do^='child:']").count(), 0);
    };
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

    await click("new", "pick:blocks", "listen", "finish");
    await has(quota(3));
    await click("generate");
    assert.ok((await ui.getByRole("dialog").innerText()).includes(quota(3)));
    await click("agree");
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

    await click("cancel", "settings");
    await has(quota(2));
    await click("return", "as:1", "settings");
    await has(quota(3));
    await scene("limit");
    await has(quota(0));
    await click("quick");
    await expectPrivate();
    await scene("revisit");
    await click("settings");
    await has(quota(3, 2));
    console.log("PASS example AI limits, separate accounts, renewal month and manual entry at zero");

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

    await scene("invite");
    await click("review-invite", "make-invite", "accept:0");
    await expectNoFamilyContent();
    await has("초대 확인 표시", false);
    await click("accept-confirm");
    await expectNoFamilyContent();
    await has("관리자 승인 대기");
    const firstMark = await inviteMark();
    await click("approve:0");
    assert.equal(await inviteMark(), firstMark);
    await has("하루");
    await page.keyboard.press("Escape");
    await click("go:invite", "review-invite", "make-invite", "accept:1", "accept-confirm");
    await expectNoFamilyContent();
    const secondMark = await inviteMark();
    assert.notEqual(secondMark, firstMark);
    await click("approve:1");
    assert.equal(await inviteMark(), secondMark);
    await page.keyboard.press("Escape");
    await click("revoke:0", "revoke-confirm", "approve:0");
    assert.equal(await inviteMark(), secondMark);
    await click("approve-confirm");
    await has("초대 확인 표시", false);
    await has(firstMark, false);
    await has(secondMark, false);
    console.log("PASS distinct invite marks match across acceptance and approval without exposing family data");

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
    await has("가족에게 이전 글과 사진이 보여요", false);
    await click("share-confirm", "online", "as:1");
    await has("아직 안 보인 글", false);
    await click("as:0");
    await ui.locator('[data-do^="retry:"]').first().click();
    await has("나중에 승인받는 가족");
    await click("publish-example", "as:1");
    await has("아직 안 보인 글");
    console.log("PASS offline sharing waits for a second audience check");

    await scene("unshare");
    const changed = "사진을 빼고 수정한 눈오리 일기";
    const originalPhoto = ui.locator('[data-do="entry:0"] .hero-snow-ducks img');
    const expectOriginal = async () => {
      await has("윤슬이 장갑");
      await has(changed, false);
      assert.equal(await originalPhoto.count(), 1);
    };
    await click("edit:0", "remove-picture");
    await body.fill(changed);
    await click("save");
    await has("변경 대기로 저장할까요?");
    await has("공유 대기로 저장할까요?", false);
    const dialog = ui.getByRole("dialog");
    assert.match(await dialog.innerText(), /가족에게 이전 글과 사진이 보여요/);
    await click("share-confirm");
    await has("변경 대기");
    await has(changed);
    assert.equal(await originalPhoto.count(), 0);
    await click("as:2");
    await expectOriginal();
    await click("as:0", "online", "as:1");
    await expectOriginal();
    await click("as:0", "retry:0");
    await has("수정한 일기를 보낼까요?");
    await has("나중에 승인받는 가족");
    await page.keyboard.press("Escape");
    await click("as:2");
    await expectOriginal();
    await click("as:0", "retry:0", "publish-example", "as:2");
    await has(changed);
    await has("윤슬이 장갑", false);
    assert.equal(await originalPhoto.count(), 0);
    console.log("PASS offline edits keep the previous text and photo visible until explicit delivery");

    const expectRemoved = async () => {
      await has("윤슬이 장갑", false);
      await has(changed, false);
      assert.equal(await ui.locator('[data-do="entry:0"], .hero-snow-ducks img').count(), 0);
    };
    const confirmPrivate = async (cancel = false) => {
      await click("save");
      await dialog.getByRole("heading", { name: "나만 보기로 바꿀까요?", exact: true }).waitFor();
      assert.match(await dialog.innerText(), /다른 가족은 이 글과 사진을 볼 수 없어요/);
      assert.match(await dialog.innerText(), /가족에게 이전 글과 사진이 보여요/);
      await dialog.getByRole("button", { name: cancel ? "취소" : "저장", exact: true }).click();
    };
    for (const reconnecting of [false, true]) {
      await scene(reconnecting ? "unshare" : "home");
      if (reconnecting) {
        await click("edit:0", "access", "access:private");
        await confirmPrivate();
        await click("online", "as:1");
        await expectOriginal();
        await click("as:0");
      }
      const editPrivately = async () => {
        await click("entry:0", "edit:0", "remove-picture");
        if (!reconnecting) await click("access", "access:private");
        await body.fill(changed);
      };
      await editPrivately();
      await confirmPrivate(true);
      assert.equal(await body.inputValue(), changed);
      await click("return", "as:2");
      await expectOriginal();
      await click("as:0");
      await has("가족에게 이전 글과 사진이 보여요", reconnecting);
      await editPrivately();
      await confirmPrivate();
      await has(changed);
      await has("가족에게 이전 글과 사진이 보여요", false);
      assert.equal(await originalPhoto.count(), 0);
      await click("as:1");
      await expectRemoved();
      await click("as:2");
      await expectRemoved();
      console.log("PASS editor confirms immediate private transition", reconnecting ? "after reconnect" : "online");
    }
    for (const deleting of [false, true]) {
      const retry = deleting ? "가족 글 삭제 재시도" : "나만 보기로 전환 재시도";
      const impact = deleting ? "가족과 이 기기에서 글과 사진을 삭제해요. 되돌릴 수 없어요."
        : "기기에만 남기고 가족 일기에서 사진과 글을 내려요.";
      await scene("unshare");
      if (deleting) {
        await click("delete:0");
        assert.match(await dialog.innerText(), /가족에게 이전 글과 사진이 보여요/);
        await click("delete-confirm");
      } else {
        await click("edit:0", "access", "access:private", "remove-picture");
        await has("가족에게 이전 글과 사진이 보여요");
        await body.fill(changed);
        await confirmPrivate();
      }
      await has("가족에게 이전 글과 사진이 보여요");
      await click("as:2");
      await expectOriginal();
      await click("as:0", "online");
      await has("가족에게 이전 글과 사진이 보여요");
      assert.equal(await ui.locator('[data-do="retry:0"]').count(), 0);
      await click("as:1");
      await expectOriginal();
      await click("entry:0");
      assert.equal(await ui.locator('[data-do="retry:0"], [data-do="edit:0"], [data-do="delete:0"]').count(), 0);
      await click("as:0", "entry:0");
      if (deleting) {
        assert.equal(await ui.locator('[data-do="edit:0"], [data-do="delete:0"]').count(), 0);
      }
      await has("가족에게 이전 글과 사진이 보여요");
      await ui.getByRole("button", { name: retry, exact: true }).click();
      assert.ok((await dialog.innerText()).includes(impact));
      await dialog.getByRole("button", { name: "취소" }).click();
      await has("가족에게 이전 글과 사진이 보여요");
      await click("as:2");
      await expectOriginal();
      await click("as:0", "entry:0", "retry:0");
      await dialog.getByRole("button", { name: "반영", exact: true }).click();
      if (deleting) {
        await expectRemoved();
      } else {
        await has(changed);
        await has("가족에게 이전 글과 사진이 보여요", false);
        await click("edit:0");
        await expectPrivate();
        await click("return");
      }
      await click("as:1");
      await expectRemoved();
      await click("as:2");
      await expectRemoved();
      console.log("PASS", retry, "keeps previous text and photo until explicit confirmation");
    }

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
