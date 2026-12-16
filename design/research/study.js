'use strict';

// Only predefined categories and aggregate outcomes enter a local report.
// All example entries, temporary choices and navigation state live in memory.
const Study = (() => {
  const ages = ['30대', '40대', '그 외 성인', '응답하지 않음'];
  const motives = ['한 달 동안 달라진 모습', '특별했던 하루', '평범한 일상', '아이가 했던 말', '가족이 남긴 글', '다른 순간', '잘 모르겠어요'];
  const reasons = ['원하는 날을 바로 찾을 수 있어요', '사진으로 어떤 글인지 알 수 있어요', '한 달이 한눈에 들어와요', '누를 곳을 알기 쉬워요', '사진이 적어 편안해요', '두 화면이 비슷해요', '원하는 글을 찾기 어려워요', '다른 이유가 있어요'];
  const obstacles = ['월초 일기 찾기', '날짜와 사진 고르기', '아이 표시하기', '공개 범위 정하기', '두 아이의 일기 찾기', '초대 뒤 열람 범위', '그 밖의 단계', '없었어요'];
  const scopes = ['나만 보기', '가족'];
  const before = ['나만', '나와 지금 승인받은 가족', '표시한 아이의 보호자만', '잘 모르겠어요'];
  const after = ['두 글 모두', '원래 있던 가족 일기만', '방금 저장한 일기만', '둘 다 볼 수 없어요', '잘 모르겠어요'];
  const preference = ['첫 번째 화면', '두 번째 화면', '차이가 없어요', '둘 다 불편해요'];
  const steps = {intro:'시작 전', motive:'다시 보고 싶은 순간', ready:'첫 화면을 보기 전', search:'월초 일기 찾기',
    choice:'두 화면 비교', write:'사진과 날짜', predict:'저장 전 예상', save:'나만 보게 저장', reopen:'앱 다시 열기',
    siblings:'두 아이의 앨범', invited:'초대 승인 후 예상', viewer:'읽기 전용 열람', feedback:'불편했던 단계'};
  const samples = [
    {id:'snow', day:15, kids:[1,2], photo:'snow-ducks', title:'눈오리 세 마리', text:'하루가 눈오리 세 마리를 줄 세웠다. 제일 작은 오리는 동생 거라며 윤슬이 장갑 옆에 살며시 놓아줬다.', author:'엄마'},
    {id:'word', day:15, kids:[1], title:'오늘의 한마디', text:'“아빠, 눈은 구름이 보낸 편지야?”', author:'아빠'},
    {id:'socks', day:12, kids:[2], title:'혼자 신은 양말', text:'양쪽 색은 다르지만 오늘은 윤슬이가 혼자 신었다.', author:'엄마'},
    {id:'roof', day:10, kids:[2], photo:'blocks', title:'맨 위엔 빨간 지붕', text:'윤슬이가 블록을 차곡차곡 쌓았다. 마지막으로 빨간 지붕을 올려 높은 집을 완성했다.', author:'아빠'},
    {id:'sleep', day:7, kids:[1,2], title:'먼저 잠든 날', text:'집이 조용해지고 나서야 나도 잠깐 앉았다.', author:'엄마', private:true},
    {id:'books', day:5, kids:[1,2], title:'도서관 가는 길', text:'오늘은 둘이 한 권씩 골라서 끝까지 들고 왔다.', author:'아빠'},
    {id:'fruit', day:1, kids:[1], photo:'tangerine', title:'귤 한 송이', text:'하루가 귤을 한 조각씩 둥글게 놓았다. 한가운데 블루베리를 얹으니 귤꽃이 피었다.', author:'엄마'}
  ];
  const target = samples.at(-1).id;
  const kids = ['전체','하루','윤슬'];
  const photos = ['snow-ducks','blocks','tangerine'];
  const titles = ['눈오리','블록','귤'];
  const notes = ['둘이서 지붕을 하나씩 올렸다.', '“우리 집에 놀러 올래?”'];
  const rounds = ['첫 번째 앨범','두 번째 앨범'];
  const labels = {A:'첫 기록과 최근 기록', B:'달력부터 보기'};
  const orderFor = (rows) => rows.filter(r => r.order === 'AB').length <= rows.filter(r => r.order === 'BA').length ? 'AB' : 'BA';

  function fresh(order) {
    if (!['AB','BA'].includes(order)) throw Error('Invalid order');
    return {
      step:'intro', order, round:0, age:'', motive:'', starts:null, elapsed:null, result:'', route:'',
      trialChoice:'', reason:'', day:16, kids:[], photo:'', note:'', scope:0, initialScope:null, prediction:null,
      saved:null, savedOK:null, openedKids:[], siblingsOK:null, invitedPrediction:null, viewerOK:null, difficulties:[],
      filter:0, detail:null, daily:null
    };
  }
  function resetAlbum(state) {
    state.filter = 0;
    state.detail = null;
    state.daily = null;
  }
  function start(state, now) {
    resetAlbum(state);
    state.step = 'search';
    if (state.round === 0) state.starts = now;
  }
  function entries(state) {
    const rows = state.saved ? [state.saved, ...samples] : samples;
    return rows.filter(entry => (state.step !== 'viewer' || !entry.private) &&
      (state.filter === 0 || entry.kids.includes(state.filter))).sort((a,b) => b.day - a.day);
  }
  function missingChild(state) {
    if (state.step !== 'siblings' || state.saved?.kids.length !== 1) return 0;
    const other = state.saved.kids[0] === 1 ? 2 : 1;
    // Wait until a child album has actually been tried. Never count the hint as an opening.
    return state.filter === other || state.openedKids.length > 0 ? other : 0;
  }
  function open(state, id, route, now) {
    if (!entries(state).some(entry => entry.id === id)) return;
    state.detail = id;
    if (state.step === 'search' && state.round === 0 && state.result === '' && id === target) {
      state.result = '성공';
      state.route = route;
      state.elapsed = now - state.starts;
    }
    if (state.step === 'siblings' && id === 'new' && state.filter && !state.openedKids.includes(state.filter)) {
      state.openedKids.push(state.filter);
      state.siblingsOK = state.openedKids.length === 2;
    }
    if (state.step === 'viewer' && id === target) state.viewerOK = true;
  }
  function advanceAlbum(state, now, skipped = false) {
    const {step, round} = state;
    if (step === 'search') {
      if (round === 0) {
        if (!state.result) {
          state.result = skipped ? '건너뜀' : '미완료';
          state.elapsed = now - state.starts;
        }
        state.round = 1;
        state.step = 'ready';
      } else state.step = 'choice';
    } else if (step === 'siblings') {
      state.siblingsOK = state.openedKids.length === 2;
      state.step = 'invited';
    } else if (step === 'viewer') {
      state.viewerOK = state.viewerOK === true;
      state.step = 'feedback';
    }
    resetAlbum(state);
  }
  function save(state) {
    if (![14,15,16].includes(state.day) || state.kids.length === 0 ||
        !photos.includes(state.photo) || !notes.includes(state.note)) return;
    state.saved = {id:'new', title:'같이 만든 집', text:state.note, day:state.day,
      photo:state.photo, kids:[...state.kids], author:'엄마', private:state.scope === 0};
    state.savedOK = state.day === 15 && state.kids.length === 2 && state.scope === 0 && state.photo === 'blocks';
    state.step = 'reopen';
  }
  const outcome = value => value == null ? '' : value ? '성공' : '미완료';
  const match = (answer, expected) => answer == null || expected == null ? '' : answer === expected ? '일치' : '불일치';
  const columns = {
    age:'연령대', order:'화면 순서', stop:'중단 단계', motive:'다시 보고 싶은 순간',
    result:'처음 본 화면에서 월초 글 열기', seconds:'첫 글을 열거나 중단하기까지 걸린 초', route:'처음 찾은 경로',
    preference:'다시 쓰고 싶은 화면', reason:'선호 이유',
    saved:'어제 두 아이의 블록 사진 비공개 저장', date:'기록일 선택', photo:'사진 선택', tags:'두 아이 표시',
    initialScope:'예상할 때 고른 공개 범위', before:'저장 전 예상', beforeMatch:'저장 전 일치 여부',
    finalScope:'최종 공개 범위', children:'두 아이의 앨범에서 같은 글 찾기', childCount:'각각 찾은 아이 수',
    after:'승인 후 예상', afterMatch:'승인 후 일치 여부', viewer:'읽기 전용으로 첫 가족 글 열기', difficulty:'어려웠던 단계',
    defaultScope:'새 글의 기본 공개 범위'
  };
  function row(state, now, completed) {
    const actual = state.saved ? Number(!state.saved.private) : null;
    const stopped = state.step === 'search' ? rounds[state.round] :
      state.step === 'ready' && state.round ? '두 번째 앨범 보기 전' : steps[state.step];
    const duration = state.elapsed ?? (state.starts == null ? null : now - state.starts);
    return {
      age:state.age, order:state.order, stop:completed ? '' : stopped, motive:state.motive,
      result:state.result || (state.starts === null ? '' : '중단'),
      seconds:duration == null ? '' : (Math.max(0, duration) / 1000).toFixed(1),
      route:state.route, preference:state.trialChoice, reason:state.reason,
      saved:outcome(state.savedOK), date:outcome(state.saved && state.day === 15),
      photo:outcome(state.saved && state.photo === 'blocks'), tags:outcome(state.saved && state.kids.length === 2),
      initialScope:scopes[state.initialScope] || '', before:before[state.prediction] || '',
      beforeMatch:match(state.prediction, state.initialScope), finalScope:scopes[actual] || '',
      children:outcome(state.siblingsOK),
      childCount:state.siblingsOK == null && state.openedKids.length === 0 ? '' : String(state.openedKids.length),
      after:after[state.invitedPrediction] || '', afterMatch:match(state.invitedPrediction, actual == null ? null : actual === 0 ? 1 : 0),
      viewer:outcome(state.viewerOK), difficulty:state.difficulties.join(' · '), defaultScope:scopes[0]
    };
  }
  // The report is imported only from this browser. Reject unexpected or free-form
  // fields even if another page on the same origin wrote to the same storage key.
  const outcomes = ['성공','미완료'];
  const matches = ['일치','불일치'];
  const allowed = {
    age:ages, order:['AB','BA'], stop:[...Object.values(steps),...rounds,'두 번째 앨범 보기 전'], motive:motives,
    result:[...outcomes,'건너뜀','중단'], route:['첫 기록','최근 기록','목록','달력'],
    preference:['A','B',...preference.slice(2)], reason:reasons, saved:outcomes, date:outcomes,
    photo:outcomes, tags:outcomes, initialScope:scopes, before, beforeMatch:matches, finalScope:scopes,
    children:outcomes, childCount:['0','1','2'], after, afterMatch:matches, viewer:outcomes, defaultScope:scopes
  };
  function validRow(record) {
    if (!record || !record.age || !record.order || !record.defaultScope ||
        Object.keys(record).length !== Object.keys(columns).length) return false;
    return Object.keys(columns).every(name => {
      const value = record[name];
      if (value === '') return true;
      if (typeof value !== 'string' || value.length > 180) return false;
      if (name === 'seconds') return /^\d{1,9}\.\d$/.test(value);
      if (name === 'difficulty') return value.split(' · ').every(item => obstacles.includes(item));
      return allowed[name].includes(value);
    });
  }
  // Only the old browser key contained unversioned responses. A participant's
  // choices cannot tell us which default they saw at the start of the task.
  function storedRows(data, legacy = false) {
    if (!Array.isArray(data)) throw Error('Invalid local report');
    return data.map(record => {
      if (legacy && Object.hasOwn(record, 'defaultScope')) throw Error('Unexpected default');
      const row = legacy ? {...record, defaultScope:scopes[1]} : record;
      if (!validRow(row) || row.defaultScope !== scopes[legacy ? 1 : 0]) throw Error('Invalid local response');
      return row;
    });
  }
  function summarize(rows, variant) {
    const attempts = rows.filter(r => r.order[0] === variant && r.result);
    const successes = attempts.filter(r => r.result === '성공');
    const mean = successes.length ? (successes.reduce((n,r) => n + Number(r.seconds), 0) / successes.length).toFixed(1) : null;
    return {count:attempts.length, successes:successes.length, mean};
  }
  function csv(rows) {
    const cell = raw => {
      const s = String(raw || '');
      const value = /^[\s]*[=+@-]/.test(s) ? "'" + s : s;
      return '"' + value.replaceAll('"','""') + '"';
    };
    return '\uFEFF' + [Object.values(columns), ...rows.map(r => Object.keys(columns).map(key => r[key]))]
      .map(record => record.map(cell).join(',')).join('\r\n') + '\r\n';
  }
  return {ages, motives, reasons, obstacles, scopes, before, after, preference, samples, target, kids,
    photos, titles, notes, labels, columns, orderFor, fresh, start, entries, missingChild, open, advanceAlbum, save, row, validRow, storedRows, summarize, csv};
})();
