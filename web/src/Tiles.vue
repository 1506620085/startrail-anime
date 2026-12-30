<script setup lang="ts">
import {toRef} from 'vue'
import {Heart} from '@lucide/vue'
import {useRouter} from 'vue-router'
import type {Card} from './api/catalog'
import {useFlags,useProgress} from './api/library'
import {useSession} from './session'
import PosterImage from './PosterImage.vue'
const props=defineProps<{items:Card[]}>()
const session=useSession(),router=useRouter()
const {data:flags,isError,refetch}=useFlags(toRef(props,'items'))
const {busy,change,error,retry}=useProgress()
function favorite(id:number){
  if(!session.account)return router.push({path:'/account/login',query:{from:'/subject/'+id+'?intent=favorite'}})
  const flag=flags.value?.get(id)
  if(flag)void change(flag,{favorite:!flag.favorite})
}
</script>
<template>
  <button v-if="isError&&session.account" @click="refetch()">收藏状态加载失败，点击重试</button>
  <div v-if="error" role="alert">{{error}}<button v-if="retry" @click="retry()">重试</button></div>
  <div class="grid">
    <article v-for="item in items" :key="item.id+'-'+item.relation">
    <RouterLink :to="'/subject/'+item.id" class="card">
      <PosterImage :src="item.poster" :title="item.title">
        <div v-if="item.score" class="tag">★ {{item.score.toFixed(1)}}</div>
      </PosterImage>
      <h3>{{item.title}}</h3>
      <span>{{[item.relation,item.premiere?.slice(0,4),item.platform,item.planned?'全 '+item.planned+' 集':'集数待定'].filter(Boolean).join(' · ')}}</span>
    </RouterLink>
    <slot name="supplement" :item="item"/>
    <button class="love" :disabled="!session.ready||busy||!!session.account&&!flags?.has(item.id)"
      :aria-label="(flags?.get(item.id)?.favorite?'取消收藏':'收藏')+item.title"
      :aria-pressed="!!flags?.get(item.id)?.favorite" @click="favorite(item.id)">
      <Heart :fill="flags?.get(item.id)?.favorite?'currentColor':'none'"/>
    </button>
    </article>
  </div>
</template>
