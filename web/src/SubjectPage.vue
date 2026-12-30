<script setup lang="ts">
import {computed,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {useQuery,useQueryClient} from '@tanstack/vue-query'
import {ArrowUpRight,CalendarDays,ChevronDown} from '@lucide/vue'
import {get,source,useImport,usePages,type Card,type Detail,type Episode} from './api/catalog'
import {combineResults} from './api/search'
import MatchRows from './MatchRows.vue'
import PosterImage from './PosterImage.vue'
import StatePanel from './StatePanel.vue'
import Tiles from './Tiles.vue'
import {useSession} from './session'
import {states,usePrivate,useProgress,type Personal} from './api/library'
import PrivateReview from './PrivateReview.vue'

const route=useRoute(),router=useRouter(),session=useSession()
const id=String(route.params.id)
const {data:personal,isError:personalError,refetch:refreshPersonal}=usePrivate<Personal>('library/'+id)
const p=computed(()=>personal.value?.progress)
const watched=computed(()=>new Set(personal.value?.watchedIds))
const {busy,error:writeError,notice,retry,change,episode,catchUp}=useProgress()
function login(intent:string){
  const from=router.resolve({path:route.path,query:{...route.query,intent}}).fullPath
  router.push({path:'/account/login',query:{from}})
}
const intent=computed(()=>String(route.query.intent||''))
const pendingEpisode=computed(()=>/^episode-[1-9][0-9]*$/.test(intent.value)?Number(intent.value.slice(8)):0)
function dismiss(){
  router.replace({query:{...route.query,intent:undefined}})
}
async function resume(){
  const record=p.value
  if(!record)return
  if(intent.value==='favorite'&&!record.favorite)await change(record,{favorite:true})
  else if(intent.value==='plan'&&record.state==='NONE')await change(record,{plannedWatch:true})
  else if(pendingEpisode.value&&!record.whole)await episode(record,pendingEpisode.value,true)
  if(!writeError.value)dismiss()
}
function setPlan(){
  if(!p.value)return
  const clear=p.value.whole||p.value.watched>0
  if(clear&&!window.confirm('改回待看会清空本作的观看记录，保留收藏和观后感。确定继续？'))return
  void change(p.value,{plannedWatch:p.value.state!=='PLANNED',confirmClear:clear})
}
function toggleWhole(){
  if(!p.value)return
  if(!p.value.whole&&!window.confirm('请确认这部作品已完结且你已全部看完。这只会添加整部标记，不会补写逐集记录。'))return
  void change(p.value,{whole:!p.value.whole})
}
function mark(part:Episode){
  if(!session.account)return login('episode-'+part.id)
  if(p.value)void episode(p.value,part.id,!watched.value.has(part.id))
}
const base='subjects/'+id
const {data,error,isPending,refetch,dataUpdatedAt}=useQuery({
  queryKey:['detail',id],queryFn:({signal})=>get<Detail>(base,signal),retry:false
})
const subject=computed(()=>data.value?.subject)
const hasDetail=computed(()=>!!subject.value)
const {items,isError:partsError,isPending:loadingParts,refetch:retryParts,fetchNextPage,hasNextPage,isFetchingNextPage}
  =usePages<Episode>(computed(()=>base+'/episodes'),'episodes',hasDetail)
const expanded=ref(route.query.relations==='1')
const {data:relations,isPending:loadingLinks,isError:linksError,refetch:retryLinks}=useQuery({
  queryKey:['relations',id],queryFn:({signal})=>get<Card[]>(base+'/relations',signal),
  enabled:computed(()=>expanded.value&&hasDetail.value),retry:false
})
const cache=useQueryClient()
const {busy:importing,failure,open}=useImport()
const pending=computed(()=>combineResults(relations.value??[],data.value?.pendingRelations??[]).additions)
function importRelation(bangumiId:number){
  if(session.account)return open(bangumiId)
  const from=router.resolve({path:route.path,query:{...route.query,relations:'1'}}).fullPath
  return router.push({path:'/account/login',query:{from}})
}

// Only poll while the worker reports an outstanding job. A failed or slow job
// leaves the original local detail on screen and never starts a new polling loop.
const delays=[3000,6000,12000],exhausted=ref(false)
let attempt=0
watch(dataUpdatedAt,(_time,_before,cleanup)=>{
  if(!data.value?.refreshQueued)return
  if(attempt>=delays.length){exhausted.value=true;return}
  const timer=window.setTimeout(async()=>{
    attempt++
    const result=await refetch({cancelRefetch:false})
    if(result.isError)exhausted.value=true
  },delays[attempt])
  cleanup(()=>window.clearTimeout(timer))
},{immediate:true})
watch(()=>data.value?.syncedAt,(updated,previous)=>{
  if(!previous||updated===previous)return
  void cache.invalidateQueries({queryKey:['episodes',base+'/episodes']})
  void cache.invalidateQueries({queryKey:['relations',id]})
  if(session.account)void refreshPersonal()
})
const formatTime=(value:string)=>new Date(value).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai',dateStyle:'medium',timeStyle:'short'})
</script>
<template>
  <StatePanel v-if="isPending" kind="loading" text="正在读取番剧详情…"/>
  <StatePanel v-else-if="!data||!subject" kind="error" :text="error?.message||'无法读取作品'" @retry="refetch()">
    <RouterLink to="/catalog">返回番剧库</RouterLink>
  </StatePanel>
  <template v-else>
    <section class="intro panel">
      <PosterImage :key="subject.id" :src="subject.poster" :title="subject.title" retryable/>
      <div>
        <div class="metadata">
          <span>{{subject.platform||'动画'}}</span>
          <span>{{data.airing==='待确认'?'放送状态待确认':data.airing}}</span>
          <b>{{subject.score?'★ '+subject.score.toFixed(1):'暂无评分'}}</b>
          <a :href="source(subject.bangumiId)" rel="noreferrer" target="_blank">Bangumi #{{subject.bangumiId}} <ArrowUpRight/></a>
        </div>
        <h1>{{subject.title}}</h1>
        <p v-if="data.refreshQueued" role="status" class="muted">
          {{exhausted?'后台尚未完成更新，当前显示本地资料。':'正在后台更新资料，当前可继续浏览。'}}
        </p>
        <div v-if="subject.originalName && subject.originalName!==subject.title" class="subtitle">原名　{{subject.originalName}}</div>
        <div v-if="data.aliases?.length" class="subtitle aliases">别名　{{data.aliases.join(' / ')}}</div>
          <div v-if="data.facets" class="classification">
            <p>制作地区　{{data.facets.regions.join(' / ')}}
              <small v-if="data.facets.source!=='待确认'"> · {{data.facets.source==='元标签'?'据元标签推断':data.facets.source}}</small>
            </p>
            <small v-if="data.facets.hints.length">
              {{data.facets.conflict?'元标签与资料栏不一致':'用户标签线索，尚未确认'}} · {{data.facets.hints.join(' / ')}}
            </small>
            <div class="genres">
              <template v-for="(values,key) in {genre:data.facets.genres,audience:data.facets.audiences,origin:data.facets.origins,form:data.facets.forms}" :key="key">
                <RouterLink v-for="value in values" :key="value" :to="{path:'/catalog',query:{[key]:value}}">{{value}}</RouterLink>
              </template>
            </div>
          </div>
          <details v-if="data.tags.length"><summary>全部原始标签</summary><div class="genres">
          <RouterLink v-for="tag in data.tags" :key="tag" :to="{path:'/catalog',query:{tag}}">{{tag}}</RouterLink>
          </div></details>
        <h3>番剧简介</h3>
        <p>{{data.summary||'暂无番剧简介。'}}</p>
      </div>
    </section>
    <section class="metrics panel">
      <div>总集数<strong>{{subject.planned?subject.planned+' 集':'待定'}}</strong></div>
      <div>预计已播<strong>{{data.aired}} 集</strong></div>
      <div>个人已看<strong>{{p?p.watched+' 集':session.account?'—':'登录后查看'}}</strong></div>
      <div>首播放送<strong>{{subject.premiere||'待公布'}}</strong></div>
      <div>下一集放送<strong>{{data.next?'第 '+data.next.sort+' 集 · '+data.next.airdate:subject.planned&&data.aired===subject.planned&&data.listed===subject.planned?'已全部播出':'待公布'}}</strong></div>
    </section>
    <section class="panel tracking">
      <p v-if="!session.ready">正在读取账号…</p>
      <template v-else-if="!session.account">
        <div class="track-actions">
          <button class="primary" @click="login('favorite')">收藏</button>
          <button @click="login('plan')">加入待看</button>
          <span class="muted">登录后可记录进度、写私人观后感</span>
        </div>
      </template>
      <template v-else-if="p">
        <div class="head">
          <strong>{{p.whole?'整部已看':states[p.state]}} · 已记录 {{p.watched}} 集</strong>
          <span v-if="p.next" class="next">下一集待看 · 第 {{p.next.sort}} 集 {{p.next.title}}</span>
          <span v-else-if="p.state==='WATCHING'" class="muted">暂无已播待看集</span>
        </div>
        <progress v-if="subject.planned" :value="p.whole?subject.planned:p.watched" :max="subject.planned" aria-label="个人观看进度"/>
        <p v-if="p.needsCheck">目录数量或放送日期有变化，请核对已保存的记录。</p>
        <div class="track-actions" v-if="intent==='favorite'||intent==='plan'||pendingEpisode">
          <span v-if="intent==='plan'&&p.state!=='NONE'">这部作品已有记录，请在下方调整状态。</span>
          <span v-else-if="pendingEpisode&&p.whole">已确认整部已看，请先撤销整部标记再调整分集。</span>
          <template v-else>
            <span>继续登录前的操作？</span>
            <button class="primary" :disabled="busy" @click="resume">{{pendingEpisode?'确认该集已看':intent==='favorite'?'确认收藏':'确认加入待看'}}</button>
          </template>
          <button @click="dismiss">取消</button>
        </div>
        <div class="track-actions">
          <button :aria-pressed="p.favorite" :disabled="busy" @click="change(p,{favorite:!p.favorite})">{{p.favorite?'♥ 已收藏':'♡ 收藏'}}</button>
          <button :disabled="busy" @click="setPlan">{{p.state==='PLANNED'?'取消待看':p.state==='NONE'?'加入待看':'改回待看'}}</button>
          <button class="primary" v-if="p.next" :disabled="busy" @click="episode(p,p.next.id,true)">标记第 {{p.next.sort}} 集已看</button>
          <button v-if="p.next" :disabled="busy" @click="catchUp(p)">{{subject.planned===p.aired&&p.aired===p.listed?'全部标为已看':'看到最新集'}}</button>
          <button v-if="p.canWhole||p.whole" :disabled="busy" @click="toggleWhole">{{p.whole?'撤销整部已看':'手动确认整部已看'}}</button>
        </div>
        <p v-if="notice" role="status">{{notice}}</p>
      </template>
      <p v-else-if="!personalError">正在读取追番进度…</p>
      <button v-if="session.account&&personalError" @click="refreshPersonal()">进度读取失败，点击重试</button>
    </section>
    <div v-if="writeError" class="write-error" role="alert">{{writeError}} <button v-if="retry" @click="retry()">重试</button></div>
    <section class="panel">
      <div class="head"><h2>正篇目录</h2><span class="muted">{{items.length}} / {{data.listed}} 集</span></div>
      <p class="muted">按上海日期 {{data.asOf}} 估算，未公布日期的单集不计入预计已播。</p>
      <p v-if="subject.planned&&data.listed>subject.planned">正篇数量与计划集数不一致，待核对。</p>
      <p v-if="data.next" class="next"><CalendarDays/>下次放送 · 第 {{data.next.sort}} 集　{{data.next.title}}　{{data.next.airdate}}</p>
      <p v-if="loadingParts">正在读取分集…</p>
      <div v-for="part in items" :key="part.id" class="part">
        <span>第 {{part.sort}} 集</span><strong>{{part.title}}</strong>
        <time>{{part.airdate||'日期待公布'}}</time>
        <span :class="{aired:part.airdate&&part.airdate<=data.asOf}">{{!part.airdate?'待定':part.airdate<=data.asOf?'预计已播':'未播'}}</span>
        <button :aria-pressed="watched.has(part.id)" :aria-label="'第 '+part.sort+' 集'+(watched.has(part.id)?'撤销已看':'标为已看')"
          :disabled="busy||!session.ready||!!p?.whole||!!session.account&&!p||(!watched.has(part.id)&&!!part.airdate&&part.airdate>data.asOf)"
          @click="mark(part)">{{watched.has(part.id)?'✓ 已看':'标已看'}}</button>
      </div>
      <button v-if="partsError" class="load" @click="items.length?fetchNextPage():retryParts()">加载失败，重新读取</button>
      <button v-else-if="hasNextPage" class="load" :disabled="isFetchingNextPage" @click="fetchNextPage()">{{isFetchingNextPage?'加载中…':'加载更多单集'}}</button>
      <p v-else-if="!loadingParts&&!items.length">暂未收录正篇。</p>
    </section>
    <PrivateReview v-if="session.account&&personal" :personal="personal"/>
    <div class="line">
      <button class="toggle" :aria-expanded="expanded" @click="expanded=!expanded">
        关联作品 <ChevronDown :class="{flipped:expanded}"/>
      </button>
    </div>
    <template v-if="expanded">
      <StatePanel v-if="loadingLinks" kind="loading" text="正在读取关联作品…"/>
      <StatePanel v-else-if="linksError" kind="error" text="无法读取关联作品" @retry="retryLinks()"/>
      <Tiles v-else-if="relations?.length" :items="relations"/>
      <p v-else-if="!pending.length">本地暂无已收录的关联动画。</p>
      <section v-if="!loadingLinks&&pending.length" class="panel pending">
        <h3>待收录的关联作品</h3>
        <p class="muted">登录后可按需导入作品详情与正篇。</p>
        <MatchRows :items="pending" :busy="importing" @open="importRelation"/>
        <p v-if="failure" role="alert">{{failure}}</p>
      </section>
    </template>
    <p class="source">资料来自 Bangumi 番组计划 · 最近同步 {{formatTime(data.syncedAt)}}（上海时间）</p>
  </template>
</template>
<style scoped>
.pending{margin-top:18px}
.aliases{overflow-wrap:anywhere;line-height:1.65;margin-top:6px}
.classification p{margin:12px 0 4px}
.classification small,summary{color:var(--soft);font-size:13px}
summary{cursor:pointer}
.classification .genres:empty{display:none}
.intro{align-items:start;background:linear-gradient(130deg,#2c2442,var(--panel) 54%)}
.metadata,.metadata a,.genres,.head,.next{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.metadata{font-size:14px;color:#dfcaff;gap:18px}
.metadata a{gap:3px}
.metadata svg{width:15px}
.genres{margin:18px 0}
.genres a{font-size:13px;border-radius:8px;background:#bb9cff17;padding:4px 9px}
.head{justify-content:space-between}
.next,.aired{color:var(--accent)}
.tracking{margin-bottom:20px;overflow-wrap:anywhere}
.track-actions{display:flex;align-items:center;flex-wrap:wrap;gap:10px}
.head~.track-actions{margin-top:14px}
.track-actions button:not(.primary),.part button{min-height:38px;padding:0 12px;border-radius:10px;background:#ffffff0c;font-size:14px}
.track-actions button[aria-pressed=true],.part button[aria-pressed=true]{background:#433557;color:#dfcaff}
.part{display:grid;grid-template-columns:80px minmax(0,1fr) 110px 68px 86px;align-items:center;gap:10px;padding:14px 0;border-top:1px solid var(--edge);overflow-wrap:anywhere}
.write-error{display:flex;gap:12px;background:#452a3e;padding:12px 16px;border-radius:12px;position:sticky;top:8px;z-index:2}
.part time,.part span{font-size:14px}
.part time{color:var(--soft)}
.toggle{font-weight:bold;font-size:20px}
.flipped{transform:rotate(180deg)}
.subtitle{overflow-wrap:anywhere}
@media(max-width:700px){
.intro .poster{width:100px;float:left;margin:0 14px 12px 0}
.metadata{gap:6px;font-size:12px}
.genres{clear:both;padding-top:12px}
.part{grid-template-columns:54px minmax(0,1fr) 72px;gap:4px}
.part time{grid-column:2}
.part button{grid-column:3;grid-row:1/3;font-size:12px;padding:0 5px}
.part span:last-of-type{grid-column:1;grid-row:2}
.part span,.part time{font-size:12px}
}
</style>
