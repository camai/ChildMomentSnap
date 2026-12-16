// node design/research/bundle.mjs /path/to/new-file.html
// Omit the destination to stream one offline HTML document to stdout.
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync } from 'node:fs';

const file = name => readFileSync(new URL(name,import.meta.url));
const source = name => file(name).toString('utf8').replace(/\r\n?/g,'\n');
const embed = content => content.replace(/\.\.\/assets\/(?:icons\/)?[\w-]+\.webp/g,
  name => 'data:image/webp;base64,' + file(name).toString('base64'));
const hash = text => "'sha256-" + createHash('sha256').update(text).digest('base64') + "'";

const css = embed(source('../theme.css').replaceAll('url("assets/','url("../assets/') + '\n' + source('research.css'));
const js = embed(source('study.js') + '\n' + source('research.js'));
if (/<\/(style|script)\b/i.test(js + css)) throw Error('Unexpected closing tag in embedded code');
const document = embed(source('index.html'))
  .replace("img-src 'self' data:",'img-src data:')
  .replace("style-src 'self'",'style-src ' + hash(css))
  .replace("script-src 'self'",'script-src ' + hash(js))
  .replace(/<link rel="stylesheet" href="\.\.\/theme\.css">\s*<link rel="stylesheet" href="research\.css">/,
    () => '<style>' + css + '</style>')
  .replace(/<script src="study\.js"><\/script>\s*<script src="research\.js"><\/script>/,
    () => '<script>' + js + '</script>');

if (!document.includes('<style>') || !document.includes('<script>') || document.includes('../assets/') ||
    /<script src=|<link rel="stylesheet"|url\("(?!data:)/.test(document)) {
  throw Error('Missing or external asset in offline document');
}
const destination = process.argv[2];
if (!destination || destination === '-') process.stdout.write(document);
else writeFileSync(destination,document,{flag:'wx'});
