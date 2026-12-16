'use strict';

(() => {
  const study = document.getElementById('study');
  const manage = document.getElementById('manage');
  const theme = document.getElementById('theme');
  const dialog = document.getElementById('confirm');
  const status = document.getElementById('notice');
  const key = 'moments.album-study.v2';
  const legacyKey = 'moments.album-study.v1';
  const images = {
    'snow-ducks':'../assets/snow-ducks.webp', blocks:'../assets/blocks.webp', tangerine:'../assets/tangerine.webp',
    diary:'../assets/icons/diary.webp', month:'../assets/icons/month.webp',
    family:'../assets/icons/family.webp', write:'../assets/icons/write.webp', camera:'../assets/icons/camera.webp'
  };
  // Warm both layouts with the same images before the timed task.
  Object.values(images).forEach(src => { new Image().src = src; });
  let canStore = true;
  let rows = [];
  let legacyRows = [];
  let state;
  let timer;
  let stoppedAt;
  let entered = false;
  let savedScroll = [];
  function notify(message) {
    clearTimeout(timer);
    status.textContent = message;
    timer = setTimeout(() => { status.textContent = ''; }, 3600);
  }
  function readRows() {
    if (!canStore) return rows;
    try {
      return Study.storedRows(JSON.parse(localStorage.getItem(key) ?? '[]'));
    } catch {
      // Never overwrite an unreadable report or touch other applications' keys.
      canStore = false;
      return rows;
    }
  }
  function finish(completed) {
    const result = Study.row(state, completed ? performance.now() : stoppedAt, completed);
    rows = [...readRows(), result];
    if (canStore) {
      try { localStorage.setItem(key, JSON.stringify(rows)); }
      catch { canStore = false; }
    }
    reset('done',completed);
  }
  function reset(step = 'intro', completed = false) {
    rows = readRows();
    state = Study.fresh(Study.orderFor(rows));
    state.step = step;
    state.completed = completed;
    entered = false;
    savedScroll = [];
    render();
  }
  function download(legacy = false) {
    const link = document.createElement('a');
    const blob = new Blob([Study.csv(legacy ? legacyRows : rows)], {type:'text/csv;charset=utf-8'});
    link.href = URL.createObjectURL(blob);
    link.download = legacy ? 'Moments-앨범-사용성-이전-가족.csv' : 'Moments-앨범-사용성-나만보기.csv';
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 5000);
  }
  const img = (id, cls = '') => `<img class="${cls}" src="${images[id]}" alt="">`;
  const btn = (action, text, cls = '', enabled = true) =>
    `<button class="btn ${cls}" data-do="${action}" ${enabled ? '' : 'disabled'}>${text}</button>`;
  const title = text => `<h1 tabindex="-1">${text}</h1>`;
  const card = body => `<section class="study-card spaced">${body}</section>`;
  const caption = text => `<p class="quiet">${text}</p>`;
  const next = (text, enabled = true) => btn('next', text, 'major center', enabled);
  const badge = text => `<div class="badge">${text}</div>`;
  const answer = (name, index, label, checked, multi = false) =>
    `<button class="study-answer ${multi ? 'multi' : ''}" aria-pressed="${checked}" data-do="${name}:${index}">${label}</button>`;
  function answers(name, prompt, options, selected, grid = false) {
    const multi = Array.isArray(selected);
    return `<fieldset><legend>${prompt}</legend><div class="${grid ? 'study-grid' : 'spaced-answers'}">${
      options.map((label, i) => answer(name, i, label, multi ? selected.includes(label) : selected === i, multi)).join('')
    }</div></fieldset>`;
  }
  function task(icon, step, heading, info, body) {
    return `<div class="research-layout">
      <aside class="task-note">
        ${badge(img(icon) + step)}${title(heading)}${info}
      </aside>
      <section class="phone-shell" aria-label="Moments 예시 화면" tabindex="0">${body}</section>
    </div>`;
  }
  const warning = () => canStore ? '' :
    caption('이 브라우저에서는 기존 기록을 읽거나 새 기록을 저장할 수 없어요. 이 창을 닫기 전에 진행자 기록에서 결과표(CSV)를 받아 주세요.');
  function intro() {
    return card(`<div class="welcome-art" aria-hidden="true">${img('diary')}${img('month')}${img('family')}</div>
      ${title('두 가지 앨범을 써 보세요')}
      ${caption('두 앨범에서 일기를 찾고 예시 사진으로 새 글을 남겨 보세요. 실제 아이 사진이나 이름은 필요 없어요. 언제든 그만두셔도 됩니다.')}
      ${answers('age','연령대를 골라 주세요',Study.ages,Study.ages.indexOf(state.age),true)}
      ${caption('연령대, 고른 답, 과제 결과와 첫 화면에서 일기를 찾은 경로와 시간을 이 브라우저에만 기록해요. 진행자가 결과표(CSV)를 내려받거나 기록을 지울 수 있어요.')}
      ${warning()}
      ${next('기록에 동의하고 시작', Boolean(state.age))}`);
  }
  function motive() {
    return card(`${title('한 달 뒤에 어떤 순간을 다시 보고 싶으세요?')}
      ${caption('먼저 떠올려 보고 가까운 답을 하나만 골라 주세요.')}
      ${answers('motive','다시 보고 싶은 순간',Study.motives,Study.motives.indexOf(state.motive))}
      ${next('다음', Boolean(state.motive))}`);
  }
  const roundLabel = () => ['첫 번째 앨범', '두 번째 앨범'][state.round];
  const searchTask = '12월에 가장 먼저 쓴 일기를 열어 보세요.';
  function ready() {
    return card(`${badge(roundLabel())}${title(searchTask)}
      ${caption(state.round ? '같은 일기가 다른 화면에 있어요. 다시 한번 찾아보세요.' :
      '앨범을 열면 시간을 재기 시작해요. 평소처럼 천천히 둘러보세요.')}
      ${next('앨범 열기')}`);
  }
  function comparison() {
    const index = state.trialChoice ? [...state.order, ...Study.preference.slice(2)].indexOf(state.trialChoice) : -1;
    return card(`${title('두 화면은 어떠셨어요?')}
      ${answers('preference','다시 쓴다면 어느 쪽을 고르시겠어요?',Study.preference,index,true)}
      ${answers('reason','그렇게 고른 이유는 무엇인가요?',Study.reasons,Study.reasons.indexOf(state.reason))}
      ${next('사진으로 일기 쓰기', Boolean(state.trialChoice && state.reason))}`);
  }
  function chips(multiple) {
    return `<div class="chipset" data-mode="${multiple ? 'multi' : 'single'}">${Study.kids.map((name,id) =>
      multiple && !id ? '' : `<button class="chip" data-do="${multiple ? 'kid' : 'filter'}:${id}"
        aria-pressed="${multiple ? state.kids.includes(id) : state.filter === id}">
        ${id ? `<span class="dot kid${id}"></span>` : ''}${name}</button>`).join('')}</div>`;
  }
  const names = ids => ids.map(id => Study.kids[id]).join(' · ');
  function tile(entry, stamp, route) {
    return `<button class="tile" data-do="open:${entry.id}:${route}">
      <span class="hero ${entry.photo ? '' : 'empty-tile'}">${img(entry.photo || 'diary')}</span>
      <span class="stamp">${stamp} · ${entry.day}일</span><strong>${entry.title}</strong></button>`;
  }
  function list(entries, route) {
    return entries.map(e => `<button class="summary-item" data-do="open:${e.id}:${route}">
      ${e.photo ? img(e.photo,'thumb') : `<span class="avatar">${img('diary')}</span>`}
      <span class="grow"><small>${e.day}일 · ${e.author} · ${names(e.kids)}${e.private ? ' · 나만 보기' : ''}</small>
      <strong>${e.title}</strong></span><span aria-hidden="true">›</span></button>`).join('');
  }
  function calendar(entries) {
    const headings = Array.from('일월화수목금토', d => `<span class="dow">${d}</span>`).join('');
    const days = Array.from({length:31}, (_, i) => {
      const day = i + 1;
      const entriesOfDay = entries.filter(e => e.day === day);
      const withPhoto = entriesOfDay.find(e => e.photo);
      const cls = withPhoto ? 'day-photo' : entriesOfDay.length ? 'mark' : '';
      return `<button class="day ${cls} ${day === 16 ? 'now' : ''}" data-do="day:${day}"
        aria-label="12월 ${day}일, 일기 ${entriesOfDay.length}개" ${day > 16 ? 'disabled' : ''}>
        ${withPhoto ? img(withPhoto.photo) : ''}${day}</button>`;
    }).join('');
    return `<div class="calendar-clip"><div class="calendar">${headings}<span></span><span></span>${days}</div></div>`;
  }
  function month(entries) {
    const showPair = state.step !== 'search' || state.order[state.round] === 'A';
    const days = new Set(entries.map(e => e.day)).size;
    return `<div class="spread"><h2>돌아보기</h2>${state.step === 'viewer' ? badge('할머니 · 읽기 전용') : ''}</div>
      ${chips(false)}<div class="month-head"><h2>2026년 12월</h2></div>
      <div class="month-stats">${img('diary')}<span><b>${days}일</b> 동안 남긴 <b>일기 ${entries.length}개</b></span></div>
      ${showPair && entries.length ? `<div class="pair ${entries.length === 1 ? 'single' : ''}">
        ${tile(entries.at(-1), entries.length === 1 ? '이달의 기록' : '첫 기록', 'first')}
        ${entries.length > 1 ? tile(entries[0], '최근 기록', 'last') : ''}</div>` : ''}
      <h3 class="calendar-line">사진 달력</h3>${calendar(entries)}
      <h3 class="section-title">이달의 일기</h3>${list(entries, 'list')}`;
  }
  const back = label => `<button class="back" data-do="back"><span aria-hidden="true">‹</span>${label}</button>`;
  function albumBody() {
    const entries = Study.entries(state);
    if (state.detail) {
      const e = entries.find(item => item.id === state.detail);
      return `${back(state.daily ? '이날의 일기' : '앨범으로')}
        ${e.photo ? `<div class="hero detail-hero">${img(e.photo)}</div>` : ''}
        <div class="detail-head"><small>12월 ${e.day}일 · ${e.author} · ${names(e.kids)}</small>
          <h2>${e.title}</h2>${badge(e.private ? '나만 보기' : '가족')}</div>
        <p class="article">${e.text}</p>
        <div class="actions">${state.step === 'siblings' && state.openedKids.length < 2 && !Study.missingChild(state) ?
          btn('back','돌아가서 더 찾기','tonal') : btn('next','다음으로')}</div>`;
    }
    if (state.daily) {
      const items = entries.filter(e => e.day === state.daily);
      return `${back('앨범으로')}<h2>12월 ${state.daily}일</h2>
        ${items.length ? list(items,'calendar') : caption('이날은 일기가 없어요.')}`;
    }
    return month(entries);
  }
  function album() {
    const instructions = caption('찾은 글을 열고 다음으로 넘어가세요. 찾기 어려우면 건너뛰셔도 돼요.');
    const skip = btn('skip','이 과제 건너뛰기','text');
    if (state.step === 'siblings') {
      const missing = Study.missingChild(state);
      if (missing) {
        return task('month','다시 찾기','한 아이의 앨범에만 일기가 있어요.',
          caption(`저장할 때 ${names(state.saved.kids)}만 골랐어요. ${Study.kids[missing]}의 앨범에는 이 글이 없어요. 더 찾아보거나 다음 과제로 넘어가세요.`) +
          btn('skip','다음 과제로 넘어가기','tonal'), albumBody());
      }
      return task('month','다시 찾기','‘같이 만든 집’을 하루와 윤슬의 앨범에서 각각 열어 보세요.',
        caption(`두 아이 중 ${state.openedKids.length}명의 앨범에서 열었어요.`) +
        (state.openedKids.length === 2 ? next('다음으로') : skip), albumBody());
    }
    if (state.step === 'viewer') {
      return task('family','할머니 화면','할머니가 볼 수 있는 12월 첫 일기를 열어 보세요.',instructions + skip, albumBody());
    }
    return task('month', roundLabel(), searchTask, instructions + skip, albumBody());
  }

  function scopePicker() {
    return `<fieldset><legend>공개 범위</legend>
      <div class="study-grid">${Study.scopes.map((label, index) => answer('scope',index,label,state.scope === index)).join('')}</div>
    </fieldset>`;
  }
  function write() {
    const photos = Study.photos.map((photo, i) => `<button data-do="photo:${i}" aria-pressed="${photo === state.photo}">
      ${img(photo)}${Study.titles[i]}</button>`).join('');
    const dates = [14,15,16].map(day => `<button data-do="date:${day}" aria-pressed="${day === state.day}">
      ${day}일${day === 16 ? ' · 오늘' : ''}</button>`).join('');
    return task('camera','일기 쓰기','어제 찍은 블록 사진으로 두 아이의 일기를 남겨 보세요.',
      caption('오늘은 12월 16일이에요. 예시 사진과 한마디를 하나씩 고르세요.'),
      `<div class="spaced">
        <h2>같이 만든 집</h2>
        <fieldset><legend>12월</legend><div class="date-grid">${dates}</div></fieldset>
        <fieldset><legend>사진</legend><div class="photo-grid">${photos}</div></fieldset>
        ${answers('note','한마디',Study.notes,Study.notes.indexOf(state.note))}
        <fieldset><legend>누가 나온 일기인가요?</legend>${chips(true)}</fieldset>
        ${scopePicker()}
        <div class="saving">${next('저장 전 확인',Boolean(state.kids.length && state.photo && state.note))}</div>
      </div>`);
  }
  const preview = () => `<div class="preview-line">${img(state.photo)}
    <span class="grow"><small>12월 ${state.day}일 · ${names(state.kids)}</small><strong>같이 만든 집</strong></span></div>`;
  function predict() {
    return card(`${badge('저장하기 전')}
      ${title('이대로 저장하면 지금 누가 볼 수 있을까요?')}
      ${preview()}<p>선택한 공개 범위　<strong>${Study.scopes[state.initialScope]}</strong></p>
      ${answers('prediction','예상한 답을 하나 골라 주세요',Study.before,state.prediction)}
      ${next('다음',state.prediction !== null)}`);
  }
  function save() {
    return task('write','일기 저장','이 일기를 나만 볼 수 있게 저장해 보세요.',
      caption('저장하면 예시 앨범에 일기가 생겨요.'),`<div class="spaced">
      ${preview()}<p class="static-note">${state.note}</p>${scopePicker()}
      ${next(state.scope === 0 ? '나만 보기로 저장' : '가족 일기에 저장')}</div>`);
  }
  function reopen() {
    return card(`${badge('일기를 저장했어요')}${title('앱을 다시 열어 보세요.')}
      ${caption('예시 화면에서 앱을 닫았다 여는 과정을 체험합니다. 브라우저는 닫지 마세요.')}
      ${preview()}${next('앱 다시 열기')}`);
  }
  function invited() {
    return card(`${badge('가족 초대 후')}${title('할머니는 어떤 일기를 볼 수 있을까요?')}
      ${caption('관리자가 할머니를 읽기 전용 가족으로 승인했어요. 원래 있던 가족 일기와 방금 저장한 ‘같이 만든 집’을 생각해 보세요.')}
      ${answers('invitedPrediction','예상한 답을 하나 골라 주세요',Study.after,state.invitedPrediction)}
      ${next('할머니 화면 보기',state.invitedPrediction !== null)}`);
  }
  function feedback() {
    return card(`${title('어디에서 막히셨나요?')}
      ${answers('obstacle','해당하는 단계를 모두 골라 주세요',Study.obstacles,state.difficulties,true)}
      ${next('기록하고 마치기', Boolean(state.difficulties.length))}`);
  }
  function done() {
    return card(`${title('응답을 기록했어요.')}
      ${caption('참여해 주셔서 고맙습니다. 진행자에게 화면을 돌려주세요.')}
      ${state.completed ? `<details class="study-info"><summary>진행자 안내</summary>
        ${caption('앱과 같이 새 글은 ‘나만 보기’로 시작해요. 참여자가 ‘가족’을 직접 고르는지, 저장 전과 초대 후에 누가 볼지 정확히 예상하는지 확인하세요.')}
      </details>` : ''}
      ${warning()}${btn('reset','다음 참여자','tonal')}`);
  }
  function distribution(labels, field, multiple = false) {
    return `<div class="distribution">${labels.map(label => {
      const count = rows.filter(r => multiple ? r[field].split(' · ').includes(label) : r[field] === label).length;
      return count || field === 'age' ? `<span class="pill">${label}　${count}</span>` : '';
    }).join('') || '<small>아직 응답이 없어요.</small>'}</div>`;
  }
  function previousRecords() {
    try {
      legacyRows = Study.storedRows(JSON.parse(localStorage.getItem(legacyKey) ?? '[]'), true);
    } catch {
      legacyRows = [];
      return caption('이전 조사 기록을 읽을 수 없어 그대로 두었어요.');
    }
    if (!legacyRows.length) return '';
    return `<h2>이전 조사 · 기본값 ‘가족’ · ${legacyRows.length}건</h2>
      ${caption('이전 응답은 위 집계에서 제외했어요. 두 조사 결과표를 따로 분석하세요.')}
      <div class="actions">${btn('csv-legacy','이전 결과표(CSV) 받기','tonal')}
        ${btn('clear-legacy','이전 기록 지우기','line')}</div>`;
  }
  function records() {
    const comparison = Object.keys(Study.labels).map(variant => {
      const stats = Study.summarize(rows,variant);
      return `<tr><th scope="row">${variant} · ${Study.labels[variant]}</th>
        <td>${stats.successes} / ${stats.count}</td><td>${stats.mean === null ? '—' : stats.mean + '초'}</td></tr>`;
    }).join('');
    const targets = {saved:'지난날 두 아이의 사진 일기 비공개 저장', children:'두 아이의 앨범에서 같은 글 열기',
      viewer:'할머니 화면에서 가족의 첫 일기 열기',beforeMatch:'저장 전 예상과 일치',afterMatch:'초대 후 예상과 일치'};
    const results = Object.keys(targets).map(field => {
      const total = rows.filter(r => Boolean(r[field])).length;
      const count = rows.filter(r => ['일치','성공'].includes(r[field])).length;
      return `<tr><th scope="row">${targets[field]}</th><td>${count} / ${total}</td></tr>`;
    }).join('');
    const mismatch = rows.filter(r => [r.beforeMatch,r.afterMatch].includes('불일치')).length;
    const finished = rows.filter(r => !r.stop).length;
    const stops = [...new Set(rows.map(r => r.stop).filter(Boolean))];
    return `<section class="study-card spaced study-records">
      ${title('진행자 기록')}
      ${caption('새 글을 ‘나만 보기’로 시작한 조사만 집계해요. 결과표에서 기본값, 저장 전 선택, 최종 공개 범위를 구분해 보세요.')}
      ${caption('같은 기기의 같은 파일에서 한 번에 한 명씩 진행해 주세요. 매번 첫 화면이 바뀝니다. 예시 사진으로 하는 과제이므로 실제 앱 재방문율은 알 수 없어요.')}
      ${warning()}<div class="distribution">${badge('다음 순서　' + [...state.order].join(' → '))}
        ${badge('완료 ' + finished + '건')}${badge('중단 ' + (rows.length - finished) + '건')}</div>
      <div class="actions">${btn('reset','시작 화면으로')}${btn('csv','결과표(CSV) 받기','tonal',Boolean(rows.length))}
        ${btn('clear','기록 초기화','line',Boolean(rows.length))}</div>
      <h2>연령대별 참여 인원</h2>${distribution(Study.ages,'age')}
      <h2>처음 본 화면에서 첫 일기 열기</h2>
      <table><thead><tr><th scope="col">첫 화면</th><th scope="col">성공 / 시도</th><th scope="col">성공 평균</th></tr></thead>
        <tbody>${comparison}</tbody></table>
      ${caption('첫 화면을 연 시점부터 월초 원문을 처음 열 때까지 잽니다. 건너뛰거나 중단한 시도는 성공 횟수와 평균 시간에서 제외해요.')}
      <h2>과제별 결과</h2>
      <table><thead><tr><th scope="col">과제</th><th scope="col">성공 / 결과가 있는 응답</th></tr></thead>
        <tbody>${results}</tbody></table>
      ${mismatch ? caption(`${mismatch}건에서 보일 거라고 예상한 글과 예시 화면의 공개 범위가 달랐어요. 기본 공개 범위와 저장 버튼 문구를 확인하세요.`) : ''}
      <h2>한 달 뒤 다시 보고 싶은 순간</h2>${distribution(Study.motives,'motive')}
      <h2>다시 쓰고 싶은 화면</h2>${distribution(['A','B',...Study.preference.slice(2)],'preference')}
      <h2>고른 이유</h2>${distribution(Study.reasons,'reason')}
      <h2>어려웠던 단계</h2>${distribution(Study.obstacles,'difficulty',true)}
      ${stops.length ? '<h2>중단한 단계</h2>' + distribution(stops,'stop') : ''}
      ${previousRecords()}
    </section>`;
  }

  const screens = {intro, motive, ready, search:album, choice:comparison, write, predict, save, reopen,
    siblings:album, invited, viewer:album, feedback, done, records};
  const currentScroll = () => ({page:window.scrollY, phone:study.querySelector('.phone-shell')?.scrollTop || 0,
    calendar:study.querySelector('.calendar-clip')?.scrollLeft || 0,
    focus:document.activeElement?.dataset.do});
  function render(position) {
    study.innerHTML = screens[state.step]();
    manage.textContent = state.step === 'records' ? '시작 화면' : entered ? '그만하기' : '진행자 기록';
    const phone = study.querySelector('.phone-shell');
    const calendarClip = study.querySelector('.calendar-clip');
    if (phone) phone.scrollTop = position?.phone || 0;
    if (calendarClip) calendarClip.scrollLeft = position?.calendar || 0;
    window.scrollTo(0,position?.page || 0);
    const focused = position?.focus && [...study.querySelectorAll('[data-do]')].find(e => e.dataset.do === position.focus);
    (focused || study.querySelector('h1')).focus({preventScroll:true});
  }
  function advance(now, skipped) {
    savedScroll = [];
    switch (state.step) {
      case 'intro':
        entered = true;
        state.step = 'motive';
        break;
      case 'motive': state.step = 'ready'; break;
      case 'ready': Study.start(state,now); break;
      case 'search': case 'siblings': case 'viewer':
        Study.advanceAlbum(state,now,skipped);
        break;
      case 'choice': state.step = 'write'; break;
      case 'write':
        state.initialScope = state.scope;
        state.step = 'predict';
        break;
      case 'predict': state.step = 'save'; break;
      case 'save': Study.save(state); break;
      case 'reopen': state.step = 'siblings'; break;
      case 'invited': state.step = 'viewer'; break;
      case 'feedback': finish(true); return;
    }
    render();
  }
  function toggle(items, value) {
    return items.includes(value) ? items.filter(item => item !== value) : [...items, value];
  }
  function select(action, index) {
    switch (action) {
      case 'age': state.age = Study.ages[index]; break;
      case 'motive': state.motive = Study.motives[index]; break;
      case 'preference':
        state.trialChoice = state.order[index] || Study.preference[index];
        break;
      case 'reason': state.reason = Study.reasons[index]; break;
      case 'filter': state.filter = index; break;
      case 'kid': state.kids = toggle(state.kids,index); break;
      case 'photo': state.photo = Study.photos[index]; break;
      case 'date': state.day = index; break;
      case 'note': state.note = Study.notes[index]; break;
      case 'scope': case 'prediction': case 'invitedPrediction': state[action] = index; break;
      case 'obstacle': {
        const option = Study.obstacles[index];
        const none = Study.obstacles.at(-1);
        if (option === none) state.difficulties = state.difficulties.includes(none) ? [] : [none];
        else state.difficulties = toggle(state.difficulties.filter(item => item !== none),option);
        break;
      }
    }
  }
  function ask(clear, legacy = false) {
    if (!clear) stoppedAt = performance.now();
    dialog.innerHTML = clear ?
      `<h2 id="confirm-title">${legacy ? '이전 조사(가족)' : '현재 조사(나만 보기)'} 기록 ${legacy ? legacyRows.length : rows.length}건을 지울까요?</h2>
        <p>지운 기록은 되돌릴 수 없어요. 내려받은 결과표(CSV)는 그대로 남아요.</p>
        <div class="actions">${btn('cancel','취소','tonal')}${btn(legacy ? 'delete-legacy' : 'delete','이 조사 기록 지우기','danger')}</div>` :
      `<h2 id="confirm-title">여기서 그만할까요?</h2>
        <p>지금까지의 답과 멈춘 단계를 남길 수 있어요. 기록하지 않고 끝내도 괜찮아요.</p>
        <div class="actions">${btn('cancel','계속하기','tonal')}${btn('partial','여기까지 기록')}
        ${btn('discard','기록하지 않고 끝내기','text')}</div>`;
    dialog.showModal();
  }
  function setTheme(dark) {
    document.documentElement.classList.toggle('dark',dark);
    theme.setAttribute('aria-pressed', String(dark));
    theme.textContent = dark ? '☀' : '☾';
  }
  theme.addEventListener('click', () => setTheme(!document.documentElement.classList.contains('dark')));
  manage.addEventListener('click', () => {
    if (entered) ask(false);
    else reset(state.step === 'records' ? 'intro' : 'records');
  });
  dialog.addEventListener('click', event => {
    const action = event.target.closest('button')?.dataset.do;
    if (!action) return;
    dialog.close();
    if (action === 'partial') finish(false);
    if (action === 'discard') reset();
    if (action === 'delete' || action === 'delete-legacy') {
      const legacy = action === 'delete-legacy';
      if (canStore || legacy) {
        const target = legacy ? legacyKey : key;
        try {
          const latest = Study.storedRows(JSON.parse(localStorage.getItem(target) ?? '[]'), legacy);
          if (JSON.stringify(latest) !== JSON.stringify(legacy ? legacyRows : rows)) {
            reset('records');
            return notify('기록이 바뀌었어요. 건수를 다시 확인해 주세요.');
          }
          localStorage.removeItem(target);
        } catch { notify('기록을 지울 수 없어요. 브라우저 설정을 확인해 주세요.'); return; }
      }
      if (legacy) legacyRows = []; else rows = [];
      reset('records');
      notify(legacy ? '이전 조사 기록을 지웠어요.' : '현재 조사 기록을 지웠어요.');
    }
  });
  study.addEventListener('click', event => {
    const button = event.target.closest('[data-do]');
    if (!button || button.disabled) return;
    const now = performance.now();
    const [action, arg, route] = button.dataset.do.split(':');
    const position = currentScroll();
    if (action === 'next' || action === 'skip') return advance(now, action === 'skip');
    if (action === 'reset') return reset();
    if (action === 'csv' || action === 'csv-legacy') return download(action === 'csv-legacy');
    if (action === 'clear' || action === 'clear-legacy') return ask(true, action === 'clear-legacy');
    if (action === 'back') {
      if (state.detail) state.detail = null;
      else state.daily = null;
      return render(savedScroll.pop());
    }
    if (action === 'day' || action === 'open') {
      savedScroll.push(position);
      if (action === 'day') {
        const items = Study.entries(state).filter(entry => entry.day === Number(arg));
        if (items.length === 1) Study.open(state,items[0].id,'달력',now);
        else state.daily = Number(arg);
      } else {
        const paths = {first:'첫 기록',last:'최근 기록',list:'목록',calendar:'달력'};
        Study.open(state,arg,paths[route],now);
      }
      return render();
    }
    select(action,Number(arg));
    render(position);
  });
  setTheme(window.matchMedia('(prefers-color-scheme: dark)').matches);
  reset();
})();
