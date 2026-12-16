'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {mkdtempSync, readFileSync, rmSync, writeFileSync} = require('node:fs');
const {join} = require('node:path');
const {tmpdir} = require('node:os');
const {runInNewContext} = require('node:vm');
const {spawnSync} = require('node:child_process');
const {summarize} = require('./summarize.cjs');
const Study = runInNewContext(readFileSync(join(__dirname, 'study.js'), 'utf8') + '\nStudy');

function fixtures(t) {
  const folder = mkdtempSync(join(tmpdir(), 'moments-study-'));
  t.after(() => rmSync(folder, {recursive:true, force:true}));
  let n = 0;
  return data => {
    const path = join(folder, `input-${++n}.csv`);
    writeFileSync(path, typeof data === 'string' ? data : Study.csv(data));
    return path;
  };
}

function search(order, now, result) {
  const state = {...Study.fresh(order), age:Study.ages[order === 'AB' ? 0 : 1], step:'motive'};
  if (!result) return Study.row(state, now, false);
  state.motive = Study.motives[0];
  Study.start(state, 0);
  if (result === '성공') Study.open(state, Study.target, '달력', now);
  if (result !== '중단') Study.advanceAlbum(state, now, result === '건너뜀');
  return Study.row(state, now, false);
}

function complete() {
  const state = {...Study.fresh('BA'), age:Study.ages[1], motive:Study.motives[2]};
  Study.start(state, 1000);
  Study.advanceAlbum(state, 2600, true);
  Study.start(state, 3000);
  Study.open(state, Study.target, '첫 기록', 3600);
  Study.advanceAlbum(state, 4000);
  Object.assign(state, {trialChoice:'A', reason:Study.reasons[1], day:15, kids:[1,2], photo:'blocks',
    note:Study.notes[0], scope:0, initialScope:1, prediction:0, invitedPrediction:0});
  Study.save(state);
  state.step = 'siblings';
  Study.advanceAlbum(state, 5100, true);
  state.step = 'viewer';
  Study.open(state, Study.target, '목록', 6200);
  Study.advanceAlbum(state, 6800);
  state.difficulties = Study.obstacles.slice(0, 2);
  return Study.row(state, 7200, true);
}

test('combines local exports by order and distinguishes stops before, during and after the first task', t => {
  const csv = fixtures(t);
  const file1 = csv([search('AB', 90), search('BA', 3000, '성공'), search('AB', 2000, '중단')]);
  const file2 = csv(Study.csv([search('AB', 4100, '미완료'), complete(), search('AB', 5300, '성공')])
    .slice(1).replaceAll('\r\n', '\n'));
  const {all, byOrder:{AB, BA}} = summarize([file1, file2]);
  assert.equal(all.responses, 6);
  assert.equal(all.finished, 1);
  assert.equal(all.stopped, 5);
  assert.deepEqual(all.stoppedAt, {'다시 보고 싶은 순간':1, '두 번째 앨범 보기 전':3, '첫 번째 앨범':1});
  assert.deepEqual(all.age, {'30대':4, '40대':2, '그 외 성인':0, '응답하지 않음':0});
  assert.deepEqual(AB.firstScreen, {
    attempted:3, missing:1, success:1, incomplete:1, skipped:0, interrupted:1, timedSuccess:1,
    meanSuccessSeconds:5.3, route:{'달력':1}
  });
  assert.deepEqual(BA.firstScreen, {
    attempted:2, missing:0, success:1, incomplete:0, skipped:1, interrupted:0, timedSuccess:1,
    meanSuccessSeconds:3, route:{'달력':1}
  });
  assert.deepEqual(all.tasks.saved, {answered:1, missing:5, counts:{'성공':1}});
  assert.deepEqual(BA.tasks.children, {answered:1, missing:1, counts:{'미완료':1}});
  assert.equal(all.tasks.viewer.counts['성공'], 1);
  assert.equal(all.visibilityMismatch, 1);
  assert.equal(all.tasks.beforeMatch.counts['불일치'], 1);
  assert.equal(all.tasks.afterMatch.counts['불일치'], 1);
  assert.equal(BA.preference.counts.A, 1);
  assert.deepEqual(all.difficulty, {answered:1, missing:5, counts:{'월초 일기 찾기':1,'날짜와 사진 고르기':1}});
});

test('missing measurements do not become zero-second successes or zero-time averages', t => {
  const csv = fixtures(t);
  const missing = {...search('AB', 2000, '성공'), seconds:''};
  const {all, byOrder:{BA}} = summarize([csv([missing, search('AB', 0, '성공'), search('AB', 2200, '성공')])]);
  assert.equal(all.firstScreen.success, 3);
  assert.equal(all.firstScreen.timedSuccess, 2);
  assert.equal(all.firstScreen.meanSuccessSeconds, 1.1);
  assert.equal(BA.firstScreen.attempted, 0);
  assert.equal(BA.firstScreen.meanSuccessSeconds, null);
  assert.equal(summarize([csv([missing])]).all.firstScreen.meanSuccessSeconds, null);
});

test('unversioned CSV is the family default and cannot be pooled with the new private default', t => {
  const csv = fixtures(t);
  const latest = complete();
  const original = Study.csv([latest]).replace(/,"(?:새 글의 기본 공개 범위|나만 보기)"(?=\r\n)/g, '');
  const oldFile = csv(original);
  const reexport = csv([{...latest, defaultScope:'가족'}]);
  const currentFile = csv([latest]);
  const oldSummary = summarize([oldFile]);
  assert.equal(oldSummary.defaultScope,'가족');
  assert.equal(oldSummary.all.responses,1);
  assert.equal(summarize([currentFile]).defaultScope,'나만 보기');
  assert.deepEqual(summarize([reexport]),oldSummary);
  assert.throws(() => summarize([oldFile,reexport]),/duplicate-response/);
  assert.throws(() => summarize([oldFile,currentFile]),/mixed-defaults/);
  assert.throws(() => summarize([csv([latest,{...latest,defaultScope:'가족'}])]),/mixed-defaults/);
  assert.throws(() => summarize([csv([{...latest,defaultScope:''}])]),/invalid-response/);
});

test('refuses cumulative exports and duplicate rows, including a changed order of checkbox answers', t => {
  const csv = fixtures(t);
  const row = complete();
  const a = csv([row]);
  const b = csv([search('AB', 50), row]);
  assert.throws(() => summarize([a, b]), /duplicate-response file=2 row=3 matches file=1 row=2/);
  assert.throws(() => summarize([a, a]), /duplicate-response/);
  assert.throws(() => summarize([csv([row, {...row, difficulty:row.difficulty.split(' · ').reverse().join(' · ')}])]),
    /duplicate-response/);
});

test('rejects missing files, empty reports, extra fields, free text, formulas and malformed values', t => {
  const csv = fixtures(t);
  assert.throws(() => summarize([]), /summarize.cjs/);
  assert.throws(() => summarize(['missing.csv']), /unreadable-csv/);
  const row = complete();
  const original = Study.csv([row]);
  for (const invalid of [Study.csv([]), original.replace('"연령대"', '"식별자"'),
    original.replace('"40대"', '"40대","extra"'), original.replace('"40대"', '40대'),
    original.replace('"40대"', '"40대"\n"40대"'), original.replace('"40대"', '"40대",')]) {
    assert.throws(() => summarize([csv(invalid)]), /invalid-/);
  }
  for (const fields of [{age:'test@example.invalid'}, {motive:'=1+1'}, {order:'AA'}, {seconds:'001.6'},
    {seconds:'1e10'}, {difficulty:'없었어요 · 월초 일기 찾기'}, {difficulty:'월초 일기 찾기 · 월초 일기 찾기'},
    {beforeMatch:'일치'}, {afterMatch:'일치'}, {route:'목록'}, {viewer:''}, {result:'중단'}]) {
    assert.throws(() => summarize([csv([{...row, ...fields}])]), /invalid-response/);
  }
});

test('CLI prints aggregate JSON only and reports a bad second file without echoing private data', t => {
  const csv = fixtures(t);
  const run = (...files) => spawnSync(process.execPath, [join(__dirname, 'summarize.cjs'), ...files], {encoding:'utf8'});
  const valid = csv([complete()]);
  const result = run(valid);
  assert.equal(result.status, 0);
  assert.equal(JSON.parse(result.stdout).all.finished, 1);
  assert.doesNotMatch(result.stdout, /input-1|같이 만든 집|하루|윤슬|"seconds"|"order"/);
  const invalid = run(valid, csv([{...complete(), reason:'test@example.invalid'}]));
  assert.equal(invalid.status, 1);
  assert.equal(invalid.stdout, '');
  assert.match(invalid.stderr, /^invalid-response file=2 row=2\s*$/);
});
