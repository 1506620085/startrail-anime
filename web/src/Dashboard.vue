<script setup lang="ts">
import {computed} from 'vue'
import {useQuery} from '@tanstack/vue-query'
import {Sparkles,ChevronRight,Orbit} from '@lucide/vue'
import {get,season,type Card} from './api/catalog'
import Tiles from './Tiles.vue'
import PosterImage from './PosterImage.vue'
import StatePanel from './StatePanel.vue'
import PersonalHome from './PersonalHome.vue'
import {usePrivate,type Home} from './api/library'
import {useSession} from './session'
import {discovery,usePreferences} from './api/preferences'

const session=useSession()
const {data:home,isError:homeError,refetch:reloadHome}=usePrivate<Home>('home')
const {year,quarter}=season()
const preferences=usePreferences()
const filters=computed(()=>discovery(preferences.value).toString())
const {data,isPending,isError,refetch}=useQuery({
  queryKey:computed(()=>['home',year,quarter,filters.value] as const),retry:false,
  queryFn:async({signal,queryKey})=>{
    const current=await get<{items:Card[]}>('subjects?year='+year+'&quarter='+quarter+'&limit=7&'+queryKey[3],signal)
    if(current.items.length)return {title:'本季新番',items:current.items}
    const latest=await get<{items:Card[]}>('subjects?limit=7&'+queryKey[3],signal)
    return {title:'最近入库',items:latest.items}
  }
})
const pick=computed(()=>data.value?.items[0])
</script>
<template>
  <PersonalHome v-if="session.account&&home" :home="home"/>
  <button v-if="session.account&&homeError" @click="reloadHome()">个人进度加载失败，点击重试</button>
  <StatePanel v-if="isPending" kind="loading" text="正在读取番剧库…"/>
  <StatePanel v-else-if="isError" kind="error" text="暂时无法加载首页" @retry="refetch()"/>
  <template v-else-if="data && pick">
    <section v-if="!home?.watching.length" class="spotlight">
      <div>
        <div class="hint"><Sparkles/>{{data.title}} · {{pick.platform || '动画'}}</div>
        <h1>{{pick.title}}</h1>
        <p v-if="pick.title!==pick.originalName">{{pick.originalName}}</p>
        <div class="subtitle"><b v-if="pick.score">★ {{pick.score.toFixed(1)}}　</b>{{pick.premiere || '首播待公布'}} · {{pick.planned?'全 '+pick.planned+' 集':'集数待定'}}</div>
        <div class="actions"><button class="primary" @click="$router.push('/subject/'+pick.id)">查看详情 <ChevronRight/></button></div>
      </div>
      <PosterImage :key="pick.id" :src="pick.poster" :title="pick.title" retryable/>
    </section>
    <div class="line"><h2>{{data.title}}</h2><RouterLink to="/catalog">查看番剧库 ›</RouterLink></div>
    <Tiles v-if="data.items.length>1||home?.watching.length" :items="home?.watching.length?data.items.slice(0,6):data.items.slice(1)"/>
    <p v-else>更多作品将在入库后展示。</p>
  </template>
  <section v-else class="spotlight">
    <div><div class="hint"><Sparkles/>星轨 · 我的追番手帐</div>
      <h1>{{preferences.regions.length||preferences.platforms.length?'暂无符合偏好的作品':'从第一部番开始'}}</h1>
      <p>可以浏览全部作品，或搜索番名和 Bangumi ID。</p>
      <div class="actions"><button class="primary" @click="$router.push('/catalog')">探索番剧库 <ChevronRight/></button></div>
    </div>
    <Orbit class="symbol"/>
  </section>
</template>
<style scoped>
.spotlight{display:grid;grid-template-columns:minmax(0,1fr) minmax(125px,25%);gap:5%;align-items:center;padding:4% 7%;border-radius:23px;background:radial-gradient(ellipse at 83% 22%,#644580,transparent 60%),linear-gradient(125deg,#2c214b,#171925)}
.hint{display:flex;gap:8px;align-items:center;color:#ddc9ff;font-weight:bold}
.symbol{width:100%;height:auto;opacity:.6;color:#ddc9ff;stroke-width:.8}
@media(max-width:640px){.spotlight{padding:22px 16px;grid-template-columns:minmax(0,1fr) 31%}.spotlight h1{font-size:23px}.hint,.subtitle{font-size:12px}.actions button{padding:0 10px}}
</style>

