'use strict';
// Local design prototype. Only in-memory sample content, no device APIs.
const root = document.querySelector('#root');
const notice = document.querySelector('#notice');
const weekdays = [...'일월화수목금토'];
const children = ['하루','윤슬'];
const photos = {
  'snow-ducks': ['눈오리 세 마리', '노란 모자를 쓴 아이와 나란히 놓인 눈오리 세 마리', '하루가 눈오리를 셋이나 만들었어. 큰 건 엄마 거고 작은 건 윤슬이 거래.', '하루가 눈오리 세 마리를 나란히 놓았다. 제일 큰 건 엄마 거고, 작은 건 윤슬이 거란다.'],
  tangerine: ['귤 한 송이', '접시 위에 꽃처럼 펼친 귤 조각', '하루가 귤로 꽃을 만들고 가운데 블루베리를 올렸어.', '하루가 귤을 한 조각씩 둥글게 놓았다. 한가운데 블루베리를 얹으니 귤꽃이 피었다.'],
  blocks: ['맨 위엔 빨간 지붕', '나무 블록 탑 위에 빨간 지붕을 올리는 손', '윤슬이가 블록을 높이 쌓고 꼭대기에 빨간 지붕을 올렸어.', '윤슬이가 블록을 차곡차곡 쌓았다. 마지막으로 빨간 지붕을 올려 높은 집을 완성했다.']
};
const initialEntries = [
  [15, 'snow-ducks', '눈오리 세 마리', '하루가 눈오리 세 마리를 줄 세웠다. 제일 작은 오리는 동생 거라며 윤슬이 장갑 옆에 살며시 놓아줬다.', [0,1], '엄마', '오후 3:24'],
  [15, '', '오늘의 한마디', '“아빠, 눈은 구름이 보낸 편지야?”', [0], '아빠', '오전 9:10'],
  [12, '', '혼자 신은 양말', '양쪽 색은 다르지만 오늘은 윤슬이가 혼자 신었다.', [1], '엄마','오전 8:20'],
  [10, 'blocks', '맨 위엔 빨간 지붕', photos.blocks[3], [1], '아빠','오후 4:05'],
  [7, '', '먼저 잠든 날', '집이 조용해지고 나서야 나도 잠깐 앉았다.', [0,1], '엄마', '오후 9:34', true],
  [5, '', '도서관 가는 길', '오늘은 둘이 한 권씩 골라서 끝까지 들고 왔다.', [0,1], '아빠', '오후 1:46'],
  [1, 'tangerine', '귤 한 송이', photos.tangerine[3], [0], '엄마','오전 10:20']
];
const scenarioNames = {
  home:['우리 일기','auto_stories'], photo:['사진 선택','photo_camera'], voice:['말로 기록','mic'],
  transcribe:['말 확인','edit_note'], consent:['AI 동의','shield'], draft:['AI 초안','auto_awesome'],
  quick:['바로 저장','draw'], month:['월간 앨범','calendar_month'], family:['가족 관리','group'],
  invite:['가족 초대','person_add'], viewer:['읽기 전용','visibility'], offline:['연결 끊김','wifi_off'],
  limit:['한도 소진','timer'], denied:['권한 거절','lock'], empty:['빈 달','calendar_today'], start:['처음 시작','sunny'],
  revisit:['한 달 뒤','auto_stories'], unshare:['공개 취소','lock'],
  calendar:['달력만 보기','calendar_month'], failed:['AI 실패','error']
};
const boards = [
  ['주요 화면', [['home','가족이 함께 쓴 일기'],['draft','말을 다듬은 AI 초안'],['month','한 달 돌아보기']]],
  ['기록 과정', [['photo','사진 한 장 고르기'],['voice','그날의 이야기 들려주기'],['transcribe','보낼 내용 확인하기']]],
  ['가족 공유', [['family','우리 가족 관리'],['invite','역할을 정해 초대하기'],['viewer','읽기 전용 가족의 일기']]],
  ['예외 상황', [['consent','보낼 범위 선택하기'],['offline','연결 없이 기록하기'],['limit','한도를 다 쓴 뒤 직접 저장']]]
];
const studio = {mode:'board',board:0,scenario:'home',wide:false};
let state;
let noticeTimer;
let voiceTimer;
let jobTimer;
let nextId = 100;
const esc = value => String(value ?? '').replace(/[&<>"']/g, c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'})[c]);
const icon = (name,size=24) => {
  if (!SYMBOLS[name]) throw new Error(`Unknown symbol ${name}`);
  return `<svg class="sym" aria-hidden="true" focusable="false" width="${size}" height="${size}" viewBox="${name.startsWith('auto_awesome')?'0 0 24 24':'0 -960 960 960'}"><path d="${SYMBOLS[name]}"/></svg>`;
};
// Only high-level destinations and creation actions get illustrated alternatives.
// Keep the original icon and the visible label together so comparing styles never resets an editor.
const motif=(key,symbol,size=24)=>key
  ?`<span aria-hidden="true" class="motif motif-${key}">${icon(symbol,size)}</span>`
  :icon(symbol,size);
const creationArt={new:'write',camera:'camera',mic:'mic',grant:'mic',generate:'magic',quick:'write'};
const pageArt={home:'diary',month:'month',family:'family'};
function mark(){
  return `<svg aria-hidden="true" class="flower" viewBox="0 0 40 40">${Array.from({length:8},(_,i)=>`<ellipse fill="#eba138" cx="20" cy="10" rx="5" ry="9.8" transform="rotate(${i*45} 20 20)"/>`).join('')}<circle fill="var(--paper)" cx="20" cy="20" r="6.1"/><circle fill="var(--primary)" cx="20" cy="20" r="3.4"/></svg>`;
}
const wordmark = (cls='wordmark') => `<span class="${cls}">${mark()}Moments</span>`;
const ib = (sym,label,action,cls='')=>`<button class="ib ${cls}" aria-label="${esc(label)}" title="${esc(label)}" data-do="${action}">${motif(creationArt[action],sym)}</button>`;
const btn = (label,action,sym='',cls='')=>`<button class="btn ${cls}" data-do="${action}">${sym?motif(creationArt[action],sym,21):''}${esc(label)}</button>`;
const badge = (label,cls='',sym='')=>`<span class="badge ${cls}">${sym?icon(sym,15):''}${esc(label)}</span>`;
const note = (sym,title,body,cls='')=>`<div class="note ${cls}">${icon(sym,21)}<div>${title?`<strong>${esc(title)}</strong>`:''}${esc(body)}</div></div>`;
const hero = (name,cls='',overlay='')=>`<span class="hero hero-${name} ${cls}"><img src="assets/${name}.webp" alt="${esc(photos[name][1])}">${overlay}</span>`;
const avatar = (who,mini=false)=>`<span aria-hidden="true" class="avatar ${who==='엄마'?'gold':who==='아빠'?'':'peach'} ${mini?'mini':''}">${esc(who.slice(0,1))}</span>`;
const labelKids = arr=>arr.map(i=>state.kids[i]).join(' · ');
const div = '<span class="divider"></span>';
const heading = (title,text='')=>`<div class="intro"><h2 class="big">${esc(title)}</h2>${text?`<p>${esc(text)}</p>`:''}</div>`;
const row = (sym,title,detail,action,value='',cls='')=>{
  const tag=action?'button':'div';
  return `<${tag} class="${action?'list-row':'meta-row'} ${cls}" ${action?`data-do="${action}"`:''}>${sym?icon(sym,22):''}<span class="grow"><strong>${esc(title)}</strong>${detail?`<small>${esc(detail)}</small>`:''}</span>${value?`<span class="value">${esc(value)}</span>`:''}${action?icon('chevron_right',20):''}</${tag}>`;
};
const choice=(label,detail,action,selected)=>`<button class="list-row" data-do="${action}" aria-pressed="${selected}">${icon(selected?'radio_button_checked':'radio_button_unchecked')}<span class="grow"><strong>${esc(label)}</strong><small>${esc(detail)}</small></span></button>`;
const samples = () => initialEntries.map(([d,pic,title,text,kids,writer,time,priv=false],id)=>({id,date:`2026-12-${String(d).padStart(2,'0')}`,pic,title,text,kids:[...kids],writer,time,priv}));
const standardDay='2026-12-16';
const exampleMonthlyLimit=3;
const dateParts=d=>d.split('-').map(Number);
const exampleQuota=()=>`예시 · 이번 달 ${exampleMonthlyLimit}회 중 ${state.remaining}회 남음 · ${dateParts(state.today)[1]%12+1}월 1일 갱신 (한국 시간)`;
const dateObj=d=>new Date(`${d}T12:00:00Z`);
const offset=(d,i)=>new Date(+dateObj(d)+i*86400000).toISOString().slice(0,10);
const dayLabel=d=>`${+d.slice(5,7)}월 ${+d.slice(8)}일 ${weekdays[dateObj(d).getUTCDay()]}요일`;
const monthLabel=d=>`${+d.slice(0,4)}년 ${+d.slice(5,7)}월`;
function example(name) {
  const data = {page:name,today:standardDay,modal:'',entries:samples(),kids:[...children],members:[['엄마','관리자'],['아빠','보호자'],['할머니','읽기 전용']],filter:-1,
    person:name==='viewer'?'할머니':'엄마',date:'2026-12-15',month:'2026-12',selected:0,from:'home',hidden:[],
    consent:name==='draft',offline:name==='offline',limit:name==='limit',remaining:name==='limit'?0:exampleMonthlyLimit,denied:name==='denied',role:'읽기 전용',
    compose:{date:'2026-12-15',pic:'tangerine',text:photos.tangerine[2],draft:photos.tangerine[3],kids:[0],priv:true,original:photos.tangerine[2]},
    perPerson:{},invites:[],nextInvite:0,solo:name==='start',saved:false};
  if(['voice','quick'].includes(name)) data.compose.text='';
  if(name==='quick') data.compose.pic='';
  if(name==='viewer') data.page='home';
  if(name==='empty'){data.month='2026-11';data.page='month'}
  if(['limit','offline','denied'].includes(name)) data.page='transcribe';
  if(name==='consent'){data.page='transcribe';data.modal='consent'}
  if(name==='start'){data.kids=[];data.entries=[];data.members=[['엄마','관리자']];data.date=data.today}
  if(name==='revisit'){data.today=data.date='2027-01-03';data.month='2027-01';data.page='home'}
  if(name==='unshare'){data.offline=true;data.page='detail'}
  if(name==='calendar'){data.calendarOnly=true;data.page='month'}
  if(name==='failed'){data.failed=data.consent=true;data.page='transcribe'}
  return data;
}
const canWrite=()=>state.members.some(([name,role])=>name===state.person&&role!=='읽기 전용');
const isManager=()=>state.person==='엄마';
const own=entry=>canWrite()&&entry.writer===state.person;
const canEdit=entry=>own(entry)&&!entry.removing;
// Keep the older family copy visible to other accounts until a pending change reaches the server.
const published=e=>e?.previous || (e&&!e.priv&&!e.pending?e:null);
const editingPublished=()=>!!published(state.entries.find(e=>e.id===state.compose.edit));
const pendingRemoval=e=>e?.pending&&e.previous&&(e.priv||e.removing);
const previousVisible='서버에 반영될 때까지 가족에게 이전 글과 사진이 보여요.';
const familyEntries=()=>state.entries.map(published).filter(Boolean);
const myEntries=()=>state.entries.map(e=>own(e)?e:published(e)).filter(Boolean);
const pendingLabel=e=>e.removing?'삭제 대기':e.previous?'변경 대기':e.pending?'공유 대기':'';
function visible() {
  return myEntries().filter(e=>state.filter===-1||e.kids.includes(state.filter))
    .sort((a,b)=>b.date.localeCompare(a.date));
}
const monthEntries=()=>visible().filter(e=>e.date.startsWith(state.month)&&!state.hidden.includes(e.id));
function chips(multi=false) {
  const list=multi?state.kids:['전체',...state.kids];
  return `<div class="chipset" data-mode="${multi?'multi':'single'}" aria-label="아이 선택">${list.map((name,i)=>{
    const n=multi?i:i-1,active=multi?state.compose.kids.includes(n):state.filter===n;
    return `<button class="chip" data-do="${multi?'tag':'filter'}:${n}" aria-pressed="${active}">${active&&multi?icon('check',18):n>=0?`<span class="dot kid${n+1}"></span>`:''}${esc(name)}</button>`;
  }).join('')}</div>`;
}

const pages = [['home','일기','auto_stories'],['month','돌아보기','calendar_month'],['family','가족','group']];
function nav(rail=false) {
  const active=state.page==='detail'?state.from:state.page;
  return `<nav class="${rail?'rail':'tabs'}" aria-label="기본 메뉴">${rail?mark()+(canWrite()?ib('add','기록하기','new'):''):''}${pages.map(([key,label,sym])=>`<button class="dest" data-do="go:${key}" ${active===key?'aria-current="page"':''}><i>${motif(pageArt[key],sym+(active===key?'_fill1':''))}</i>${label}</button>`).join('')}</nav>`;
}
function shell(top,body,{tabs=false,foot='',fab=false,cls=''}={}) {
  return `<section class="app ${cls}"><div class="status" aria-hidden="true"><span class="time">10:08</span><span class="lens"></span>${icon(state.offline?'wifi_off':'wifi',16)}${icon('signal_cellular_alt',15)}${icon('battery_full',17)}</div>${top}
  <div class="scroll ${fab?'with-fab':''}">${body}</div>
  ${fab?btn('기록하기','new','add','fab'):''}${foot?`<div class="foot">${foot}</div>`:''}
  ${tabs?`<div class="nav">${nav()}<div class="gesture"></div></div>`:'<div class="gesture"></div>'}</section>`;
}
const bar=(title,trailing='',back='back',symbol='arrow_back')=>`<div class="topbar ${back?'back':''}">${back?ib(symbol,symbol==='close'?'닫기':'뒤로',back):''}<h2>${esc(title)}</h2>${trailing}</div>`;
const pad = inner=>`<div class="pad">${inner}</div>`;
const empty=(title,text,action='')=>`<div class="empty">${mark()}<h3>${esc(title)}</h3><p>${esc(text)}</p>${action}</div>`;
function byline(e) {
  return `<span class="byline">${avatar(e.writer,true)}<strong>${esc(e.writer)}${own(e)?' · 나':''}</strong>${div}${esc(e.time)}<span class="grow"></span>${badge(pendingLabel(e)||(e.priv?'나만 보기':'가족'),e.priv?'private':'grey',e.pending?'schedule':e.priv?'lock':'group')}</span>`;
}
function card(e) {
  const labels=`<span class="photo-badges">${e.kids.map(i=>badge(state.kids[i])).join('')}</span>`;
  return `<button class="feed-card" data-do="entry:${e.id}">${e.pic?hero(e.pic,'feed-photo',labels):''}<span class="entry-body">${e.pic?'':`<span class="row" style="margin-bottom:9px">${badge(labelKids(e.kids))}</span>`}<span class="entry-title">${esc(e.title)}</span>${e.text?`<span class="excerpt">${esc(e.text)}</span>`:''}${byline(e)}</span></button>`;
}
function recentAlbum(before) {
  const entries=visible().filter(e=>e.date<before&&!state.hidden.includes(e.id));
  const m=entries[0]?.date.slice(0,7);
  if(!m)return '';
  const count=entries.filter(e=>e.date.startsWith(m)).length;
  return btn(`${+m.slice(5)}월 일기 ${count}개 돌아보기`,`album:${m}`,'auto_stories','tonal center');
}
function pendingHelp(e,inDetail=false) {
  if(!e.pending||!own(e))return '';
  const info=e.previous?previousVisible:'이 글은 아직 가족에게 보이지 않아요.';
  const removal=pendingRemoval(e);
  const retryLabel=e.removing?'가족 글 삭제 재시도':'나만 보기로 전환 재시도';
  const hint=removal?(state.offline?'다시 연결되면 ':'')+(inDetail?'':'일기를 열고 ')+`‘${retryLabel}’를 눌러 확인해 주세요.`:
    state.offline?'다시 연결되면 공개 대상을 확인하고 보내 주세요.':'공개 대상을 확인하고 보내 주세요.';
  const message=note('schedule',pendingLabel(e)+' · '+e.title,info+' '+hint,'amber');
  if(state.offline)return message+btn('연결 복구 체험','online','sync','tonal center');
  if(removal&&!inDetail)return message;
  const label=removal?retryLabel:e.previous?'수정한 일기의 공개 대상 확인':'가족과 공유할지 확인';
  return message+btn(label,`retry:${e.id}`,removal?'sync':'group','tonal center');
}
function home() {
  const date=state.date;
  const start=offset(date,-dateObj(date).getUTCDay());
  const all=visible();
  const list=all.filter(e=>e.date===date);
  const week=Array.from({length:7},(_,i)=>{
    const d=offset(start,i);
    return `<button aria-label="${dayLabel(d)}${all.some(e=>e.date===d)?', 기록 있음':''}" class="day ${d===state.today?'now':''} ${all.some(e=>e.date===d)?'mark':''}" data-do="day:${d}" ${d>state.today?'disabled':''} aria-pressed="${d===date}"><span class="name">${weekdays[i]}</span>${+d.slice(8)}</button>`;
  }).join('');
  const top=`<div class="topbar">${wordmark()}<button class="date-jump" data-do="date">${monthLabel(date)}${icon('keyboard_arrow_down',19)}</button>${ib('settings','내 설정','settings')}</div>`;
  const filter=`<div class="feed-head"><div class="grow" style="overflow:hidden">${chips()}</div>${btn('오늘','today','','text')}</div>`;
  const summary=`<div class="feed-heading"><h3>${dayLabel(date)}</h3><span class="grow">${list.length?`${list.length}개`:''}</span>${canWrite()?'':badge('읽기 전용','sun','visibility')}</div>`;
  const body=filter+`<div class="week">${week}</div>`+pad(summary+
    (state.saved&&!list.some(e=>e.pending)?note('check_circle','기록을 저장했어요','아래에서 사진과 글을 확인하세요.'):'')+
    list.map(e=>pendingHelp(e)).join('')+
    (!list.length&&date===state.today?recentAlbum(date):'')+
    (list.length?list.map(card).join(''):empty('이날은 아직 기록이 없어요',canWrite()?'사진을 고르거나 짧은 한 줄을 남겨 보세요.':'가족이 함께 볼 수 있는 일기가 여기에 보여요.',canWrite()?btn('한 줄만 쓰기','write','','tonal'):btn('돌아보기','go:month','','tonal'))));
  return shell(top,body,{tabs:true,fab:canWrite()});
}
function calendar(month,items,action) {
  const [y,m]=dateParts(month);
  const first=new Date(Date.UTC(y,m-1,1)).getUTCDay();
  const count=new Date(Date.UTC(y,m,0)).getUTCDate();
  let html=weekdays.map(x=>`<span class="dow">${x}</span>`).join('')+'<span></span>'.repeat(first);
  for(let i=1;i<=count;i++) {
    const date=`${month}-${String(i).padStart(2,'0')}`;
    const todayItems=items.filter(e=>e.date===date),photograph=todayItems.find(e=>e.pic);
    const isFuture=date>state.today;
    html+=`<button class="day ${photograph?'day-photo':todayItems.length?'mark':''} ${date===state.today?'now':''}" data-do="${action}:${date}" aria-label="${dayLabel(date)}, 일기 ${todayItems.length}개" ${isFuture?'disabled':''}>${photograph?`<img alt="" src="assets/${photograph.pic}.webp">`:''}${i}</button>`;
  }
  return `<div class="calendar">${html}</div>`;
}
function monthHead(m,action='monthstep') {
  return `<div class="month-head"><h2>${monthLabel(m)}</h2><span class="grow"></span>${ib('chevron_left','이전 달',`${action}:-1`)}<button aria-label="다음 달" class="ib" data-do="${action}:1" ${m>=state.today.slice(0,7)?'disabled':''}>${icon('chevron_right')}</button></div>`;
}
function tile(e,title) {
  return `<button class="tile" data-do="entry:${e.id}">${e.pic?hero(e.pic):`<span class="hero empty-tile">${icon('edit_note',32)}</span>`}<span class="stamp">${title} · ${+e.date.slice(8)}일</span><strong>${esc(e.title)}</strong></button>`;
}
function tiny(e,action=`entry:${e.id}`) {
  return `<button class="summary-item" data-do="${action}">${e.pic?`<img class="thumb" alt="" src="assets/${e.pic}.webp">`:`<span class="avatar">${icon('edit_note')}</span>`}<span class="grow"><small>${+e.date.slice(8)}일 · ${esc(e.writer)} · ${esc(labelKids(e.kids))}</small><strong>${esc(e.title)}</strong></span>${icon(action.startsWith('restore')?'undo':'chevron_right',21)}</button>`;
}
function month() {
  const list=monthEntries(),days=new Set(list.map(e=>e.date)).size;
  const earliest=list.at(-1),latest=list[0];
  const hidden=visible().filter(e=>e.date.startsWith(state.month)&&state.hidden.includes(e.id));
  const isSameDay=earliest?.date===latest?.date;
  const intro=list.length?`<div class="month-stats">${motif('diary','auto_stories',19)}<span><b>${days}일</b> 동안 남긴 <b>일기 ${list.length}개</b></span></div>
    ${state.calendarOnly?'':`<div class="pair ${list.length===1?'single':''}">${tile(earliest,list.length===1?'이달의 기록':'첫 기록')}${list.length>1?tile(latest,isSameDay?'같은 날':'최근 기록'):''}</div>`}`:
    empty('이달에 볼 기록이 없어요','다른 달을 고르거나 아이 선택을 바꿔 보세요.',recentAlbum(state.month+'-01')||btn('이번 달 보기','thismonth','','tonal'));
  const cal=list.length?`<h3 class="calendar-line">사진 달력</h3>${calendar(state.month,list,'recall')}<div class="spread"><h3 class="section-title">이달의 일기</h3></div>${list.map(e=>tiny(e)).join('')}`:'';
  const undo=hidden.length?`<h3 class="section-title">돌아보기에서 뺀 일기</h3><small>사진과 제목은 가려 두었어요.</small><div class="options">${hidden.map(e=>row('undo',`${+e.date.slice(8)}일 · ${e.time} · ${e.writer}`,'다시 표시하기',`restore:${e.id}`)).join('')}</div>`:'';
  return shell(bar('돌아보기',ib('settings','내 설정','settings'),''),pad(chips()+monthHead(state.month)+intro+cal+undo),{tabs:true});
}
function detail(e) {
  if(!e) return shell(bar('일기'),empty('일기를 선택하세요','목록에서 사진이나 제목을 누르면 여기에 열려요.'));
  const excluded=state.hidden.includes(e.id);
  const text=pad(pendingHelp(e,true)+(state.offline&&!e.pending?note('wifi_off','연결이 끊겼어요',published(e)?'가족에게는 연결이 끊기기 전의 글이 보여요.':'이 기기에 저장한 글이에요.','amber'):'')+(e.pic?hero(e.pic,'detail-hero'):'')+
    `<div class="detail-head"><div class="row">${badge(labelKids(e.kids))}${badge(dayLabel(e.date),'grey')}</div><h2>${esc(e.title)}</h2>${byline(e)}</div>
    <p class="article">${esc(e.text)}</p>`+
    `<div class="options">${row(excluded?'undo':'visibility',excluded?'돌아보기에 다시 표시':'내 돌아보기에서 빼기','원본과 다른 가족 화면은 그대로예요.',`hide:${e.id}`)}${own(e)?e.removing?'':row('delete','일기 삭제','',`delete:${e.id}`,'','alert'):row('flag','이 글 신고하기','','flag')}</div>`);
  return shell(bar('일기',canEdit(e)?ib('edit','내 글 수정',`edit:${e.id}`):'', 'return'),text);
}

function photo() {
  const c=state.compose;
  return shell(bar('기록하기',`<button class="action" data-do="quick">직접 쓰기</button>`,'cancel','close'),pad(
    heading('어떤 순간을 남길까요?',`${dayLabel(c.date)} · 사진을 고른 뒤 말로 들려주세요.`)+
    btn('사진 찍기','camera','photo_camera','center tonal')+
    `<h3 class="section-title">최근 사진</h3><div class="photos">${['tangerine','snow-ducks','blocks'].map(pic=>`<button data-do="pick:${pic}"><img src="assets/${pic}.webp" alt="${esc(photos[pic][1])}"><span class="badge">${icon('add',16)}사진 선택</span></button>`).join('')}</div>
    <p class="small">예시 사진만 사용해요. 실제 사진첩과 카메라는 열리지 않아요.</p>`));
}
function voice() {
  const c=state.compose;
  const waves=[14,19,30,23,35,46,33,22,33,45,56,40,23,34,28,16,34,48,55,33,17,25,19,32,40,51,41,20,33,31,23,15,20,9];
  return shell(bar('말로 기록',`<button class="action" data-do="quick">직접 쓰기</button>`,'cancel','close'),pad(
    hero(c.pic,'entry-hero')+
    heading('그때 무슨 일이 있었나요?',dayLabel(c.date))+
    `<div class="voice-box"><strong class="tabular"><span class="motif motif-mic voice-motif" aria-hidden="true"></span>듣는 중　<span data-seconds>00:00</span></strong>
    <div class="wave" aria-hidden="true">${waves.map((n,i)=>`<i style="height:${n}px;animation-delay:-${i%9*.19}s"></i>`).join('')}</div>
    <button class="record" aria-label="말하기 완료" data-do="finish">${icon('stop',36)}</button>
    <strong>말하기 완료</strong></div>
    <p class="help">버튼을 누르면 인식한 문장을 고칠 수 있어요. 앱은 녹음 원본을 보관하지 않아요.</p><p class="small" style="margin-top:12px">시안에서는 마이크를 켜지 않고 예문을 사용해요.</p>`));
}
function transcribe() {
  const c=state.compose;
  const unavailable=state.offline||state.limit;
  let alert='';
  if(state.failed)alert=note('error','초안을 만들지 못했어요','사진과 확인한 문장은 남아 있어요. 횟수는 줄지 않았어요. 다시 시도하거나 직접 저장하세요.','issue');
  if(state.offline)alert=note('wifi_off','인터넷 연결이 끊겼어요','사진과 입력한 글은 이 기기에 저장할 수 있어요. 연결되면 직접 AI 초안을 요청해 주세요.','amber');
  if(state.limit)alert=note('timer','이번 달 AI 초안을 모두 썼어요',exampleQuota()+'. 직접 쓰기와 앨범 보기는 계속 이용할 수 있어요.','amber');
  if(state.denied)alert=note('mic','마이크 권한이 꺼져 있어요','키보드로 적거나 설정에서 마이크를 허용해 주세요.','amber');
  const a=state.denied?'메모':'말한 내용';
  return shell(bar('보낼 내용 확인','','cancel','close'),pad(
    (c.pic?hero(c.pic,'entry-hero',ib('photo_library','사진 바꾸기','photo')):'')+alert+
    `<div class="spread"><h3><label for="words">${a}</label></h3>${!state.denied?ib('mic','다시 말하기','mic'):''}</div>
    <textarea id="words" class="area" data-bind="text" rows="4" placeholder="사진에 담기지 않은 이야기를 적어 주세요.">${esc(c.text)}</textarea>
    <p class="small">AI를 쓰면 이 사진과 위 문장만 전송해요. 이름이나 주소 등 불필요한 정보는 지워 주세요.</p>
    ${state.limit?'':`<p class="small" style="margin-top:8px">${exampleQuota()}</p>`}
    ${unavailable||state.denied?'':btn('전송 안내 보기','consent-info','info','text')}
    ${state.offline?btn('연결 복구 체험','online','refresh','text'):''}
    ${state.denied?btn('권한 허용 체험','grant','mic','text'):''}`),
    {foot:unavailable?btn('직접 저장으로 계속','quick','edit_note','center'):
      btn('직접 쓰기','quick','','tonal')+btn(state.failed?'다시 시도':'AI 초안 만들기','generate','auto_awesome','wide-btn')});
}
function editor() {
  const c=state.compose,ai=state.page==='draft',editing=c.edit!==undefined;
  const title=editing?'일기 수정':ai?'AI 초안 확인':'직접 쓰기';
  const alreadyShared=editingPublished();
  const waitForRetry=state.offline&&alreadyShared;
  const instruction=waitForRetry
    ?note('wifi_off',previousVisible,c.priv?'다시 연결되면 일기를 열고 ‘나만 보기로 전환 재시도’를 눌러 주세요.':'다시 연결되면 공개 대상을 확인하고 수정한 일기를 보내 주세요.','amber')
    :state.offline&&!c.priv?note('wifi_off','기기에 먼저 저장해요','다시 연결하면 공유하기 전에 한 번 더 물어봐요.','amber'):'';
  const saveLabel=waitForRetry
    ?(c.priv?'기기에 저장 · 나만 보기 전환 대기':'기기에 저장 · 변경 대기')
    :c.priv?'나만 보기로 저장':state.offline?'기기에 저장 · 공유 대기':'가족 일기에 저장';
  const photo=c.pic?hero(c.pic,'entry-hero',ai?'':ib('close','사진 빼기','remove-picture')):
      btn('사진 추가','pick-quick','add_photo_alternate','center tonal');
  const label=ai?'AI가 다듬은 일기':'일기 내용';
  return shell(bar(title,ai?ib('flag','AI 초안 신고','flag'):'',editing?'return':'cancel','close'),pad(
    photo+`<div class="draft-head">${motif(ai?'magic':'write',ai?'auto_awesome':'edit_note',20)}<label class="grow" for="body">${label}</label>${ai?btn('원문 보기','original','','text'):''}</div>
    <textarea id="body" data-bind="${ai?'draft':'text'}" class="area draft" rows="${ai?4:5}" placeholder="기억하고 싶은 한마디를 적어 보세요.">${esc(ai?c.draft:c.text)}</textarea>`+
    `<div class="spread tag-selection"><strong>함께한 아이</strong>${chips(true)}</div>`+
    `<div class="options">${row('calendar_today','날짜','','pickdate',dayLabel(c.date),'compact')}
    ${row(c.priv?'lock':'group','공개 범위','',state.solo?'':'access',c.priv?'나만 보기':'가족','compact')}</div>`+
    instruction+
    (c.priv?`<p class="small">${alreadyShared?'전환을 마치면 ':''}이 기기에만 남아요. 앱을 지우거나 기기를 잃으면 일기도 사라질 수 있어요.</p>`:'')+
    (ai?'<p class="small">사실과 다르게 쓴 곳이 없는지 확인해 주세요.</p>':'')
  ),{foot:btn(saveLabel,'save',c.priv?'lock':'check','center')});
}
// The preview uses local, repeatable labels. They never grant access.
function exampleInvite(){
  const index=state.nextInvite++;
  const hex=(0xA1B2C3D4+index).toString(16).toUpperCase().slice(-8);
  const name=index===0?'할아버지':'가족 '+(index+1);
  return {name,role:state.role,accepted:false,mark:hex.slice(0,4)+'-'+hex.slice(4)};
}
function family(){
  if(state.modal==='accept'||state.modal==='accepted')return shell(bar('가족 초대','',''),pad(mark()));
  const total=familyEntries().length;
  return shell(bar('우리 가족',ib('settings','내 설정','settings'),''),pad(
    `<div class="panel-info"><div class="spread"><strong>${esc(state.kids.join(' · '))}의 앨범</strong>${motif('family','auto_stories',30)}</div>
    <p>${state.solo?'아직 초대한 가족이 없어요.':`함께 보는 일기 ${total}개 · 가족 ${state.members.length}명`}</p></div>`+
    `<div class="spread"><h3>아이</h3>${isManager()?ib('add','아이 추가','add-child'):''}</div>
    <div class="options members">${state.kids.map((name,i)=>row('child_care',name,`함께한 일기 ${myEntries().filter(e=>e.kids.includes(i)).length}개`,`child:${i}`)).join('')}</div>
    <h3 class="section-title">가족 구성원</h3>
    <div class="options members">${state.members.map(([name,role])=>`<div class="meta-row">${avatar(name)}<span class="grow"><strong>${esc(name)}${state.person===name?' · 나':''}</strong></span>${badge(role,role==='관리자'?'sun':role==='보호자'?'':'grey')}</div>`).join('')}</div>`+
    (isManager()?btn('가족 초대하기','go:invite','person_add','center'):'')+
    (isManager()&&state.invites.length?`<h3 class="section-title">초대 관리</h3>${state.invites.map(({name,role,accepted},i)=>`<div class="options">${accepted
      ?row('shield','관리자 승인 대기',`${name} · ${role} · 승인 전에는 볼 수 없어요.`,`approve:${i}`)
      :row('schedule','수락 대기 중',`${role} · 24시간 뒤 만료 · 수락 체험하기`,`accept:${i}`)}
      ${row('close','초대 취소','',`revoke:${i}`,'','alert')}</div>`).join('')}`:'')+
    `<p class="help">${canWrite()?'보호자는 자기 글만 수정하거나 삭제할 수 있어요.':'읽기 전용으로 초대받았어요. 가족 일기와 월간 앨범을 볼 수 있어요.'}</p>`
  ),{tabs:true});
}
function invite(){
  return shell(bar('가족 초대','','go:family'),pad(
    heading('어떻게 함께할까요?','초대받을 가족 한 명이 할 수 있는 일을 골라 주세요.')+
    `<div class="options">${choice('읽기 전용','가족 일기와 앨범만 볼 수 있어요.','role:viewer',state.role==='읽기 전용')}${choice('보호자','함께 쓰고 자기 글만 수정하거나 삭제해요.','role:writer',state.role==='보호자')}</div>
    <h3 class="section-title">초대받은 사람이 볼 수 있는 기록</h3>`+
    note('group',`${state.kids.join(' · ')}의 가족 일기 ${familyEntries().length}개`,'이미 쓴 가족 일기와 앞으로 공유할 일기가 모두 보여요. ‘나만 보기’로 저장한 글은 보이지 않아요.')+
    `<div class="strip">${familyEntries().filter(e=>e.pic).slice(0,2).map(e=>`<img alt="${esc(e.title)}" src="assets/${e.pic}.webp">`).join('')}</div>
    <p class="help">초대는 한 사람만 사용할 수 있고 24시간 뒤 만료돼요. 수락한 계정을 관리자가 승인해야 앨범이 열려요.</p>`),
    {foot:btn('초대 내용 확인','review-invite','person_add','center')});
}
function settings() {
  return shell(bar('내 설정','','return'),pad(
    `<div class="panel-info"><strong>${esc(state.person)}</strong><p>${canWrite()?'보호자':'읽기 전용'} · 우리 가족</p></div>
     <div class="options">${canWrite()?row('auto_awesome',state.limit?'AI 초안 · 이번 달 한도 도달':'AI 초안',exampleQuota(),'consent-info',state.consent?'동의함':'미동의'):''}
     ${row('shield','가족 공개 범위','이전 기기 기록은 내가 골라야 공개돼요.','go:family')}
     ${row('visibility','돌아보기에서 뺀 일기','선택한 달에서 다시 표시할 수 있어요.','go:month')}
     ${row('info','이 시안에 관해','실제 사진, 마이크, 계정을 사용하지 않아요.','mock-info')}</div>`
  ));
}
function start() {
  return shell(`<div class="topbar">${wordmark()}</div>`,pad(
    hero('snow-ducks','entry-hero')+heading('처음 남기는 우리 이야기','아이의 별명을 적어 주세요. 다른 아이는 가족 화면에서 언제든 추가할 수 있어요.')+
    `<label for="name"><strong>아이 별명</strong></label><input id="name" class="field" maxlength="12" value="하루">`+
    note('lock','처음에는 나만 봐요','가족을 초대해도 내 비공개 글은 그대로예요. 이 기기에만 남아 앱을 지우면 사라질 수 있어요.')+
    '<p class="small">성인 보호자용 첫 화면 예시예요. 실제 가입과 보호자 확인은 시안에서 생략했어요.</p>'
  ),{foot:btn('첫 일기 시작하기','start','arrow_forward','center')});
}

function sheet(){
  const s=state,c=s.compose;
  if(!s.modal)return '';
  const invitation=s.invites[s.inviteIndex];
  const make=(title,inside,actions='')=>`<div class="over" data-do="dismiss"><section class="sheet" aria-modal="true" role="dialog" aria-label="${esc(title)}"><div class="spread"><h2>${esc(title)}</h2>${ib('close','닫기','dismiss')}</div>${inside}${actions?`<div class="actions">${actions}</div>`:''}</section></div>`;
  const actions=(primary,act,secondary='취소',act2='dismiss',cls='')=>btn(primary,act,'',cls)+btn(secondary,act2,'','text');
  switch(s.modal) {
    case 'date': case 'pickdate': {
      const m=s.monthPicker;
      return make('날짜 선택',monthHead(m,'stepdate')+calendar(m,visible(),'pickday'),btn('오늘','pickday:'+s.today,'calendar_today','tonal'));
    }
    case 'camera': return make('사진 찍기',hero('blocks','entry-hero')+'<p>시안에서는 예시 사진으로 촬영을 대신해요. 실제 카메라를 켜지 않아요.</p>',actions('이 사진 사용','pick:blocks','사진첩으로'));
    case 'speech':return make('말로 기록할까요?',`<p>휴대폰의 음성 인식 기능이 목소리를 글로 바꿔요. 기기와 설정에 따라 음성 인식 업체의 외부 서버로 목소리가 전송될 수 있어요. 앱은 원음을 보관하지 않아요.</p><p>문장을 확인한 뒤에만 AI에 보낼 수 있어요.</p>`,actions('말하기 시작','listen','직접 입력','type'));
    case 'access':return make('누구와 볼까요?',`<div class="options">${choice('가족','지금과 나중에 승인받은 가족 모두가 볼 수 있어요.','access:family',!c.priv)}${choice('나만 보기','이 기기에만 남아요. 앱을 지우거나 기기를 잃으면 사라질 수 있어요.','access:private',c.priv)}</div><p>AI 전송과 가족 공개는 따로 선택해요.</p>`);
    case 'consent': case 'consent-info': {
      const send=s.modal==='consent';
      return make('AI에 보낼 내용',`<p>일기 초안을 쓰기 위해 아래 내용을 앱 서버를 거쳐 AI 서비스로 보내요.</p><div class="options">
        ${row('photo','고른 사진 한 장','위치 정보는 빼요. 사진 속 얼굴은 그대로 보내요.')}
        ${row('edit_note','직접 확인한 문장','이름도 그대로 보내요. 원음과 가족 목록은 보내지 않아요.')}</div>
        <p>${exampleQuota()}</p>
        <p>동의하지 않아도 직접 저장할 수 있어요. 내 설정에서 언제든 동의를 철회할 수 있어요.</p>
        <p class="small">설계 예시예요. 실제 전송은 없어요. 출시 전 처리 업체, 처리 국가, 보관 기간을 안내해야 해요.</p>`,
        send?actions('동의하고 초안 만들기','agree','보내지 않고 직접 쓰기','quick'):s.consent?actions('AI 동의 철회','withdraw','닫기'):btn('닫기','dismiss'));
    }
    case 'original':return make('보낸 문장',`<p>${esc(c.original)}</p>`,actions('원문으로 바꾸기','replace','초안 유지'));
    case 'delete':{
      const waiting=s.offline&&published(s.entries.find(e=>e.id===s.selected));
      return make('이 일기를 삭제할까요?',waiting?`<p>${previousVisible} 다시 연결되면 일기를 열고 ‘가족 글 삭제 재시도’를 눌러 주세요.</p>`:'<p>일기와 사진을 앨범에서 지워요. 이 시안은 새로 고치면 처음으로 돌아가요.</p>',actions(waiting?'삭제 대기로 저장':'일기 삭제','delete-confirm','취소','dismiss','danger'));
    }
    case 'flag':return make('어떤 점이 불편했나요?',`<p>신고할 항목을 고르세요. 시안에서는 신고가 접수되지 않아요.</p><div class="options">${row('error','부적절한 표현','','reported')}${row('lock','개인정보 노출','','reported')}${row('edit_note','사실과 다른 내용','','reported')}</div>`);
    case 'discard':return make('기록을 그만 쓸까요?','<p>작성하던 사진과 글이 사라져요.</p>',actions('계속 쓰기','dismiss','작성 취소','discard-confirm'));
    case 'make-private':{
      const waiting=s.offline?'<p>다시 연결되면 일기를 열고 ‘나만 보기로 전환 재시도’를 눌러 주세요.</p>':'';
      return make('나만 보기로 바꿀까요?',`<p>서버에 반영되면 다른 가족은 이 글과 사진을 볼 수 없어요. ${previousVisible}</p>`+waiting,
        actions('저장','private-confirm'));
    }
    case 'share':{
      const changing=s.offline&&editingPublished();
      const title=changing?'변경 대기로 저장할까요?':s.offline?'공유 대기로 저장할까요?':'가족 일기에 저장할까요?';
      const people=s.members.filter(([name])=>name!==s.person).map(([name])=>name).join(', ');
      const children=c.kids.map(id=>s.kids[id]).join(' · ');
      const waiting=changing?`<p>${previousVisible} 다시 연결되면 공개 대상을 확인하고 수정한 일기를 보내 주세요.</p>`:
        s.offline?'<p>지금은 기기에만 저장해요. 다시 연결되면 누가 볼지 확인한 뒤 공유해 주세요.</p>':'';
      return make(title,`<p>${dayLabel(c.date)} · ${esc(children)}</p><p>공유하면 ${esc(people)} 님과 나중에 승인받는 가족 모두가 이 일기를 볼 수 있어요.</p>`+waiting,
        actions(changing?'변경 대기로 저장':s.offline?'공유 대기로 저장':'가족과 공유','share-confirm','계속 편집'));
    }
    case 'retry':{
      const entry=s.entries.find(e=>e.id===s.retry&&e.pending&&own(e));
      if(!entry||s.offline)return '';
      if(pendingRemoval(entry)){
        const impact=entry.removing?'가족과 이 기기에서 글과 사진을 삭제해요. 되돌릴 수 없어요.':'기기에만 남기고 가족 일기에서 사진과 글을 내려요.';
        return make('변경을 반영할까요?',`<p>‘${esc(entry.title)}’</p><p>${impact}</p>`,
          actions('반영','apply-removal','취소','dismiss',entry.removing?'danger':''));
      }
      const people=s.members.filter(([name])=>name!==s.person).map(([name])=>name).join(', ');
      const warning=entry.previous?`<p>${previousVisible} ‘나만 보기로 변경’을 누르면 이전 글과 사진도 가족에게 보이지 않아요.</p>`:'';
      return make(entry.previous?'수정한 일기를 보낼까요?':'이제 가족과 나눌까요?',
        `<p>‘${esc(entry.title)}’ 일기를 보내면 ${esc(people)} 님과 나중에 승인받는 가족 모두가 볼 수 있어요. AI에는 보내지 않아요.</p>`+warning,
        actions(entry.previous?'수정한 일기 보내기':'가족과 공유','publish-example','나만 보기로 변경','keep-private'));
    }
    case 'review-invite': return make('초대 내용 확인',`<p>${s.role==='보호자'?'보호자로':'읽기 전용으로'} 초대해요. 관리자가 승인하면 모든 아이의 기존 가족 일기 ${familyEntries().length}개와 새 가족 일기를 볼 수 있어요.</p><p>시안에서는 링크를 보내지 않아요. 초대를 만든 뒤 ‘수락 대기 중’을 눌러 다음 단계를 볼 수 있어요.</p>`,actions('초대 만들기','make-invite','역할 다시 고르기'));
    case 'accept':return make('초대받은 사람의 화면',`<p>엄마 님이 ${invitation.name} 님을 ${invitation.role==='보호자'?'보호자로':'읽기 전용으로'} 초대했어요. 수락한 뒤 관리자가 승인하면 가족 일기를 볼 수 있어요.</p><p>성인 계정으로 초대를 받은 상황을 가정한 화면이에요.</p>`,actions('초대 수락 체험','accept-confirm','돌아가기'));
    case 'accepted':return make('관리자 승인 대기',`<p>${invitation.name} · ${invitation.role}</p>
      ${note('shield','초대 확인 표시 '+invitation.mark,'관리자에게 이 표시를 알려 주세요. 같은 이름의 가족을 구분할 때만 써요. 로그인에 쓰지 않아요.')}
      <p>관리자가 승인한 뒤에 가족 일기를 볼 수 있어요.</p>`,actions('관리자 화면에서 확인하기',`approve:${s.inviteIndex}`,'초대 관리로 돌아가기'));
    case 'approve':return make('이 계정을 승인할까요?',`<p>${invitation.name} · ${invitation.role}</p>
      ${note('shield','초대 확인 표시 '+invitation.mark,'초대받은 사람에게 직접 연락해 같은 표시인지 확인하세요. 다르면 승인하지 마세요.')}
      ${note('group',`${s.kids.join(' · ')}의 가족 일기 ${familyEntries().length}개`,'승인하면 기존 가족 일기와 앞으로 공유할 일기를 볼 수 있어요. 나만 보기로 저장한 글은 제외해요.')}
      <p>${s.solo?'승인한 뒤에도 새 일기는 ‘나만 보기’로 시작해요. 함께 볼 글만 공개 범위에서 ‘가족’을 선택해 주세요.':'수락한 계정과 역할을 확인해 주세요.'}</p>`,actions('가족으로 승인','approve-confirm','나중에'));
    case 'revoke':return make('초대를 취소할까요?','<p>승인 전에 취소하면 이 초대로 가입할 수 없어요.</p>',actions('초대 취소','revoke-confirm','유지하기'));
    case 'add-child':return make('아이 추가','<label for="name">아이 별명</label><input class="field" id="name" maxlength="12" placeholder="별명을 입력하세요">',actions('아이 추가','create-child'));
    case 'mock-info':return make('첫 출시 시안','<p>달력과 가족, 사진, AI 문장은 모두 예시예요. 이 창에서만 바뀌고 화면 예시를 바꾸거나 새로 고치면 처음 상태로 돌아가요.</p>',btn('닫기','dismiss'));
    case 'generating':return make('일기 초안을 쓰고 있어요','<div class="spinner" aria-hidden="true"></div><p>시안에서는 미리 작성한 예문을 보여줘요.</p>',btn('취소','dismiss','','tonal'));
    case 'same-day':return make(dayLabel(s.picked),monthEntries().filter(e=>e.date===s.picked).map(e=>tiny(e)).join(''));
    case 'no-entry':return make(dayLabel(s.picked),'<p>이날 돌아볼 기록이 없어요.</p>',btn('달력으로','dismiss'));
    default:throw new Error(`Missing sheet ${s.modal}`);
  }
}
function screen(){
  const p=state.page;
  switch(p) {
    case 'home':return home();
    case 'month':return month();
    case 'family':return family();
    case 'invite':return invite();
    case 'settings':return settings();
    case 'start':return start();
    case 'photo':return photo();
    case 'voice':return voice();
    case 'transcribe':return transcribe();
    case 'draft':case 'quick':return editor();
    case 'detail':return detail(visible().find(e=>e.id===state.selected));
    default:throw new Error(`Missing page ${p}`);
  }
}
function phone(live){
  const name=live?'device live':'device';
  const page=state.page,tablet=live&&studio.wide&&innerWidth>1170;
  let contents;
  if(tablet) {
    const menu=pages.some(([key])=>key===page);
    const list=page==='month'||(page==='detail'&&state.from==='month')?monthEntries():visible().filter(e=>e.date===state.date);
    const mainPage=page==='detail'?state.from:page;
    const companion=['home','month'].includes(mainPage);
    const right=()=>detail(page==='detail'?list.find(e=>e.id===state.selected)||visible().find(e=>e.id===state.selected):list[0]);
    contents=`<div class="app-wide">${menu||page==='detail'?nav(true):''}<div class="pane ${companion?'':'only'}">${page==='detail'?(state.from==='month'?month():home()):screen()}</div>${companion?`<div class="pane">${right()}</div>`:''}</div>`;
  }else contents=screen();
  return `<div class="${name}" ${live?'':'inert aria-hidden="true"'}><div class="app-base" ${state.modal?'inert':''}>${contents}</div>${sheet()}</div>`;
}
function stageButtons() {
  const night=document.documentElement.classList.contains('dark');
  return ib(night?'light_mode':'dark_mode',night?'밝은 테마':'어두운 테마','theme');
}
function compareIcons(){
  const drawn=document.documentElement.dataset.icons==='drawn';
  return `<div class="icon-picker" role="group" aria-label="아이콘 비교">
    <button data-do="icons:drawn" aria-pressed="${drawn}"><span class="motif-family sample-art" aria-hidden="true"></span>그림</button>
    <button data-do="icons:basic" aria-pressed="${!drawn}">${icon('group',20)}기본</button></div>`;
}
function chooseIcons(mode){
  const choice=mode==='toggle'?(document.documentElement.dataset.icons==='drawn'?'basic':'drawn'):mode;
  if(!['drawn','basic'].includes(choice))return;
  document.documentElement.dataset.icons=choice;
  for(const control of root.querySelectorAll('[data-do^="icons:"]')){
    const id=control.dataset.do.split(':')[1];
    const value=id==='toggle'?'drawn':id;
    control.setAttribute('aria-pressed',String(value===choice));
  }
}
function studioHead(play){
  return `<header class="studio-head"><div class="studio-title">${wordmark('brand')}</div>
    ${play?'':`<div class="toggle" aria-label="시안 묶음">${boards.map(([title],i)=>`<button class="tool" data-do="board:${i}" aria-pressed="${studio.board===i}">${title}</button>`).join('')}</div>`}
    ${compareIcons()}
    <div class="tools">${play?ib(studio.wide?'smartphone':'tablet_mac',studio.wide?'휴대폰 화면':'넓은 화면','wide','tablet-toggle'):''}${stageButtons()}${play?btn('시안 모아보기','gallery','grid_view','tonal'):btn('직접 써보기','demo:home','play_arrow')}</div></header>`;
}
function render(options={}){
  const isLive=studio.mode==='play';
  const positions=options.keep?[...root.querySelectorAll('.scroll')].map(e=>e.scrollTop):[];
  const active=document.activeElement?.dataset?.do;
  const old=state;
  clearInterval(voiceTimer);
  let html=studioHead(isLive);
  if(!isLive){
    html+='<section class="thumbnails" aria-label="화면 미리보기">';
    boards[studio.board][1].forEach(([key,label],i)=>{
      state=example(key);
      html+=`<article class="panel"><div class="device-space">${phone(false)}<button class="open-panel" data-do="demo:${key}" aria-label="${label} 열기"></button></div><button class="panel-label" data-do="demo:${key}"><span>0${i+1}</span>${label}${icon('arrow_outward',17)}</button></article>`;
    });
    state=old;
    html+='</section><p class="studio-note">화면을 누르면 직접 둘러볼 수 있어요. 사진과 기록은 모두 예시예요.</p>';
  } else {
    const list=Object.entries(scenarioNames);
    const selected=studio.scenario;
    const locked=state.modal||!['home','month','family','detail'].includes(state.page);
    const personSelect=state.solo?'':`<select aria-label="가족 화면 바꾸기" class="person-select" ${locked?'disabled':''}>${state.members.map(([name],i)=>`<option value="${i}" ${name===state.person?'selected':''}>${name}</option>`).join('')}</select>`;
    html+=`<div class="mobile-tools">${ib('grid_view','시안 모아보기','gallery')}<select aria-label="시작 화면" class="scenario-select"><option value="reset">처음 상태로</option>${list.map(([key,[txt]])=>`<option value="${key}" ${key===selected?'selected':''}>${txt}</option>`).join('')}</select>${personSelect}<button class="ib icon-shortcut" data-do="icons:toggle" aria-label="그림 아이콘" aria-pressed="${document.documentElement.dataset.icons==='drawn'}" title="그림 아이콘 켜기 또는 끄기">${motif('family','group')}</button>${stageButtons()}${ib('refresh','다시 시작','reset')}</div>
    <div class="play-wrap"><aside class="scenarios"><div><span class="badge">Material 3 · Android</span><h1>직접 써보기</h1>
    <p>아래에서 시작 화면을 바꾸면 처음 상태로 돌아가요.</p></div>
    ${state.solo?'':`<div class="perspective"><strong>같은 일기를 다른 가족으로 보기</strong><div class="toggle">${state.members.map(([name,role],i)=>`<button class="tool" data-do="as:${i}" title="${role}" aria-pressed="${state.person===name}" ${locked?'disabled':''}>${name}</button>`).join('')}</div></div>`}
    <div class="s-list">${list.map(([k,[txt,sym]])=>`<button data-do="demo:${k}" aria-pressed="${k===selected}">${icon(sym,19)}${txt}</button>`).join('')}</div>
    <p>촬영과 음성 인식, AI, 가족 공유는 예시로만 동작해요. 기기나 서버에 저장하지 않아요.</p>
    ${btn('처음 상태로','reset','restart_alt','line')}</aside><div class="device-space">${phone(true)}</div></div>`;
  }
  root.innerHTML=`<div class="board ${isLive?'play':''} ${studio.wide&&innerWidth>1170&&isLive?'tablet':''}">${html}</div>`;
  fit();
  root.querySelectorAll('.scroll').forEach((el,i)=>{el.scrollTop=positions[i]||0});
  if(isLive){
    if(state.page==='voice') {
      const clock=root.querySelector('[data-seconds]');
      voiceTimer=setInterval(()=>{
        if(!state.started)state.started=Date.now();
        const seconds=Math.min(59,Math.floor((Date.now()-state.started)/1000));
        if(clock)clock.textContent='00:'+String(seconds).padStart(2,'0');
      },500);
    }
    const focus=state.modal?root.querySelector('.sheet button'):options.focus?root.querySelector(`button[data-do="${options.focus}"]`):options.keep&&active?[...root.querySelectorAll('[data-do]')].find(e=>e.dataset.do===active):null;
    focus?.focus({preventScroll:true});
  }
}
function fit(){
  const play=studio.mode==='play';
  if(play&&(innerWidth<740||(studio.wide&&innerWidth>1170)))return;
  root.querySelectorAll('.device-space').forEach(el=>{
    const cell=play?Math.min(430,innerWidth-340):el.parentElement.clientWidth;
    const keep=play?137:innerWidth<=900?263:221;
    const zoom=Math.min(1,cell/390,innerWidth<=739?1:Math.max(.67,(innerHeight-keep)/844));
    el.style.width=390*zoom+'px';el.style.height=844*zoom+'px';el.style.setProperty('--zoom',zoom);
  });
}
function toast(text) {
  clearTimeout(noticeTimer);
  notice.textContent=text;
  noticeTimer=setTimeout(()=>{notice.textContent=''},2700);
}

function generate() {
  const s=state,c=s.compose;
  if(!c.text.trim())return toast('먼저 문장을 적어 주세요.');
  if(!s.consent){s.modal='consent';return render({keep:true})}
  if(s.offline||s.limit)return toast('직접 쓰기로 저장해 주세요.');
  s.failed=false;c.original=c.text.trim();
  s.modal='generating';
  render({keep:true});
  clearTimeout(jobTimer);
  jobTimer=setTimeout(()=>{
    if(s!==state||s.modal!=='generating') return;
    s.modal='';
    s.page='draft';
    s.remaining=Math.max(0,s.remaining-1);
    s.limit=s.remaining===0;
    c.draft=c.original===photos[c.pic]?.[2]?photos[c.pic][3]:c.original;
    render();
  },1050);
}
function save(confirmed='') {
  const s=state,c=s.compose;
  if(!canWrite()||!['quick','draft'].includes(s.page))return;
  const text=(s.page==='draft'?c.draft:c.text).trim();
  if(!text&&!c.pic)return toast('사진이나 글을 남겨 주세요.');
  if(!c.kids.length)return toast('아이를 한 명 이상 선택해 주세요.');
  const existing=c.edit===undefined?undefined:s.entries.find(e=>e.id===c.edit&&canEdit(e));
  if(c.edit!==undefined&&!existing)return toast('내가 쓴 일기만 고칠 수 있어요.');
  const confirmation=!c.priv?'share':published(existing)?'make-private':'';
  if(confirmation&&confirmed!==confirmation){s.modal=confirmation;return}
  const title=existing?.title||photos[c.pic]?.[0]||'오늘의 기록';
  const prior=s.offline?published(existing):null;
  const previous=prior?{...prior}:null;
  const e={id:existing?.id??nextId++,date:c.date,pic:c.pic,title,text,kids:[...c.kids],writer:s.person,time:existing?.time||'오후 5:15',priv:c.priv,previous,pending:!!previous||(s.offline&&!c.priv)};
  if(existing)Object.assign(existing,e);else s.entries.unshift(e);
  s.date=e.date;s.month=s.date.slice(0,7);
  if(!e.kids.includes(s.filter))s.filter=-1;
  s.page='home';s.saved=true;s.selected=e.id;s.from='home';s.compose={};
  toast(e.previous?'변경 대기 중이에요. 가족에게는 이전 글이 보여요.':e.pending?'기기에 저장했어요. 아직 공유되지 않았어요.':e.priv?'나만 볼 수 있게 저장했어요.':'가족 일기에 저장했어요.');
}
function shift(month,step){
  const d=dateObj(month+'-01');
  d.setUTCMonth(d.getUTCMonth()+step);
  return d.toISOString().slice(0,7);
}
function action(key) {
  const [cmd,arg]=key.split(':');
  const s=state,n=Number(arg);
  if(cmd==='board'){studio.board=n;studio.mode='board';return render()}
  if(cmd==='gallery'){studio.mode='board';studio.wide=false;notice.textContent='';window.scrollTo(0,0);return render()}
  if(cmd==='icons')return chooseIcons(arg);
  if(cmd==='theme'){document.documentElement.classList.toggle('dark');return render({keep:true})}
  if(cmd==='wide'){studio.wide=!studio.wide;return render()}
  if(cmd==='demo'||cmd==='reset'){
    clearTimeout(jobTimer);notice.textContent='';
    studio.scenario=arg||studio.scenario;
    state=example(studio.scenario);studio.mode='play';window.scrollTo(0,0);return render();
  }
  const c=s.compose;
  let keep=false;
  if(!canWrite()&&['tag','voice','write','new','generate','save','create-child','add-child','edit','quick','make-invite','delete','delete-confirm','start','grant'].includes(cmd))return;
  if(s.page==='home'&&!['date','dismiss','settings'].includes(cmd))s.saved=false;
  const oldModal=s.modal;
  if(!['stepdate','dismiss'].includes(cmd))s.modal='';
  switch(cmd){
    case 'as':{
      if(!s.members[n]||oldModal||!['home','month','family','detail'].includes(s.page))return;
      s.perPerson[s.person]={hidden:s.hidden,consent:s.consent,limit:s.limit,remaining:s.remaining};
      s.person=s.members[n][0];
      Object.assign(s,s.perPerson[s.person]||{hidden:[],consent:false,limit:false,remaining:exampleMonthlyLimit});
      if(s.page==='detail')s.page=s.from;
      s.compose={};s.saved=false;s.selected=null;
      toast(s.person+' · '+s.members[n][1]+' 화면이에요.');
      break;
    }
    case 'go':
      if(arg==='invite'){
        if(!isManager())return;
        if(s.offline)return toast('인터넷에 연결한 뒤 초대할 수 있어요.');
        s.role='읽기 전용';
      }
      s.page=arg;s.from=arg==='invite'?'family':arg;
      if(arg==='month')s.month=s.date.slice(0,7);
      break;
    case 'back':case 'return':s.page=s.from==='month'?'month':s.from==='family'?'family':'home';break;
    case 'settings':s.from=s.page;s.page='settings';break;
    case 'filter':s.filter=n;break;
    case 'child':s.filter=n;s.page='month';s.month=s.date.slice(0,7);break;
    case 'today':s.date=s.today;break;
    case 'day':s.date=arg;break;
    case 'entry':
      if(!visible().some(e=>e.id===n))return;
      s.selected=n;s.from=s.page==='month'||(s.page==='detail'&&s.from==='month')?'month':'home';s.page='detail';break;
    case 'date':case 'pickdate':s.modal=cmd;s.monthPicker=(cmd==='date'?s.date:c.date).slice(0,7);keep=true;break;
    case 'stepdate':s.monthPicker=shift(s.monthPicker,n);keep=true;break;
    case 'pickday':if(oldModal==='pickdate'){c.date=arg;keep=true}else s.date=arg;break;
    case 'album':s.month=arg;s.page=s.from='month';break;
    case 'monthstep':s.month=shift(s.month,n);break;
    case 'thismonth':s.filter=-1;s.month=s.today.slice(0,7);break;
    case 'recall':{
      const hits=monthEntries().filter(e=>e.date===arg);
      s.picked=arg;
      if(hits.length===1){s.from='month';s.page='detail';s.selected=hits[0].id}
      else {s.modal=hits.length?'same-day':'no-entry';keep=true}
      break;
    }
    case 'hide':
      if(s.hidden.includes(n)){s.hidden=s.hidden.filter(i=>i!==n);toast('돌아보기에 다시 표시해요.')}
      else{s.hidden.push(n);toast('내 돌아보기에서만 뺐어요.')}
      s.page=s.from;break;
    case 'restore':s.hidden=s.hidden.filter(i=>i!==n);toast('돌아보기에 다시 표시해요.');break;
    case 'start':case 'create-child':{
      const name=root.querySelector('#name').value.trim();
      if(!name||s.kids.includes(name)){s.modal=oldModal;return toast('다른 아이와 구별되는 별명을 적어 주세요.')}
      s.kids.push(name);
      if(cmd==='start'){s.page='home';s.filter=-1}
      else toast('아이를 추가했어요.');
      break;
    }
    case 'new':case 'write':
      s.failed=false;s.compose={date:s.date,kids:[s.filter===-1?0:s.filter],text:'',draft:'',pic:'',priv:true};
      s.from='home';s.page=cmd==='new'?'photo':'quick';break;
    case 'edit':{
      const e=s.entries.find(e=>e.id===n&&canEdit(e));if(!e)return;
      s.compose={edit:e.id,date:e.date,kids:[...e.kids],pic:e.pic,text:e.text,priv:e.priv};
      s.page='quick';break;
    }
    case 'delete':s.selected=n;s.modal='delete';keep=true;break;
    case 'delete-confirm':{
      const e=s.entries.find(e=>e.id===s.selected&&canEdit(e));
      if(!e||oldModal!=='delete')return;
      if(s.offline&&published(e)){
        e.previous={...published(e)};e.pending=e.removing=true;
        s.page=s.from='home';s.date=e.date;toast('삭제 대기 중이에요. 가족에게는 이전 글이 보여요.');
      }else{
        s.entries=s.entries.filter(it=>it!==e);s.page=s.from;toast('내 일기를 삭제했어요.');
      }
      break;
    }
    case 'photo':c.changing=true;s.page='photo';break;
    case 'pick-quick':s.page='photo';c.direct=true;break;
    case 'pick':
      c.pic=arg;
      if(c.direct){s.page='quick';c.direct=false}
      else if(c.changing){s.page='transcribe';c.changing=false}
      else {s.modal='speech';keep=true}
      break;
    case 'mic':s.modal='speech';keep=true;break;
    case 'listen':case 'grant':s.denied=false;s.started=Date.now();s.page='voice';break;
    case 'finish':{
      const heard=photos[c.pic][2];
      if(c.text.trim()&&!c.text.endsWith(heard))c.text+=' '+heard;
      else if(!c.text.trim())c.text=heard;
      s.page='transcribe';break;
    }
    case 'type':s.page='transcribe';break;
    case 'quick':c.changing=c.direct=false;s.page='quick';break;
    case 'tag':
      c.kids=c.kids.includes(n)?c.kids.filter(x=>x!==n):[...c.kids,n].sort((a,b)=>a-b);
      keep=true;break;
    case 'access':
      if(s.solo||!canWrite())break;
      if(!arg)s.modal='access';
      else if(oldModal==='access')c.priv=arg!=='family';
      keep=true;break;
    case 'remove-picture':c.pic='';keep=true;break;
    case 'generate':return generate();
    case 'agree':s.consent=true;return generate();
    case 'withdraw':s.consent=false;toast('동의를 철회했어요. 다음 전송 전에 다시 물어봐요.');keep=true;break;
    case 'online':{
      s.offline=false;
      toast(s.entries.some(e=>own(e)&&pendingRemoval(e))?'다시 연결됐어요. 대기 중인 일기에서 변경을 확인해 주세요.':'다시 연결됐어요. AI는 직접 요청할 때만 실행해요.');
      break;
    }
    case 'retry':
      if(s.offline||!s.entries.some(e=>e.id===n&&e.pending&&own(e)))break;
      s.modal='retry';s.retry=n;keep=true;break;
    case 'apply-removal':{
      const e=s.entries.find(e=>e.id===s.retry&&own(e)&&pendingRemoval(e));
      if(oldModal!=='retry'||!e||s.offline)break;
      if(e.removing){
        s.entries=s.entries.filter(it=>it!==e);
        if(s.page==='detail')s.page=s.from;
        s.selected=null;
        toast('가족 일기와 이 기기에서 삭제했어요.');
      }else{
        e.pending=false;e.previous=null;
        toast('나만 볼 수 있게 바꿨어요.');
      }
      break;
    }
    case 'publish-example':case 'keep-private':{
      const e=s.entries.find(e=>e.id===s.retry&&e.pending&&own(e));
      if(oldModal!=='retry'||!e||s.offline||pendingRemoval(e))break;
      e.pending=false;e.previous=null;e.priv=cmd==='keep-private';
      toast(e.priv?'나만 볼 수 있게 바꿨어요.':'가족 일기에 올렸어요.');
      break;
    }
    case 'replace':c.draft=c.original;keep=true;break;
    case 'share-confirm':if(oldModal==='share'&&!c.priv&&!s.solo)save(oldModal);break;
    case 'private-confirm':if(oldModal==='make-private'&&c.priv&&editingPublished())save(oldModal);break;
    case 'save':save();break;
    case 'reported':toast('신고 흐름 예시예요. 실제 전송하지 않았어요.');keep=true;break;
    case 'cancel':
      if(c.text?.trim()||c.pic){s.modal='discard';keep=true}else s.page='home';
      break;
    case 'discard-confirm':s.page='home';s.compose={};break;
    case 'original':case 'flag':case 'camera':case 'review-invite':case 'add-child':case 'consent-info':case 'mock-info':s.modal=cmd;keep=true;break;
    case 'role':s.role=arg==='writer'?'보호자':'읽기 전용';keep=true;break;
    case 'make-invite':
      if(!isManager()||oldModal!=='review-invite')return;
      if(s.offline){toast('인터넷에 연결한 뒤 초대할 수 있어요.');break}
      s.invites.push(exampleInvite());s.role='읽기 전용';s.page='family';
      toast('아래 초대 관리에서 수락과 승인을 체험할 수 있어요.');break;
    case 'revoke':case 'accept':case 'approve':
      if(!isManager()||!s.invites[n])return;
      if((cmd==='accept'&&s.invites[n].accepted)||(cmd==='approve'&&!s.invites[n].accepted))return;
      s.inviteIndex=n;s.modal=cmd;keep=true;break;
    case 'accept-confirm':case 'approve-confirm':case 'revoke-confirm':{
      const invitation=s.invites[s.inviteIndex];
      if(!isManager()||!invitation||oldModal+'-confirm'!==cmd)return;
      if(cmd==='accept-confirm'){
        invitation.accepted=true;s.modal='accepted';keep=true;
      }else{
        if(cmd==='approve-confirm'){
          if(!invitation.accepted)return;
          const name=invitation.name;
          s.members.push([name,invitation.role]);s.solo=false;
          toast(`${name} 님이 가족 일기를 볼 수 있어요.`);
        }else toast('초대를 취소했어요.');
        s.invites.splice(s.inviteIndex,1);
      }
      break;
    }
    case 'dismiss':s.modal='';clearTimeout(jobTimer);keep=true;break;
    default:throw new Error(`Missing action ${key}`);
  }
  render({keep});
}
root.addEventListener('click',event=>{
  const target=event.target.closest('[data-do]');
  if(!target||target.disabled||target.closest('[inert]'))return;
  if(target.classList.contains('over')&&target!==event.target)return;
  action(target.dataset.do);
});
root.addEventListener('input',event=>{
  if(event.target.dataset.bind)state.compose[event.target.dataset.bind]=event.target.value;
});
root.addEventListener('change',event=>{
  if(event.target.classList.contains('scenario-select'))action(event.target.value==='reset'?'reset':'demo:'+event.target.value);
  if(event.target.classList.contains('person-select'))action('as:'+event.target.value);
});
document.addEventListener('keydown',event=>{
  if(studio.mode!=='play')return;
  if(event.key==='Escape') {
    if(state.modal)action('dismiss');
    else if(['quick','draft','photo','voice','transcribe'].includes(state.page))action('cancel');
    else if(!['home','month','family','start'].includes(state.page))action('return');
    else action('gallery');
  }
  if(event.key==='Tab'&&state.modal){
    const items=[...root.querySelectorAll('.sheet button:not(:disabled),.sheet input')];
    if(event.shiftKey&&document.activeElement===items[0]){event.preventDefault();items.at(-1).focus()}
    else if(!event.shiftKey&&document.activeElement===items.at(-1)){event.preventDefault();items[0].focus()}
  }
});
let width=window.innerWidth;
window.addEventListener('resize',()=>{
  const wasNarrow=width<740,wasWide=width>1170;
  width=window.innerWidth;
  if(wasNarrow!==(width<740)||wasWide!==(width>1170))render({keep:true});
  else fit();
});
function loadScene(){
  const name=location.hash.slice(1);
  if(Object.hasOwn(scenarioNames,name))action('demo:'+name);
  else action('gallery');
}
window.addEventListener('hashchange',loadScene);
loadScene();
