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
const pages=['首页','番剧库','季度新番','我的番单','放送日历'], statuses=['全部','收藏','待看','已看','观后感','在看'], slides=[1,5,6]
let db=JSON.parse(localStorage.getItem('reel-v3')||'null')||{active:0,users:[{name:'小夏',items:{5:{state:5,watched:[1,2,3,4,5,6,7],fav:true},0:{fav:true,state:5,watched:[1,2,3,4]},1:{state:5,watched:[1,2,3,4,5,6]},2:{state:5,watched:[1,2]},6:{state:5,watched:[1,2,3]},3:{state:5,watched:[1,2,3,4,5]},9:{state:5,watched:[1,2,3,4,5,6,7,8]},10:{fav:true},4:{state:2},8:{state:3,note:'橘猫选的第一份甜点，和我小时候最喜欢的一样。'},7:{state:2}}},{name:'阿澈',items:{}}]}
const user=()=>db.users[db.active], rec=i=>user().items[i]||{}
let page=0,slide=0,month=10,filter=0,genre='全部'
const art=i=>`style="background-position:${i%4*100/3}% ${Math.floor(i/4)*50}%"`
const fav=i=>icon('heart',rec(i).fav)
$('#search').insertAdjacentHTML('afterbegin',icon('search'))
input.oninput=()=>{leaveDetail();page=1;genre='全部';render();scrollTo(0,0)}
function go(p){leaveDetail();page=p;filter=0;genre='全部';input.value='';render();window.scrollTo(0,0)}
function save(){localStorage.setItem('reel-v3',JSON.stringify(db));render()}
function change(i,k,v){
 user().items[i]={...rec(i),[k]:v}
 save()
}
function popup(html){
 modal.innerHTML=`<button class="close" aria-label="关闭" onclick="modal.close()">${icon('close')}</button>`+html
 if(!modal.open)modal.showModal()
}
modal.onclick=e=>{if(e.target===modal)modal.close()}
function accounts(){
 popup(`<section class="accounts"><h2>切换本地账号</h2>${db.users.map((u,j)=>`<button onclick="db.active=${j};save();modal.close()"><span class="art avatar" ${art(j%2?1:2)}></span>${esc(u.name)} ${j===db.active?icon('check'):''}</button>`).join('')}
 <form><input maxlength="12" required placeholder="新账号昵称"><button class="primary">创建账号</button></form></section>`)
 $('dialog form').onsubmit=e=>{e.preventDefault();const name=$('dialog form input').value.trim();if(!name||db.users.some(u=>u.name===name))return alert('请输入未使用的昵称');db.active=db.users.push({name,items:{}})-1;save();modal.close()}
}

