const $=s=>document.querySelector(s), modal=$('dialog'), input=$('input')
const paths={
 search:'M18 10a8 8 0 1 1-16 0 8 8 0 0 1 16 0M16 16l6 6',
 down:'M6 9l6 6 6-6',right:'M9 5l7 7-7 7',left:'M15 5l-7 7 7 7',
 heart:'M12 21S2 14 2 8a5.5 5.5 0 0 1 10-3 5.5 5.5 0 0 1 10 3q0 6-10 13Z',
 plus:'M4 12h16M12 4v16',check:'M3 12l6 6L21 5',close:'M5 5l14 14M19 5L5 19',
 calendar:'M3 7q0-3 3-3h12q3 0 3 3v12q0 2-2 2H5q-2 0-2-2ZM7 2v5M17 2v5M3 10h18M8 15l3 3 5-5',
 spark:'M10 3Q11 12 19 13Q11 14 10 22Q9 14 1 13Q9 12 10 3ZM19 1v7M15.5 4.5h7'
}
const icon=(n,fill=false)=>`<svg viewBox="0 0 24 24" fill="${fill?'currentColor':'none'}" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="${paths[n]}"/></svg>`
const esc=s=>s.replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;')
const pages=['发现','番剧库','季度新番','我的番单'], statuses=['全部','收藏','待看','已看','观后感','在看'], slides=[6,0,2]
let db=JSON.parse(localStorage.getItem('fanyu1')||'null')||{active:0,users:[{name:'小夏',items:{0:{fav:true},8:{state:3,note:'橘猫选的第一份甜点，和我小时候最喜欢的一样。'},7:{state:2}}},{name:'阿澈',items:{}}]}
const user=()=>db.users[db.active], rec=i=>user().items[i]||{}
let page=0,slide=0,month=10,filter=0,genre='全部'
const art=i=>`style="background-position:${i%4*100/3}% ${Math.floor(i/4)*50}%"`
const fav=i=>icon('heart',rec(i).fav)
$('#search').insertAdjacentHTML('afterbegin',icon('search'))
input.oninput=()=>{leaveDetail();page=1;genre='全部';render()}
function go(p){leaveDetail();page=p;filter=0;genre='全部';input.value='';render();window.scrollTo(0,0)}
function save(){localStorage.setItem('fanyu1',JSON.stringify(db));render()}
function change(i,k,v){
 user().items[i]={...rec(i),[k]:v}
 save()
}
function hero(){
 const i=slides[slide],a=shows[i],r=rec(i)
 return `<section class="hero">${slide?`<div class="art wide" ${art(i)}></div>`:''}
 <div class="copy"><span class="badge">${icon('spark')} 今日推荐</span>
 <h1>${a.name}</h1><div class="meta"><b>★ ${a.score}</b> <i></i> ${a.year}年 <i></i> 全${a.episodes}集 <i></i> ${a.tags.split(' ').join(' · ')}</div>
 <p>${a.summary}</p>
 <div class="actions"><button class="primary" onclick="openShow(${i})">查看详情 ${icon('right')}</button>
 <button class="glass" onclick="change(${i},'fav',${!r.fav})">${fav(i)} ${r.fav?'已收藏':'收藏'}</button></div></div>
 <div class="dots">${slides.map((_,j)=>`<button aria-label="推荐 ${j+1}" class="${slide===j?'on':''}" onclick="slide=${j};render()"></button>`).join('')}</div>
 <div class="arrows">${['left','right'].map((n,j)=>`<button aria-label="${j?'下一部':'上一部'}" onclick="slide=(slide+${j?1:2})%3;render()">${icon(n)}</button>`).join('')}</div></section>`
}
function card(a){
 const i=a.id,r=rec(i)
 return `<article><button class="card" onclick="openShow(${i})"><div class="art" ${poster(a)}><span class="rating">★ <strong>${a.score.toFixed(1)}</strong></span>${r.state?`<small>${statuses[r.state]}</small>`:''}</div>
 <h3>${esc(a.name)}</h3><div class="muted">${esc(a.tags.split(' ').slice(0,2).join(' / '))} · ${r.watched?.length?'已看 '+r.watched.length+'/':'全'}${a.episodes||'?'}集</div>
 ${page===3&&r.note?`<p>${esc(r.note)}</p>`:''}</button>
 <button aria-label="收藏${a.name}" aria-pressed="${!!r.fav}" class="love" onclick="change(${i},'fav',${!r.fav})">${fav(i)}</button></article>`
}
function tabs(list,current,key){return list.map(v=>`<button class="${current===v?'active':''}" onclick="${key}=${typeof v==='number'?v:"'"+v+"'"};render()">${key==='month'?v+'月':key==='filter'?statuses[v]:v}</button>`).join('')}
function render(){
 $('nav').innerHTML=pages.map((v,j)=>`<button class="${page===j?'selected':''}" onclick="go(${j})">${v}</button>`).join('')
 $('#account').innerHTML=`<span class="art avatar" ${art(db.active%2?1:2)}></span><span>${esc(user().name)}</span>${icon('down')}`
 if(current())return showDetails(current())
 let list=shows,title=pages[page],bar='',q=input.value.trim()
 if(page===1){
 if(q)title='搜索结果'
 list=[...shows,...imports()].filter(a=>(a.name+' '+a.tags).includes(q)&&(genre==='全部'||a.tags.split(' ').includes(genre)))
 bar=tabs(['全部',...new Set([...shows,...imports()].flatMap(a=>a.tags.split(' ')))],genre,'genre')
 }else if(page===3){
 bar=tabs([0,1,2,5,3,4],filter,'filter')
 list=[...shows,...imports()].filter(({id})=>{const r=rec(id);return [r.fav||r.state||r.note||r.watched?.length,r.fav,r.state===2,r.state===3,r.note,r.state===5][filter]})
 }else{
 title=page?'2026 年季度新番':'本季新番'
 bar=tabs([10,7,4,1],month,'month')
 list=list.filter(a=>a.month===month)
 }
 $('main').innerHTML=(page?'':hero())+`<div class="heading"><h2>${icon(page===3?'heart':page===1?'search':'calendar')}${title}</h2><div class="tabs">${bar}</div>${page?`<span class="count">共 ${list.length} 部</span>`:`<button class="more" onclick="go(2)">查看全部 ${icon('right')}</button>`}</div>
 ${page===1?importBar():''}<div class="grid">${list.map(card).join('')}</div>${list.length?'':'<center>这里暂时没有番剧<button class="primary" onclick="go(1)">浏览番剧库</button></center>'}`+
 (!page?`<div class="heading"><h2>${icon('spark')}口碑佳作</h2><button class="more" onclick="go(1)">全部番剧 ${icon('right')}</button></div><div class="grid">${shows.filter(a=>a.month!==month).sort((a,b)=>b.score-a.score).slice(0,6).map(card).join('')}</div>`:'')
}
function popup(html){
 modal.innerHTML=`<button class="close" aria-label="关闭" onclick="modal.close()">${icon('close')}</button>`+html
 if(!modal.open)modal.showModal()
}
modal.onclick=e=>{if(e.target===modal)modal.close()}
function accounts(){
 popup(`<section class="accounts"><h2>切换本地账号</h2>${db.users.map((u,j)=>`<button onclick="db.active=${j};save();modal.close()"><span class="art avatar" ${art(j%2?1:2)}></span>${esc(u.name)} ${j===db.active?icon('check'):''}</button>`).join('')}
 <form><input maxlength="12" required placeholder="新账号昵称"><button class="primary">创建账号</button></form></section>`)
 $('form').onsubmit=e=>{e.preventDefault();const name=$('form input').value.trim();if(!name||db.users.some(u=>u.name===name))return alert('请输入未使用的昵称');db.active=db.users.push({name,items:{}})-1;save();modal.close()}
}

