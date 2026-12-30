Object.assign(paths,{
 home:'M3 10L12 2L21 10V21H15V14H9V21H3Z',
 grid:'M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z',
 book:'M5 3h14v19l-7-5-7 5z',
 clock:'M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M12 6v6l4 2',
 pen:'M4 16L17 3l4 4L8 20l-5 1zM14 6l4 4',
 stack:'M2 7l10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5'
})
document.addEventListener('keydown',e=>{
 if(e.key==='/'&&!modal.open&&!e.target.matches('textarea,input')){e.preventDefault();input.focus()}
})
const all=()=>[...shows,...imports()]
const belongs=(i,k)=>{
 const r=rec(i)
 return [r.state||r.fav||r.note,r.fav,r.state===2,r.state===3,r.note,r.state===5][k]
}
function shelf(k){go(3);filter=k;render()}
const statusNames=['全部','我的收藏','待看','已看','观后感','在看']
const more=(action,label='查看全部')=>`<button class="more" onclick="${action}">${label}${icon('right')}</button>`
function bar(n,total){return `<div class="bar"><div style="width:${Math.min(100,100*n/Math.max(total,n,1))}%"></div></div>`}
function card(a){
 const i=a.id,r=rec(i),n=r.watched?.length||0
 return `<article><button class="card" onclick="openShow(${i})">
 <div class="art" ${poster(a)}><div class="tag">${r.state===5?'已看 '+n+' / '+(a.episodes||'?')+' 集':statuses[r.state]||'★ '+a.score.toFixed(1)}</div>${r.state===5?bar(n,a.episodes):''}</div>
 <h3>${esc(a.name)}</h3><span>${r.state===5?'预计已播 '+progress(i).aired.length+' 集':esc(a.tags)}</span>
 ${page===3&&r.note?`<p>${esc(r.note)}</p>`:''}</button>
 <button class="love" aria-label="收藏${esc(a.name)}" aria-pressed="${!!r.fav}" onclick="change(${i},'fav',${!r.fav})">${fav(i)}</button></article>`
}
let offset=0
const today=new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'}).format(new Date())
function calendar(full){
 const start=new Date(today).getTime()+(full?offset:0)*86400000
 const rows=all().flatMap(x=>{
 const {a}=progress(x.id)
 return a.eps.filter(e=>e.date&&Date.parse(e.date)>=start&&(!full||Date.parse(e.date)<start+7*86400000)).map(e=>({e,a}))
 }).sort((x,y)=>x.e.date.localeCompare(y.e.date))
 const date=d=>new Date(d).toISOString().slice(5,10).replace('-','.')
 return `<section class="schedule"><div class="line"><h2>${full?date(start)+' — '+date(start+518400000):'近期放送'}</h2>
 ${full?`<div class="actions"><button onclick="offset-=7;render()">上周</button><button onclick="offset=0;render()">今天</button><button onclick="offset+=7;render()">下周</button></div>`:more('go(4)','日历')}</div>
 <div class="panel">${rows.slice(0,full?rows.length:4).map(({a,e})=>`<button class="event" onclick="openShow(${a.id})"><div class="art" ${poster(a)}></div><div><strong>${esc(a.name)}</strong><span>第 ${e.num} 集 · ${esc(e.title)}</span></div><time>${e.date===today?'今天':date(e.date)}</time></button>`).join('')||'这段时间暂无放送安排'}</div></section>`
}
function collection(){
 const genres=['全部',...new Set(all().flatMap(a=>a.tags.split(' ')))]
 const list=page===1?all().filter(a=>(a.name+' '+a.tags).includes(input.value.trim())&&(genre==='全部'||a.tags.split(' ').includes(genre))):page===2?shows.filter(a=>a.month===month):all().filter(a=>belongs(a.id,filter))
 const tabs=page===1?genres:page===2?[10,7,4,1]:[0,1,5,2,3,4]
 return `${page===1?importBar():''}<div class="tabs">${tabs.map((v,j)=>`<button class="${v===(page===1?genre:page===2?month:filter)?'active':''}" onclick="${page===1?'genre=decodeURIComponent(\''+encodeURIComponent(v)+'\')':page===2?'month='+v:'filter='+v};render()">${page===1?esc(v):page===2?'2026 · '+v+' 月':statusNames[v]}</button>`).join('')}</div>
 <div class="grid">${list.map(card).join('')}</div>${list.length?'':'<p>暂无符合条件的番剧</p>'}`
}
