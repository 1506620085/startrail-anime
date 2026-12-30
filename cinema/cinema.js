paths.info='M22 12a10 10 0 1 1-20 0 10 10 0 0 1 20 0M12 11v6M12 7v.5'
const scenes=[0,5,2,3,4,6,7,8,9]
function scene(a){
 const n=scenes.indexOf(a.id)
 if(n>=0)return `<div class="still" style="background-position:${n%3*50}% ${Math.floor(n/3)*50}%"></div>`
 if(a.id===1)return '<div class="flame still"></div>'
 return `<div class="crop"><div class="art" ${poster(a)}></div></div>`
}
function nextEpisode(i){
 const {aired,seen}=progress(i)
 return aired.find(e=>!seen.has(e.key))
}
function banner(){
 const i=slides[slide],a=shows[i],r=rec(i),ep=nextEpisode(i)
 return `<section class="billboard ${['flame','witch','sea'][slide]}">
 <div class="pitch"><div class="series"><em>A</em> 精 选 番 剧</div>
 <h1>${a.name}</h1>
 <div class="facts"><strong>★ ${a.score}</strong><span>${a.year}</span><span>全 ${a.episodes} 集</span><span>${a.tags.split(' ').join(' · ')}</span></div>
 <p>${a.summary}</p>
 <div class="actions">${ep?`<button class="primary" onclick="mark(${i},${ep.key})">${icon('check')} 标记第 ${ep.num} 集已看</button>`:`<button class="primary" onclick="change(${i},'fav',${!r.fav})">${fav(i)}${r.fav?'已收藏':'收藏'}</button>`}
 <button onclick="openShow(${i})">${icon('info')} 更多信息</button></div></div>
 <div class="pips">${slides.map((j,k)=>`<button aria-label="${shows[j].name}" aria-pressed="${slide===k}" onclick="slide=${k};render()"></button>`).join('')}</div></section>`
}
function tile(a,index,type){
 const i=a.id,r=rec(i),ep=type==='watch'&&nextEpisode(i)
 if(type==='rank')return `<button class="rank" onclick="openShow(${i})"><em>${index+1}</em><div class="art" ${poster(a)}></div><span>${esc(a.name)}</span></button>`
 return `<article class="tile"><button class="open" onclick="openShow(${i})">
 <div class="picture">${scene(a)}<h3>${esc(a.name)}</h3></div>
 ${type==='watch'?`${bar(r.watched.length,a.episodes)}<div class="caption">${ep?'第 '+ep.num+' 集 · '+esc(ep.title):'已追平'}<span>${r.watched.length} / ${a.episodes||'?'}</span></div>`:''}</button>
 ${ep?`<button class="quick" title="标记第 ${ep.num} 集已看" aria-label="标记${esc(a.name)}第 ${ep.num} 集已看" onclick="mark(${i},${ep.key})">${icon('check')}</button>`:`<button class="quick" aria-label="收藏${esc(a.name)}" onclick="change(${i},'fav',${!r.fav})">${fav(i)}</button>`}</article>`
}
function move(btn,d){
 const row=btn.closest('.shelf').querySelector('.strip')
 const max=row.scrollWidth-row.clientWidth
 row.scrollTo({left:d>0&&row.scrollLeft>=max-2?0:d<0&&row.scrollLeft<2?max:row.scrollLeft+d*row.clientWidth*.82,behavior:'smooth'})
}
function shelfRow(title,list,type,action){
 if(!list.length)return ''
 return `<section class="shelf"><div class="line"><button onclick="${action}"><h2>${title}</h2>${icon('right')}</button>
 <div class="pager"><button aria-label="上一组" onclick="move(this,-1)">${icon('left')}</button><button aria-label="下一组" onclick="move(this,1)">${icon('right')}</button></div></div>
 <div class="strip" data-row="${type}">${list.map((a,n)=>tile(a,n,type)).join('')}</div></section>`
}
function home(){
 const watching=[...scenes.map(i=>shows[i]),...all().filter(a=>!scenes.includes(a.id))].filter(a=>belongs(a.id,5))
 const ranked=shows.filter(a=>a.month===10).sort((a,b)=>b.score-a.score)
 return banner()+'<div class="rows">'+shelfRow('继续追番',watching,'watch','shelf(5)')+
 shelfRow('本季人气榜',ranked,'rank','go(2)')+
 shelfRow('我的收藏',all().filter(a=>belongs(a.id,1)),'fav','shelf(1)')+
 shelfRow('治愈与日常',shows.filter(a=>a.tags.includes('治愈')||a.tags.includes('青春')),'daily',"go(1);genre='治愈';render()")+'</div>'
}
function render(){
 const old=[...document.querySelectorAll('.strip')].map(s=>[s.dataset.row,s.scrollLeft])
 $('nav').innerHTML=[0,1,2,4,3].map(n=>`<button class="${page===n?'here':''}" onclick="go(${n})">${pages[n]}</button>`).join('')
 $('#account').innerHTML=`<span class="art avatar" ${art(db.active%2?1:2)}></span><span>${esc(user().name)}</span>${icon('down')}`
 document.body.classList.toggle('front',!page&&!current())
 if(current())return showDetails(current())
 $('main').innerHTML=page===0?home():page===4?calendar(true):'<h2>'+pages[page]+'</h2>'+collection()
 for(const [key,x] of old)$('[data-row="'+key+'"]')?.scrollTo(x,0)
 document.querySelectorAll('.strip').forEach(s=>s.previousElementSibling.querySelector('.pager').hidden=s.scrollWidth<=s.clientWidth)
}
window.addEventListener('scroll',()=>$('header').classList.toggle('solid',scrollY>40))
window.addEventListener('resize',()=>document.querySelectorAll('.strip').forEach(s=>s.previousElementSibling.querySelector('.pager').hidden=s.scrollWidth<=s.clientWidth))
