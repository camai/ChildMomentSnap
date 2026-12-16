// node design/bundle.mjs [new-file.html]  (stdout when the path is omitted)
import { createHash } from "node:crypto";
import { readdirSync, readFileSync, writeFileSync } from "node:fs";

const file = path => readFileSync(new URL(path, import.meta.url));
const source = path => file(path).toString("utf8").replace(/\r\n?/g, "\n");
const embed = path => "data:image/webp;base64," + file(path).toString("base64");
const inlineIcons = content => content.replace(/assets\/icons\/[\w-]+\.webp/g, embed);
const hash = code => "'sha256-" + createHash("sha256").update(code).digest("base64") + "'";

const photos = Object.fromEntries(readdirSync(new URL("assets/", import.meta.url))
  .filter(name => /^[\w-]+\.webp$/.test(name)).sort()
  .map(name => [name.slice(0, -5), embed("assets/" + name)]));
const symbols = source("assets/symbols.js") + "\nconst photoData=" + JSON.stringify(photos) + ";";
const app = source("app.js").replace(/assets\/\$\{(\w+(?:\.\w+)?)\}\.webp/g,
  (_, expression) => "${photoData[" + expression + "]}");
const css = inlineIcons(source("theme.css"));
if (/<\/(style|script)\b/i.test(symbols + app + css)) throw Error("Unexpected closing tag");
const license = source("assets/Material-Symbols-LICENSE.txt")
  .replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;");
const html = inlineIcons(source("index.html"))
  .replace("<head>", "<!-- Local Moments preview / ChildMomentSnap -->\n<head>")
  .replace("img-src 'self' data:", "img-src data:")
  .replace("script-src 'self'", "script-src " + hash(symbols) + " " + hash(app))
  .replace('<link rel="stylesheet" href="theme.css">', () => "<style>" + css + "</style>")
  .replace('<script src="assets/symbols.js"></script>', () => "<script>" + symbols + "</script>")
  .replace('<script src="app.js"></script>', () => "<script>" + app + "</script>")
  .replace("</body>", () => "<pre hidden>Google Material Symbols Rounded, Apache License 2.0. " +
    "SVG paths adapted from google/material-design-icons. Sample images and illustrated icons by OpenAI ImageGen.\n" +
    license + "</pre>\n</body>");
if (html.includes("assets/") || !html.includes("<style>") || !html.includes(hash(app)) ||
    !html.includes(hash(symbols)) || /<script src=|<link rel="stylesheet"|url\(\"(?!data:)/i.test(html)) {
  throw Error("Missing or external asset in offline document");
}
const destination = process.argv[2];
if (!destination || destination === "-") process.stdout.write(html);
else writeFileSync(destination, html, { flag: "wx" });
