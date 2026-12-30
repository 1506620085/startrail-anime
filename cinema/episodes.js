const imports=()=>Object.values(db.catalog||{})
const findShow=id=>shows[id]||db.catalog?.[id]
const current=()=>location.hash.match(/^#show\/(\d+)$/)?.[1]
const poster=a=>!a.bgm?art(a.id):a.cover?`style="background: #dae4ff url('${a.cover}') center/cover"`:'style="background:#dae4ff"'
const drafts=new Map()
const draftKey=i=>db.active+'-'+i
function leaveDetail(){
 if(current())history.replaceState(null,'',location.pathname+location.search)
 document.title='ANIREEL · 发现与记录动漫'
}
function openShow(i){
 history.pushState({detail:true},'','#show/'+i)
 render()
 window.scrollTo(0,0)
}
function backToList(){if(history.state?.detail)history.back();else go(page)}
window.onpopstate=()=>{document.title='ANIREEL · 发现与记录动漫';render()}

function importBar(){
 return `<form class="import" onsubmit="event.preventDefault();loadSubject(this.elements.bgm.value,this)">
 <strong>Bangumi</strong><input name="bgm" required pattern="[1-9][0-9]{0,8}" inputmode="numeric" placeholder="条目 ID，例如 253" aria-label="Bangumi 条目 ID">
 <button class="primary">读取简介</button><output></output></form>`
}
async function request(path){
 const res=await fetch('https://api.bgm.tv/v0/'+path,{signal:AbortSignal.timeout(15000)})
 if(!res.ok)throw Error(res.status)
 return res.json()
}
async function loadSubject(id,form){
 const button=form.querySelector('button'),out=form.querySelector('output')
 button.disabled=true
 out.textContent='正在读取…'
 try{
  const s=await request('subjects/'+id)
  if(s.type!==2){out.textContent='请输入动画条目 ID';return}
  const rows=[]
  let total
  do{
   const res=await request('episodes?subject_id='+id+'&type=0&limit=100&offset='+rows.length)
   total=res.total
   if(!res.data.length)break
   rows.push(...res.data)
  }while(rows.length<total)
  if(!form.isConnected)return
  const eps=rows.sort((a,b)=>a.sort-b.sort).map((e,n)=>({
   key:e.id,num:e.sort??n+1,title:e.name_cn||e.name||'标题待公布',date:validDate(e.airdate)
  }))
  const key=1000000000+Number(id),cover=s.images?.large||s.images?.common||''
  const item={id:key,bgm:Number(id),name:s.name_cn||s.name,summary:s.summary||'暂无简介',tags:'动画',score:s.rating?.score||0,
   cover:/^https:\/\/[\w.-]+\/[\w/.%-]+$/.test(cover)?cover:'',start:validDate(s.date),episodes:s.eps||0,eps}
  db.catalog??={}
  db.catalog[key]=item
  localStorage.setItem('reel-v3',JSON.stringify(db))
  openShow(key)
 }catch(e){out.textContent=e.name==='QuotaExceededError'?'本地存储空间不足':'读取失败，请检查条目 ID 或网络后重试'}
 finally{button.disabled=false}
}
const validDate=d=>/^\d{4}-\d{2}-\d{2}$/.test(d)&&d>'0000-00-00'?d:''
const titles=[
 '踏入林间|风的路标|古桥上的约定|迷途的幼鹿|雨夜来客|精灵的歌|失落的地图|白花开时|山谷里的灯|守林人|最后的种子|回到森林',
 '余烬|残城|红莲|无名之火|试炼|暗巷|断刃|危城|火种|失控|逆流|燃尽|废墟之下|反击|旧友|焰心|代价|灰色黎明|未寄的信|重铸|城门|破晓|归来|永不熄灭',
 '初音|招募社员|走调的吉他|雨天合奏|第一次登台|练习室|谱写春天|分歧|花瓣落下|最后的彩排|毕业典礼|再唱一次',
 '唤醒|云上来信|同步|模拟战|新队员|上升气流|失联|迫降|白色巨人|求救信号|禁区|云端|风暴眼|航线|重启|地平线|回声|归航|引力|黎明之前|突破|晴空|最终指令|新的天空',
 '替补席|发球|接应|拦网|合宿|强敌|失分|决胜局|再跳一次|赛点|传给我|顶点',
 '满月之夜|梦的碎片|紫色蝴蝶|钟楼|迷雾|星图|夜行列车|月光瓶|失眠者|魔女的约定|最后一梦|月食|晚安',
 '海边的邮筒|重逢|沿海列车|潮汐|旧照片|烟火大会|雨中的车站|回信|告别之前|迟到的约定|夏日尽头|听见海风'
]
function sample(a){
 const start=Date.UTC(a.year,a.month-1,8+a.id%6),date=n=>new Date(start+n*604800000).toISOString().slice(0,10)
 const names=titles[a.id]?.split('|')||'相遇|新的伙伴|意外的访客|秘密|远行|转折点|抉择|错过|再出发|约定|重逢|终点|明天|回忆|旅途|星夜|故人|方向|等待|心愿|天亮之前|答案|再见|归途'.split('|')
 return {...a,start:date(0),eps:Array.from({length:a.episodes},(_,n)=>({key:n+1,num:n+1,title:names[n],date:date(n)}))}
}
function progress(i){
 const a=shows[i]?sample(shows[i]):findShow(i),r=rec(i)
 const today=new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'}).format(new Date())
 const aired=a.eps.filter(e=>e.date&&e.date<=today)
 const next=a.eps.filter(e=>e.date>today).sort((x,y)=>x.date.localeCompare(y.date))[0]
 const seen=new Set(r.watched??(r.state===3?aired.map(e=>e.key):[]))
 const done=a.eps.filter(e=>seen.has(e.key)).length
 return {a,r,aired,next,seen,done}
}
function mark(i,key){
 const {a,aired,seen}=progress(i)
 if(key==='all')aired.forEach(e=>seen.add(e.key))
 else if(seen.has(key))seen.delete(key)
 else if(aired.some(e=>e.key===key))seen.add(key)
 const state=seen.size?(a.episodes&&a.eps.length>=a.episodes&&a.eps.every(e=>seen.has(e.key))?3:5):0
 user().last=Number(i)
 user().items[i]={...rec(i),watched:[...seen],state}
 save()
}
function showDetails(i){
 if(!findShow(i))return go(1)
 const {a,r,aired,next,seen,done}=progress(i)
 const pending=aired.find(e=>!seen.has(e.key)),end=a.episodes&&aired.length>=a.episodes&&!next
 const complete=r.state===3
 document.title=a.name+' · ANIREEL'
 const metric=(label,value)=>`<div><span>${label}</span><strong>${value}</strong></div>`
 $('main').innerHTML=`<button class="back" onclick="backToList()">${icon('left')} 返回${pages[page]}</button>
 <section class="intro panel ${a.id===5?"witch":a.id===1?"flame":a.id===6?"sea":""}"><div class="art" ${poster(a)}></div><div>
 <div class="source">${a.bgm?`<a href="https://bgm.tv/subject/${a.bgm}" target="_blank" rel="noopener">Bangumi #${a.bgm} ↗</a>`:'ANIREEL · 示例条目'}　 /　 ${esc(a.tags)}</div>
 <h1>${esc(a.name)} <b>★ ${a.score?a.score.toFixed(1):'暂无评分'}</b></h1>
 <h3>番剧简介</h3><p>${esc(a.summary)}</p>
 <div class="actions"><button class="${r.fav?'active':''}" onclick="change(${i},'fav',${!r.fav})">${fav(i)}${r.fav?'已收藏':'收藏'}</button>
 ${!done?`<button class="${r.state===2?'active':''}" onclick="change(${i},'state',${r.state===2?0:2})">${icon('plus')}待看</button>`:''}
 <button class="primary" ${pending?`onclick="mark(${i},'all')"`:'disabled'}>${icon('check')}${complete?'已看完':pending?(end?'标记全部已看':'看到最新集'):'暂无待看集'}</button></div></div></section>
 <section class="metrics panel">${metric('总集数',a.episodes?a.episodes+' 集':'待定')}${metric('预计已播',aired.length+' 集')}${metric('个人已看',done+' 集')}${metric('放送日期',a.start||'待定')}${metric('下一集放送',next?'第 '+next.num+' 集 · '+next.date:end?'已完结':'待公布')}</section>
 <div class="columns"><section class="panel"><h2>${icon('calendar')}分集列表 <small>正篇</small></h2>
 <p class="muted">按单集放送日期估算，含今天。日期未公布的集数暂不计入。</p>
 ${a.eps.map(e=>{const watched=seen.has(e.key),available=aired.includes(e);return `<div class="episode"><span>EP. ${String(e.num).padStart(2,'0')}</span><strong>${esc(e.title)}</strong><time>${e.date||'日期待定'}</time>
 <button class="${watched?'active':''}" ${available||watched?`onclick="mark(${i},${e.key})"`:'disabled'}>${watched?icon('check')+'已看':available?'标为已看':e.date?'未播':'待定'}</button></div>`}).join('')||'暂无分集资料'}</section>
 <aside><section class="panel"><h2>我的进度</h2><progress value="${done}" max="${Math.max(a.episodes,a.eps.length,1)}"></progress>
 <div class="muted">${done} / ${a.episodes||'?'} 集</div><h3>${pending?'下一集待看':complete?'已全部看完':end?'暂无待看集':'等待更新'}</h3>
 ${pending?`<p>第 ${pending.num} 集 · ${esc(pending.title)}</p><button class="primary" onclick="mark(${i},${pending.key})">看完这集 ${icon('check')}</button>`:''}</section>
 <section class="panel"><h2>我的观后感</h2>${complete||done||r.note?`<textarea placeholder="记录此刻的感受…" oninput="drafts.set(draftKey(${i}),this.value)">${esc(drafts.get(draftKey(i))??r.note??'')}</textarea>
 <button class="primary" onclick="saveNote(${i})">保存记录</button><output></output>`:'<p class="muted">标记看过的单集后即可记录。</p>'}</section></aside></div>`
}
function saveNote(i){
 const note=$('textarea').value.trim()
 drafts.delete(draftKey(i))
 change(i,'note',note)
 $('aside output').textContent='已保存'
}
render()

