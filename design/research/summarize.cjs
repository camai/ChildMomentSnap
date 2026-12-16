'use strict';

// node design/research/summarize.cjs device-1.csv [device-2.csv ...]
// Use one original export per device. No files are written.
const {lstatSync, readFileSync} = require('node:fs');
const {join} = require('node:path');
const {runInNewContext} = require('node:vm');

// Share the browser's schema. Only the bundled study code runs in the VM.
const Study = runInNewContext(readFileSync(join(__dirname, 'study.js'), 'utf8') + '\nStudy');
const columns = Object.keys(Study.columns);
const header = Study.csv([]).slice(1).trimEnd();
// The only previous export format had no column for the initial default.
const legacyHeader = header.slice(0, header.lastIndexOf(','));
const orders = ['AB', 'BA'];

function validOutcomes(row) {
  // A stop can leave later answers blank. The browser requires a choice at every step to finish.
  if (!row.stop && columns.some(key => !['stop','seconds','route'].includes(key) && !row[key])) return false;
  if ((row.result === '성공') !== Boolean(row.route) || (row.result === '중단' && !row.stop)) return false;
  const match = (answer, expected) => !answer || !expected ? '' : answer === expected ? '일치' : '불일치';
  const before = Study.before[Study.scopes.indexOf(row.initialScope)];
  const after = row.finalScope === Study.scopes[0] ? Study.after[1] : Study.after[0];
  return row.beforeMatch === match(row.before, before) &&
    row.afterMatch === match(row.after, row.finalScope && after);
}

function parseExport(contents, file, seen) {
  const lines = contents.replace(/^\uFEFF/, '').replace(/\r?\n$/, '').split(/\r?\n/);
  const actualHeader = lines.shift();
  const legacy = actualHeader === legacyHeader;
  if ((!legacy && actualHeader !== header) || !lines.length) throw Error(`invalid-header-or-empty file=${file}`);
  return lines.map((line, i) => {
    const position = `file=${file} row=${i + 2}`;
    // None of the permitted answers contain quotes or line breaks.
    const values = line.slice(1, -1).split('","');
    if (legacy) values.push(Study.scopes[1]);
    if (!line.startsWith('"') || !line.endsWith('"') || values.length !== columns.length) {
      throw Error(`invalid-columns ${position}`);
    }
    const row = Object.fromEntries(columns.map((key, index) => [key, values[index]]));
    const options = row.difficulty ? row.difficulty.split(' · ') : [];
    if (!Study.validRow(row) || !validOutcomes(row) || options.length !== new Set(options).size ||
        (options.length > 1 && options.includes(Study.obstacles.at(-1))) ||
        (row.seconds && (!row.result || Number(row.seconds).toFixed(1) !== row.seconds))) {
      throw Error(`invalid-response ${position}`);
    }
    // Anonymous exports cannot distinguish identical responses from overlapping downloads.
    // Fail the entire batch instead of silently dropping or counting either record.
    row.difficulty = options.sort().join(' · ');
    const key = JSON.stringify(row);
    if (seen.has(key)) throw Error(`duplicate-response ${position} matches ${seen.get(key)}`);
    seen.set(key, position);
    return row;
  });
}

function group(rows) {
  const count = (field, value) => rows.filter(r => r[field] === value).length;
  function distribution(field) {
    const answers = rows.flatMap(r => r[field] ? r[field].split(' · ') : []);
    const counts = {};
    for (const answer of answers) counts[answer] = (counts[answer] || 0) + 1;
    return {answered:rows.length - count(field, ''), missing:count(field, ''), counts};
  }
  const timed = rows.filter(r => r.result === '성공' && r.seconds);
  const seconds = timed.reduce((sum, r) => sum + Number(r.seconds), 0);
  const tasks = ['saved', 'date', 'photo', 'tags', 'children', 'viewer', 'beforeMatch', 'afterMatch'];
  const finished = count('stop', '');
  return {
    responses:rows.length, finished, stopped:rows.length - finished, stoppedAt:distribution('stop').counts,
    age:Object.fromEntries(Study.ages.map(age => [age, count('age', age)])),
    firstScreen:{
      attempted:rows.length - count('result', ''), missing:count('result', ''),
      success:count('result', '성공'), incomplete:count('result', '미완료'),
      skipped:count('result', '건너뜀'), interrupted:count('result', '중단'),
      timedSuccess:timed.length, meanSuccessSeconds:timed.length ? Number((seconds / timed.length).toFixed(1)) : null,
      route:distribution('route').counts
    },
    tasks:Object.fromEntries(tasks.map(field => [field, distribution(field)])),
    visibilityMismatch:rows.filter(r => [r.beforeMatch, r.afterMatch].includes('불일치')).length,
    motive:distribution('motive'), preference:distribution('preference'),
    reason:distribution('reason'), difficulty:distribution('difficulty')
  };
}

function summarize(files) {
  if (!files.length) throw Error('node design/research/summarize.cjs device-1.csv [device-2.csv ...]');
  const seen = new Map();
  const rows = files.flatMap((path, i) => {
    let csv;
    try {
      if (!/\.csv$/i.test(path) || !lstatSync(path).isFile()) throw Error();
      csv = readFileSync(path, 'utf8');
    } catch {
      throw Error(`unreadable-csv file=${i + 1}`);
    }
    return parseExport(csv, i + 1, seen);
  });
  const defaultScope = rows[0].defaultScope;
  if (rows.some(row => row.defaultScope !== defaultScope)) {
    throw Error('mixed-defaults 새 글의 기본 공개 범위가 달라요. 조사별로 따로 집계하세요.');
  }
  return {
    defaultScope, layouts:Study.labels, all:group(rows),
    byOrder:Object.fromEntries(orders.map(order => [order, group(rows.filter(r => r.order === order))]))
  };
}

if (require.main === module) {
  try {
    console.log(JSON.stringify(summarize(process.argv.slice(2)), null, 2));
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}

module.exports = {summarize};
