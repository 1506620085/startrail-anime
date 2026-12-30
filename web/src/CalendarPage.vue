<script setup lang="ts">
import {computed,ref,onMounted,onBeforeUnmount} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {useInfiniteQuery,type InfiniteData} from '@tanstack/vue-query'
import {ChevronLeft,ChevronRight,CalendarDays} from '@lucide/vue'
import {get} from './api/catalog'
import {request} from './api/library'
import {useSession} from './session'
import {discovery,usePreferences} from './api/preferences'
import PosterImage from './PosterImage.vue'
import StatePanel from './StatePanel.vue'

type Showing={subjectId:number;title:string;poster:string;episodeId:number;sort:number;episodeTitle:string;airdate:string|null;syncedAt:string}
type Schedule={items:Showing[];nextCursor:number|null;today:string;archiveAt:string|null}
const session=useSession(),route=useRoute(),router=useRouter()
const shanghai=new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'})
const today=ref(shanghai.format(new Date()))
let timer:number
onMounted(()=>{timer=window.setInterval(()=>{today.value=shanghai.format(new Date())},60000)})
onBeforeUnmount(()=>window.clearInterval(timer))
function shift(date:string,n:number){
  const d=new Date(date+'T00:00:00Z')
  d.setUTCDate(d.getUTCDate()+n)
  return d.toISOString().slice(0,10)
}
const anchor=computed(()=>{
  const input=String(route.query.day||'')
  if(!/^(19|20|21)\d\d-\d\d-\d\d$/.test(input)||!Number.isFinite(Date.parse(input)))return today.value
  return shift(input,0)===input?input:today.value
})
const days=computed(()=>{
  const weekday=(new Date(anchor.value+'T00:00:00Z').getUTCDay()+6)%7
  return Array.from({length:7},(_,i)=>shift(anchor.value,i-weekday))
})
const labels=['周一','周二','周三','周四','周五','周六','周日']
const mine=computed(()=>route.query.mine==='1')
const preferences=usePreferences()
const all=ref(false)
const filtered=computed(()=>!mine.value&&(preferences.value.regions.length+preferences.value.platforms.length)>0)
const undated=computed(()=>route.query.view==='pending')
const single=computed(()=>route.query.view==='day')
function navigate(day:string,view='week'){
  router.push({query:{...route.query,day,view:view==='week'?undefined:view}})
}
function toggleMine(){
  const target={path:'/calendar',query:{...route.query,mine:mine.value?undefined:'1'}}
  if(!mine.value&&!session.account)return router.push({path:'/account/login',query:{from:router.resolve(target).fullPath}})
  router.push(target)
}
const query=computed(()=>new URLSearchParams({
  from:single.value?anchor.value:days.value[0],to:single.value?anchor.value:days.value[6],
  undated:String(undated.value)
}).toString()+(filtered.value&&!all.value?'&'+discovery(preferences.value).toString():''))
const {data,error,isPending,refetch,hasNextPage,fetchNextPage,isFetchingNextPage}=useInfiniteQuery<
  Schedule,Error,InfiniteData<Schedule,number>,readonly [string,string,string,string],number>({
  queryKey:computed(()=>[mine.value?'me':'public',mine.value?session.account?.id??'':'','calendar',query.value] as const),
  enabled:computed(()=>!mine.value||!!session.account),
  initialPageParam:0,
  queryFn:({queryKey,signal,pageParam})=>{
    const path='calendar?'+queryKey[3]+'&cursor='+pageParam
    return queryKey[0]==='me'?request<Schedule>(session,queryKey[1],'me/'+path,{signal}):get<Schedule>(path,signal)
  },
  getNextPageParam:last=>last.nextCursor??undefined,retry:false
})
const items=computed(()=>data.value?.pages.flatMap(page=>page.items)??[])
const groups=computed(()=>{
  const map=new Map<string,Showing[]>()
  for(const item of items.value){
    const key=item.airdate||'待公布'
    if(!map.has(key))map.set(key,[])
    map.get(key)!.push(item)
  }
  return Array.from(map,([day,shows])=>({day,shows}))
})
const lastSync=computed(()=>{
  const times=items.value.map(item=>Date.parse(item.syncedAt))
  const archive=data.value?.pages[0].archiveAt
  if(archive)times.push(Date.parse(archive))
  return times.length?new Date(Math.max(...times)).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai'}):''
})
</script>

<template>
  <section class="panel planner">
    <div class="toolbar">
      <div class="arrows">
        <button aria-label="上一周" @click="navigate(shift(anchor,-7))"><ChevronLeft/></button>
        <h2>{{days[0]}} — {{days[6]}}</h2>
        <button aria-label="下一周" @click="navigate(shift(anchor,7))"><ChevronRight/></button>
      </div>
      <button class="today" @click="navigate(today,'day')"><CalendarDays/>今天</button>
    </div>
    <div class="week">
      <button v-for="(day,index) in days" :key="day" :class="{current:day===today,active:single&&day===anchor}"
        :aria-pressed="single&&day===anchor" @click="navigate(day,'day')">
        <span>{{labels[index]}}</span><strong>{{day.slice(5).replace('-','/')}}</strong>
      </button>
    </div>
    <div class="tabs">
      <button :class="{active:!single&&!undated}" @click="navigate(anchor)">整周</button>
      <button :class="{active:undated}" @click="navigate(anchor,'pending')">日期待公布</button>
      <button v-if="filtered" :aria-pressed="!all" :class="{active:!all}" @click="all=!all">按偏好</button>
      <button class="only" :aria-pressed="mine" :class="{active:mine}" :disabled="!session.ready" @click="toggleMine">只看我追的番</button>
    </div>
  </section>
  <p class="muted">{{undated?'以下正篇尚无放送日期，不受周次限制。':'按上海日期展示已收录的正篇。'}}{{mine?'范围为在看和待看。':''}}
    <span v-if="lastSync">资料最近更新于 {{lastSync}}</span>
  </p>
  <StatePanel v-if="mine&&session.ready&&!session.account" kind="empty" text="登录后查看个人放送日程">
    <RouterLink :to="{path:'/account/login',query:{from:route.fullPath}}">登录</RouterLink>
  </StatePanel>
  <StatePanel v-else-if="isPending" kind="loading" text="正在读取放送日程…"/>
  <StatePanel v-else-if="error&&!items.length" kind="error" text="暂时无法加载放送日程" @retry="refetch()"/>
  <StatePanel v-else-if="!items.length" kind="empty" text="没有符合条件的放送记录">
    <RouterLink to="/season">浏览季度新番</RouterLink>
  </StatePanel>
  <template v-else>
    <section v-for="group in groups" :key="group.day">
      <div class="line"><h2>{{group.day}}　{{labels[days.indexOf(group.day)]||''}}</h2></div>
      <div class="shows">
        <RouterLink v-for="item in group.shows" :key="item.episodeId" class="panel showing" :to="'/subject/'+item.subjectId">
          <PosterImage :src="item.poster" :title="item.title"/>
          <div><span>第 {{item.sort}} 集</span><h3>{{item.title}}</h3><div class="muted">{{item.episodeTitle}}</div></div>
        </RouterLink>
      </div>
    </section>
    <button class="load" v-if="hasNextPage" :disabled="isFetchingNextPage" @click="fetchNextPage()">
      {{isFetchingNextPage?'正在加载…':error?'重新加载':'更多日程'}}
    </button>
  </template>
</template>

<style scoped>
.toolbar,.arrows{display:flex;align-items:center;gap:12px}
.toolbar{justify-content:space-between;flex-wrap:wrap}
.arrows button,.today{color:var(--accent);min-height:36px}
.week{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:8px;margin:18px 0}
.week button{display:grid;justify-items:center;gap:3px;background:#ffffff06;border-radius:12px;padding:12px 0;border:1px solid transparent}
.week button.current{border-color:#786391}
.week button.active{background:#473663}
.week span{font-size:13px;color:var(--soft)}
.tabs{margin:0}
.only{margin-left:auto}
.shows{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(100%,300px),1fr));gap:14px}
.showing{display:grid;grid-template-columns:70px minmax(0,1fr);align-items:center;gap:14px;padding:14px;overflow-wrap:anywhere}
.showing h3{color:#fff;margin:4px 0}
.showing span{font-size:13px}
.showing:hover{border-color:var(--accent)}
@media(max-width:650px){.planner{padding:12px}.week{gap:2px}.week strong,.week span{font-size:11px}.tabs button{font-size:12px;padding:0 8px}.arrows{gap:4px}.arrows h2{font-size:15px}.toolbar{gap:4px}.today{font-size:13px}.today svg{display:none}}
</style>
