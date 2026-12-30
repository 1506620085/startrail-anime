<script setup lang="ts">
import {computed,inject,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {Search,RefreshCw} from '@lucide/vue'
import {useSession} from './session'
import {useOptions,usePreferences,type Dimension} from './api/preferences'
import {season,usePages,useOnlineSearch,useImport,type Card} from './api/catalog'
import {combineResults,confirmation,groupAdditions,modes,shouldSearchOnline} from './api/search'
import MatchRows from './MatchRows.vue'
import Tiles from './Tiles.vue'
import StatePanel from './StatePanel.vue'

const route=useRoute(),router=useRouter(),session=useSession()
const confirmed=inject(confirmation)!
const seasonal=route.path==='/season'
const now=season()
const keyword=computed(()=>String(route.query.q||'').trim())
const preferences=usePreferences()
const {data:options,isError:optionsError}=useOptions()
const dimensions={region:'地区',platform:'发行形式',genre:'题材',airing:'放送状态',audience:'受众',origin:'创作来源',form:'作品形式'} as const
const applyPreference=computed(()=>keyword.value?!preferences.value.searchAll:seasonal)
function selected(key:Dimension){
  const value=route.query[key]
  if(value==='all')return ''
  if(value)return String(value)
  if(!applyPreference.value)return ''
  if(key==='region')return preferences.value.regions.join(',')
  if(key==='platform')return preferences.value.platforms.join(',')
  return ''
}
const year=computed(()=>String(route.query.year||(seasonal?now.year:'')))
const quarter=computed(()=>String(route.query.quarter||(seasonal?now.quarter:'')))
const continuing=computed(()=>seasonal&&route.query.continuing==='true')
const filtered=computed(()=>!!(year.value||quarter.value||route.query.tag||
  (Object.keys(dimensions) as Dimension[]).some(key=>selected(key))))
const years=Array.from({length:now.year+3-1900},(_,n)=>now.year+2-n)
const path=computed(()=>{
  const params=new URLSearchParams()
  if(continuing.value)params.set('continuing','true')
  for(const key of Object.keys(dimensions) as Dimension[]){
    const value=selected(key)
    if(value)params.set(key,value)
  }
  if(preferences.value.preferChinese)params.set('preferChinese','true')
  for(const [key,value] of Object.entries({q:keyword.value,year:year.value,quarter:quarter.value,tag:route.query.tag})){
    if(value)params.set(key,String(value))
  }
  return 'subjects?'+params.toString()
})
function filter(key:string,value:string){
  confirmed.value=''
  const query={...route.query,[key]:value||(applyPreference.value&&['platform','region'].includes(key)?'all':undefined)}
  if(key==='year'&&!value)delete query.quarter
  if(key==='quarter'&&value&&!year.value)query.year=String(now.year)
  router.replace({query})
}
function select(key:string,event:Event){filter(key,(event.target as HTMLSelectElement).value)}
function moveQuarter(delta:number){
  const index=Number(year.value)*4+Number(quarter.value)-1+delta
  router.push({query:{...route.query,year:String(Math.floor(index/4)),quarter:String(index%4+1)}})
}
const {items,isPending,current,isError,refetch,hasNextPage,fetchNextPage,isFetchingNextPage}=usePages<Card>(path,'catalog')
const manual=ref(false)
watch([keyword,()=>session.account?.id],()=>manual.value=false)
const remote=computed(()=>!!keyword.value&&(manual.value||shouldSearchOnline(
  preferences.value.searchMode,confirmed.value===keyword.value,current.value,items.value.length)))
function toggleSearch(){
  manual.value=!remote.value
  confirmed.value=''
}
const mode=computed(()=>modes.find(([key])=>key===preferences.value.searchMode))
const {items:matches,isFetching:searching,error:searchError,refetch:retrySearch,hasNextPage:more,fetchNextPage:next,
  isFetchingNextPage:loadingMore,isFetchNextPageError:moreError,firstPage,stale,refreshing,refreshError,refresh}=useOnlineSearch(keyword,remote)
const combined=computed(()=>combineResults(items.value,matches.value))
const groups=computed(()=>groupAdditions(keyword.value,items.value.length>0,combined.value.additions))
const {busy,failure,open}=useImport()
const resumeId=computed(()=>{
  const value=route.query.resumeImport
  return typeof value==='string'&&/^[1-9]\d{0,14}$/.test(value)?Number(value):0
})
const fetchedAt=computed(()=>firstPage.value?.fetchedAt&&new Date(firstPage.value.fetchedAt).toLocaleString(
  'zh-CN',{dateStyle:'short',timeStyle:'short'}))
</script>
<template>
  <div v-if="seasonal" class="tabs">
    <button :class="{active:!continuing}" @click="filter('continuing','')">首播新番</button>
    <button :class="{active:continuing}" @click="filter('continuing','true')">跨季续播</button>
    <button :disabled="Number(year)<=1900&&quarter==='1'" @click="moveQuarter(-1)">‹ 上一季</button>
    <button @click="router.push({path:'/season',query:continuing?{continuing:'true'}:{}})">本季</button>
    <button :disabled="Number(year)>=now.year+2&&quarter==='4'" @click="moveQuarter(1)">下一季 ›</button>
  </div>
  <div class="filters">
    <select aria-label="年份" :value="year" @change="select('year',$event)">
      <option v-if="!seasonal" value="">全部年份</option>
      <option v-for="n in years" :key="n" :value="n">{{n}} 年</option>
    </select>
    <select aria-label="季度" :value="quarter" @change="select('quarter',$event)">
      <option v-if="!seasonal" value="">全部季度</option>
      <option v-for="(title,index) in ['冬季 · 1 月','春季 · 4 月','夏季 · 7 月','秋季 · 10 月']" :key="index" :value="index+1">{{title}}</option>
    </select>
    <select v-for="(title,key) in dimensions" :key="key" :aria-label="title"
        :value="selected(key)" :class="{chosen:selected(key)}" @change="select(key,$event)">
      <option value="">全部{{title}}</option>
      <option v-if="selected(key).includes(',')" :value="selected(key)">我的{{title}}偏好</option>
      <option v-for="item in options?.[key]" :key="item">{{item}}</option>
    </select>
    <span v-if="optionsError" role="alert">分类加载失败，请刷新</span>
    <button v-if="route.query.tag" @click="filter('tag','')">{{route.query.tag}} ×</button>
    <RouterLink v-if="keyword&&filtered" :to="{path:'/catalog',query:{q:keyword,region:'all',platform:'all'}}">在全部动画中搜索</RouterLink>
    <RouterLink v-else-if="!keyword&&Object.keys(route.query).length" :to="route.path">重置筛选</RouterLink>
  </div>
  <div class="line">
    <div>
      <h2>{{keyword?'“'+keyword+'”':seasonal?year+' 年第 '+quarter+' 季'+(continuing?'续播':'首播'):'本地收录'}}</h2>
      <span v-if="keyword&&mode" class="muted">{{mode[1]}} · {{mode[2]}}</span>
    </div>
    <button v-if="keyword" class="lookup" @click="toggleSearch">
      <Search/>{{remote?'收起补搜':'在 Bangumi 补搜'}}
    </button>
  </div>
  <div v-if="resumeId&&session.account" class="panel online matches">
    <span>继续同步 {{combined.unique.get(resumeId)?.title}}（Bangumi #{{resumeId}}）？</span>
    <button :disabled="!!busy" @click="open(resumeId)">{{busy?'同步中…':'确认同步并查看'}}</button>
    <button :disabled="!!busy" @click="filter('resumeImport','')">取消</button>
  </div>
  <p v-if="failure" role="alert">{{failure}}</p>
  <section v-if="remote" class="panel matches">
    <div class="online">
      <h3>Bangumi 补搜<span v-if="firstPage"> · 额外匹配 {{combined.additions.length}} 部</span></h3>
      <button v-if="firstPage" :disabled="searching||refreshing" @click="refresh"><RefreshCw/>{{refreshing?'刷新中…':'重新补搜'}}</button>
    </div>
    <p v-if="searching&&!loadingMore" role="status">正在补搜…</p>
    <p v-else-if="stale||refreshError" role="status">上游数据暂未更新，保留已有结果{{fetchedAt?' · '+fetchedAt:''}}。</p>
    <p v-else-if="firstPage" class="muted">{{firstPage.cached?'已读取缓存':'已同步'}}{{fetchedAt?' · '+fetchedAt:''}}</p>
    <p v-if="firstPage&&!combined.unique.size" class="muted">没有可展示的补搜结果。</p>
    <p v-else-if="combined.unique.size" class="muted">补搜不受本地筛选限制。重复条目已合并到下方本地卡片，登录后可补全资料。</p>
    <MatchRows :items="groups.direct" :busy="busy" @open="open"/>
    <details v-if="groups.other.length" :key="keyword">
      <summary>其他匹配 · {{groups.other.length}} 部</summary>
      <p class="muted">这些作品的中文名或原名没有直接匹配搜索词，可能通过别名匹配。</p>
      <MatchRows :items="groups.other" :busy="busy" @open="open"/>
    </details>
    <template v-if="searchError">
      <p role="alert">Bangumi 补搜未完成，本地结果仍可查看。也可以在顶部输入作品编号单独补搜。</p>
      <button @click="moreError?next():retrySearch()">重试补搜</button>
    </template>
    <button v-else-if="more" class="load" :disabled="searching||refreshing" @click="next()">{{loadingMore?'正在补搜…':'更多补搜结果'}}</button>
  </section>
  <StatePanel v-if="isPending" kind="loading" text="正在查询本地番剧库…"/>
  <StatePanel v-else-if="isError&&!items.length" kind="error" text="暂时无法读取本地目录" @retry="refetch()"/>
  <template v-else-if="items.length">
    <p v-if="keyword" class="muted">本地{{filtered?'筛选后':''}}匹配 {{items.length}}{{hasNextPage?'+':''}} 部</p>
    <Tiles :items="items">
      <template #supplement="{item}">
        <template v-if="remote&&combined.unique.has(item.bangumiId)">
          <span v-if="combined.unique.get(item.bangumiId)?.title!==item.title" class="muted">
            {{combined.unique.get(item.bangumiId)?.title}}
          </span>
          <button class="supplement" :disabled="!!busy||!session.ready" @click="open(item.bangumiId)">
            {{busy===item.bangumiId?'同步中…':session.account?'补全并查看':'登录后补全'}}
          </button>
        </template>
      </template>
    </Tiles>
    <button v-if="hasNextPage" class="load" :disabled="isFetchingNextPage" @click="fetchNextPage()">{{isFetchingNextPage?'加载中…':isError?'重试加载':'加载更多'}}</button>
  </template>
  <StatePanel v-else kind="empty" :text="keyword?(remote?'本地没有匹配的作品。':'本地没有匹配的作品，可在上方补搜。'):seasonal?'所选季度暂无匹配作品。':'本地暂无匹配作品。请在顶部输入番名或 Bangumi ID，再选择补搜。'">
    <RouterLink v-if="seasonal" to="/catalog">浏览番剧库</RouterLink>
  </StatePanel>
  <p class="source">资料来源 · <a href="https://bgm.tv/" target="_blank" rel="noreferrer">Bangumi 番组计划</a></p>
</template>
<style scoped>
.filters,.online{display:flex;align-items:center;gap:12px}
.filters{flex-wrap:wrap;font-size:14px}
.filters select.chosen{border-color:var(--accent);background:#41305b;color:#fff}
.filters select,.filters button,.lookup{font:inherit;color:#ddcaff;background:#292339;border:1px solid #46385d;border-radius:12px;padding:9px 14px;cursor:pointer}
.matches{margin-bottom:24px}
.matches summary{cursor:pointer;color:var(--accent);padding:10px 0}
.online{justify-content:space-between;flex-wrap:wrap;overflow-wrap:anywhere}
.online button,.supplement{color:var(--accent);font-size:14px}
.supplement{padding:6px 10px;border-radius:9px;background:#34294b;margin-top:8px}
.muted,.line>div{overflow-wrap:anywhere;min-width:0}
.lookup{flex:none}
.line h2{overflow-wrap:anywhere}
[role=alert]{color:#ffabb9}
@media(max-width:650px){.filters{gap:6px}.filters select,.filters button{padding:8px;font-size:13px}.line{flex-wrap:wrap}}
</style>
