// Build an offline review copy. The export never reads credentials or connects to Play.
import { execFileSync } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { parseArgs } from "node:util";

const root = fileURLToPath(new URL("../", import.meta.url));
const read = path => readFileSync(join(root, path), "utf8");
const fields = { title: ["title", 30], short: ["short_description", 80], description: ["full_description", 4000] };
const htmlEscape = text => text.replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");
const { values } = parseArgs({ options: { out: { type: "string" }, check: { type: "boolean" } } });
if ((!values.out && !values.check) || (values.out && values.check)) {
  throw Error("node release/prepare.mjs --check | --out <new directory>");
}
let html = read("release/review.html");
for (const [name, [file, limit]] of Object.entries(fields)) {
  const text = read("release/ko-KR/" + file + ".txt").trim();
  if (!text || text.length > limit || /[\u0000-\u0009\u000b-\u001f]/u.test(text)) throw Error(file);
  if (!html.includes("{{" + name + "}}")) throw Error("Missing field in the preview");
  html = html.replace("{{" + name + "}}", () => htmlEscape(text));
  console.log(file, text.length, "/", limit);
}
for (const [file, w, h, type] of [["icon.png", 512, 512, 6], ["feature.png", 1024, 500, 2]]) {
  const b = readFileSync(join(root, "design/play", file));
  if (b.toString("hex", 0, 8) !== "89504e470d0a1a0a" || b.readUInt32BE(16) !== w ||
      b.readUInt32BE(20) !== h || b[24] !== 8 || b[25] !== type ||
      (file === "icon.png" && b.length > 1024 * 1024)) throw Error(file);
  console.log(file, w, "x", h);
}
if (html.replaceAll("{{dir}}", "").includes("{{")) throw Error("Incomplete preview");
if (values.out) {
  const out = resolve(values.out);
  const entry = out + ".html";
  if (existsSync(out) || existsSync(entry)) throw Error("Choose a new path. No existing files were changed.");
  mkdirSync(out);
  function save(name, content) {
    const path = join(out, name);
    mkdirSync(dirname(path), { recursive: true });
    writeFileSync(path, content, { flag: "wx" });
  }
  for (const [from, name] of [["design/bundle.mjs", "app.html"], ["design/research/bundle.mjs", "study.html"]]) {
    execFileSync(process.execPath, [join(root, from), join(out, name)], { cwd: root });
  }
  for (const [file] of Object.values(fields)) save("store/" + file + ".txt", read("release/ko-KR/" + file + ".txt"));
  for (const file of ["icon.png", "feature.png"]) copyFileSync(join(root, "design/play", file), join(out, "store", file));
  // Public drafts are static. No login code, credentials, review settings or account data in this preview.
  for (const file of ["privacy/index.html", "privacy/style.css", "account-deletion/style.css", "account-deletion/diary.webp"]) {
    save(file, readFileSync(join(root, "web", file)));
  }
  const deletion = read("web/account-deletion/index.html").replace(/<script[^>]*><\/script>/g, "")
      .replace(/<template\b[\s\S]*?<\/template>/g, "");
  if (/<(?:input|form|script)\b/i.test(deletion)) throw Error("The local preview cannot collect login details");
  save("account-deletion/index.html", deletion);
  save("index.html", html.replaceAll("{{dir}}", ""));
  writeFileSync(entry, html.replaceAll("{{dir}}", encodeURIComponent(basename(out)) + "/"), { flag: "wx" });
  console.log(entry);
}
