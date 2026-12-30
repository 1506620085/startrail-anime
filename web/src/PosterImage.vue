<script lang="ts">
// Keep queued posters out of the browser's image loader until actually visible.
const waiting=new Set<()=>void>()
let active=0
function drain(){
  while(active<3 && waiting.size && !document.hidden){
    const next=waiting.values().next().value
    if(!next)return
    waiting.delete(next)
    next()
  }
}
</script>

<script setup lang="ts">
import {onMounted,onBeforeUnmount,ref} from 'vue'
import {Orbit} from '@lucide/vue'

const props=defineProps<{src:string; title:string;retryable?:boolean}>()
const root=ref<HTMLElement>()
const loaded=ref(false),failed=ref(false),requested=ref(false)
let observer:IntersectionObserver|undefined
let visible=false,inFlight=false,attempt=0,timer:number|undefined

function start(){
  if(!visible||inFlight||loaded.value||failed.value)return
  active++
  inFlight=true
  requested.value=true
}
function schedule(){
  waiting.delete(start)
  if(visible&&!document.hidden&&!requested.value&&!failed.value&&timer===undefined)waiting.add(start)
  drain()
}
function release(){
  if(inFlight){active--;inFlight=false}
  drain()
}
function success(){loaded.value=true;release()}
function retry(){
  if(!failed.value)return
  window.clearTimeout(timer)
  timer=undefined
  failed.value=false
  schedule()
}
function failure(){
  requested.value=false
  failed.value=true
  // Honour the server's first 30-second backoff instead of retrying while it is active.
  if(attempt++===0)timer=window.setTimeout(retry,32000)
  release()
}
onMounted(()=>{
  observer=new IntersectionObserver(entries=>{
    const entry=entries[entries.length-1]
    visible=entry.isIntersecting&&entry.intersectionRatio>0
    schedule()
  },{threshold:[0,0.001]})
  observer.observe(root.value!)
  document.addEventListener('visibilitychange',schedule)
  window.addEventListener('online',retry)
})
onBeforeUnmount(()=>{
  observer?.disconnect()
  document.removeEventListener('visibilitychange',schedule)
  window.removeEventListener('online',retry)
  window.clearTimeout(timer)
  waiting.delete(start)
  release()
})
</script>

<template>
  <div ref="root" class="poster">
    <div v-if="!loaded" class="fallback">
      <Orbit aria-hidden="true"/><span aria-hidden="true">{{ failed?'暂无封面':props.title }}</span>
      <button v-if="failed&&retryable" type="button" @click="retry">重试封面</button>
    </div>
    <img v-if="requested" :src="props.src" :alt="props.title+' 海报'" decoding="async" :class="{loaded}" @load="success" @error="failure"/>
    <slot/>
  </div>
</template>
<style scoped>
.poster{isolation:isolate;position:relative;overflow:hidden;width:100%;aspect-ratio:3/4;border-radius:14px;background:radial-gradient(ellipse at 80% 0%,#55406f,transparent 70%),linear-gradient(35deg,#1f2036,#29243a)}
.fallback,img{position:absolute;inset:0;width:100%;height:100%}
.fallback{display:grid;place-content:center;justify-items:center;gap:12px;text-align:center;padding:15%;color:#d6c5ef}
.fallback svg{width:34px;height:34px}
.fallback button{font-size:13px;padding:5px 8px;border-radius:9px;background:#ffffff14;white-space:nowrap}
.fallback span{font-size:13px;display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:3;overflow:hidden;overflow-wrap:anywhere}
img{object-fit:cover;opacity:0;transition:opacity .3s}
.loaded{opacity:1}
</style>
