'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync} = require('node:fs');
const {execFileSync} = require('node:child_process');
const {createHash} = require('node:crypto');
const {join} = require('node:path');
const vm = require('node:vm');

const Study = vm.runInNewContext(readFileSync(join(__dirname,'study.js'),'utf8') + '\nStudy');
function fresh(order = 'AB') {
  return {...Study.fresh(order), age:Study.ages[0], motive:Study.motives[0]};
}
function written(fields = {}) {
  const state = {...fresh(),step:'save',day:15,kids:[1,2],photo:'blocks',note:Study.notes[0],
    initialScope:0,prediction:0,scope:0,...fields};
  Study.save(state);
  return state;
}

test('independent sessions alternate AB/BA and never inherit a sample change', () => {
  const first = written();
  const row = Study.row(first,100,false);
  const second = fresh(Study.orderFor([row]));
  assert.equal(Study.orderFor([]),'AB');
  assert.equal(second.order,'BA');
  assert.equal(second.saved,null);
  assert.equal(Study.scopes[second.scope],'나만 보기');
  assert.equal(Study.entries(second).length,7);
  assert.equal(Study.orderFor([row,Study.row(second,123,false)]),'AB');
  assert.throws(() => fresh('BB'));
});

test('personal default is separate from choices, with old responses preserved in their own cohort', () => {
  const row = Study.row(written({initialScope:1,prediction:1,scope:1}),0,false);
  assert.equal(row.defaultScope,'나만 보기');
  assert.equal(row.initialScope,'가족');
  assert.equal(row.finalScope,'가족');
  const {defaultScope, ...legacy} = row;
  assert.equal(Study.storedRows([row])[0].defaultScope,defaultScope);
  assert.equal(Study.storedRows([legacy],true)[0].defaultScope,'가족');
  assert.equal(Object.hasOwn(legacy,'defaultScope'),false);
  assert.throws(() => Study.storedRows([legacy]));
  assert.throws(() => Study.storedRows([row],true));
  assert.throws(() => Study.storedRows([{...row,defaultScope:'가족'}]));
  assert.throws(() => Study.storedRows([{...legacy,extra:'untrusted'}],true));
  assert.match(Study.csv(Study.storedRows([legacy],true)),/,"가족"\r\n$/);
  assert.equal(Study.orderFor([]),'AB');
});

test('only the first successful opening on the first layout is timed', () => {
  for (const order of ['AB','BA']) {
    const s = fresh(order);
    Study.start(s,400);
    Study.open(s,'snow','최근 기록',1100);
    assert.equal(s.result,'');
    Study.open(s,'fruit','달력',5200);
    Study.open(s,'fruit','목록',5800);
    Study.advanceAlbum(s,6300);
    assert.equal(s.step,'ready');
    assert.equal(Study.row(s,6400,false).stop,'두 번째 앨범 보기 전');
    Study.start(s,7900);
    Study.open(s,'fruit','첫 기록',24000);
    Study.advanceAlbum(s,25000);
    const result = Study.row(s,26000,false);
    assert.equal(result.seconds,'4.8');
    assert.equal(result.route,'달력');
    assert.equal(result.result,'성공');
    assert.equal(Study.summarize([result],order[0]).mean,'4.8');
    assert.equal(Study.summarize([result],order[1]).count,0);
  }
});

test('no attempt, interrupted attempt, skip and incorrect selection have separate denominators', () => {
  const s = {...fresh(),step:'motive'};
  const rows = [Study.row(s,10,false)];
  Study.start(s,100);
  rows.push(Study.row(s,2100,false));
  const skipped = {...s};
  Study.advanceAlbum(skipped,7200,true);
  Study.start(skipped,8500);
  Study.open(skipped,'fruit','달력',8700);
  rows.push(Study.row(skipped,9000,false));
  Study.open(s,'word','목록',3100);
  Study.advanceAlbum(s,3200);
  rows.push(Study.row(s,3900,false));
  assert.deepEqual(rows.map(row => row.result),['','중단','건너뜀','미완료']);
  assert.deepEqual(rows.map(row => row.seconds),['','2.0','7.1','3.1']);
  assert.ok(rows.every(Study.validRow));
  assert.equal(Study.summarize(rows,'A').count,3);
  assert.equal(Study.summarize(rows,'A').mean,null);
});

test('same entry must be opened under each child, even on a day with several entries', () => {
  const s = written();
  assert.ok(s.savedOK);
  s.step = 'siblings';
  assert.equal(Study.entries(s).filter(e => e.day === 15).length,3);
  Study.open(s,'new','목록',0);
  assert.equal(s.openedKids.length,0);
  s.filter = 1;
  Study.open(s,'new','최근 기록',0);
  Study.open(s,'new','목록',0);
  assert.equal(s.siblingsOK,false);
  assert.equal(Study.missingChild(s),0);
  s.filter = 2;
  Study.open(s,'new','달력',0);
  Study.advanceAlbum(s,0);
  assert.equal(s.filter,0);
  assert.equal(s.detail,null);
  assert.equal(s.siblingsOK,true);
  assert.equal(Study.row(s,0,false).childCount,'2');
});

test('siblings cannot open an untagged entry or be credited for just one tag', () => {
  const s = written({day:14,kids:[1]});
  assert.equal(Study.entries(s)[0].day,15);
  s.step = 'siblings';
  assert.equal(Study.missingChild(s),0);
  s.filter = 2;
  assert.equal(Study.missingChild(s),2);
  Study.open(s,'new','목록',0);
  assert.equal(s.detail,null);
  Study.advanceAlbum(s,0);
  const result = Study.row(s,0,false);
  assert.equal(result.saved,'미완료');
  assert.equal(result.children,'미완료');
  assert.equal(result.date,'미완료');
  assert.equal(result.tags,'미완료');
  assert.equal(result.photo,'성공');
  assert.equal(result.childCount,'0');
  const other = written({kids:[2]});
  other.step = 'siblings';
  other.filter = 2;
  assert.equal(Study.missingChild(other),0);
  Study.open(other,'new','목록',0);
  assert.equal(Study.missingChild(other),1);
  Study.advanceAlbum(other,0,true);
  assert.equal(Study.row(other,0,false).children,'미완료');
  assert.equal(Study.row(other,0,false).childCount,'1');
  assert.equal(Study.missingChild(other),0);
});

test('invited viewer can see previous family entries, never either private entry', () => {
  const s = written({initialScope:1,prediction:1,scope:0,invitedPrediction:1});
  s.step = 'viewer';
  for (const id of ['new','sleep']) {
    assert.ok(!Study.entries(s).some(entry => entry.id === id));
    Study.open(s,id,'목록',0);
    assert.equal(s.detail,null);
  }
  Study.open(s,'fruit','첫 기록',0);
  Study.advanceAlbum(s,0);
  assert.equal(s.viewerOK,true);
  const result = Study.row(s,0,true);
  assert.equal(result.initialScope,'가족');
  assert.equal(result.finalScope,'나만 보기');
  assert.equal(result.beforeMatch,'일치');
  assert.equal(result.afterMatch,'일치');
  assert.equal(result.viewer,'성공');
  assert.ok(Study.validRow(result));
});

test('unexpected family visibility is retained for review, including an uncertain answer', () => {
  const s = written({initialScope:0,prediction:3,scope:1,invitedPrediction:1});
  s.step = 'viewer';
  assert.ok(Study.entries(s).some(e => e.id === 'new'));
  assert.ok(!Study.entries(s).some(e => e.private));
  const result = Study.row(s,0,false);
  assert.equal(result.saved,'미완료');
  assert.equal(result.beforeMatch,'불일치');
  assert.equal(result.afterMatch,'불일치');
  assert.equal(result.viewer,'');
  assert.equal(result.children,'');
  s.invitedPrediction = 0;
  assert.equal(Study.row(s,0,false).afterMatch,'일치');
});

test('only bounded, fixed answer categories can be loaded or exported', () => {
  const s = written({difficulties:Study.obstacles.slice(0,3)});
  const row = Study.row(s,0,true);
  assert.ok(Study.validRow(row));
  assert.equal(Study.validRow({...row,age:'<img src=x>'}),false);
  assert.equal(Study.validRow({...row,stop:'<svg>'}),false);
  assert.equal(Study.validRow({...row,extra:'unexpected'}),false);
  const csv = Study.csv([row]);
  assert.match(csv,/^\uFEFF"연령대"/);
  assert.equal(csv.trim().split('\r\n').length,2);
  assert.ok(!/하루|윤슬|같이 만든 집|\.webp|둘이서|UTC|@/.test(csv));
  assert.ok(Study.csv([{...row,reason:'=x("a,b")'}]).includes("'=x(\"\"a,b\"\")"));
});

test('offline artifact has embedded WebP images and matching CSP hashes for all scripts and styles', () => {
  const file = execFileSync(process.execPath,[join(__dirname,'bundle.mjs')],{encoding:'utf8',maxBuffer:3_000_000});
  assert.ok(file.includes("connect-src 'none'"));
  assert.ok(file.includes('img-src data:'));
  assert.ok(!/src="(?:https?:|\.{1,2}\/)|<script src=|<link rel="stylesheet"|url\("(?!data:)|\.\.\/assets\//.test(file));
  for (const tag of ['style','script']) {
    const chunks = [...file.matchAll(new RegExp('<' + tag + '>([\\s\\S]*?)</' + tag + '>','g'))];
    assert.equal(chunks.length,1);
    const content = chunks[0][1];
    const checksum = createHash('sha256').update(content).digest('base64');
    assert.ok(file.includes(tag + "-src 'sha256-" + checksum + "'"));
    if (tag === 'script') new vm.Script(content);
  }
});
