<script setup lang="ts">
import {onMounted,onUnmounted,provide,ref,watch} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {useQuery} from '@tanstack/vue-query'
import {Home,Grid2X2,Sparkles,CalendarDays,Layers,Search,Orbit,CircleUserRound} from '@lucide/vue'
import {loadInfo} from './api/client'
import {confirmation} from './api/search'
import {useSession} from './session'
import {tabs,usePrivate,type Counts} from './api/library'
import StatePanel from './StatePanel.vue'
const router=useRouter(),route=useRoute()
const session=useSession()
const {data:counts}=usePrivate<Counts>('library/counts')
const {data,isPending,isError,refetch}=useQuery({queryKey:['system'],queryFn:loadInfo,retry:false})
const links=['/','/catalog','/season','/calendar','/library']
const search=ref<HTMLInputElement>()
const draft=ref(String(route.query.q||'')),confirmed=ref('')
provide(confirmation,confirmed)
let timer:number|undefined
function cancel(){
  window.clearTimeout(timer)
  confirmed.value=''
}
watch(()=>route.fullPath,()=>{
  const q=String(route.query.q||'')
  if(route.path!=='/catalog'||q!==confirmed.value)cancel()
  draft.value=q
})
watch(()=>session.account?.id,(_account,previous)=>{if(previous)cancel()})
function shortcut(e:KeyboardEvent){
  if(e.key==='/' && !(e.target instanceof HTMLInputElement || e.target instanceof HTMLTextAreaElement)){
    e.preventDefault()
    search.value?.focus()
  }
}
function searchNow(submit:boolean){
  const q=draft.value.trim()
  cancel()
  if(submit)confirmed.value=q
  void router.replace({path:'/catalog',query:{q:q||undefined}})
}
function update(e:Event){
  cancel()
  if((e as InputEvent).isComposing)return
  timer=window.setTimeout(()=>searchNow(false),250)
}
function enter(e:KeyboardEvent){
  if(!e.isComposing&&e.keyCode!==229){
    e.preventDefault()
    searchNow(true)
  }
}
function openAccount(){
  const from=route.path.startsWith('/account/')?route.query.from:route.fullPath
  router.push({path:session.account?'/account/profile':'/account/login',query:{from}})
}
function storageChanged(event:StorageEvent){
  if(event.key==='startrail:session-event')session.changedElsewhere()
}
onMounted(()=>{
  void session.refresh()
  window.addEventListener('focus',session.refresh)
  window.addEventListener('storage',storageChanged)
  window.addEventListener('keydown',shortcut)
})
onUnmounted(()=>{
  cancel()
  window.removeEventListener('focus',session.refresh)
  window.removeEventListener('storage',storageChanged)
  window.removeEventListener('keydown',shortcut)
})
</script>
<template>
  <div class="rail">
    <button class="logo" @click="router.push('/')"><Orbit/>星轨</button>
    <nav>
      <button v-for="(path,i) in links" :key="path" :class="{selected:route.path===path}" @click="router.push(path)">
        <component :is="[Home,Grid2X2,Sparkles,CalendarDays,Layers][i]"/>{{router.resolve(path).meta.title}}
      </button>
      <h5>个人空间</h5>
      <button v-for="[key,label,count] in tabs.slice(1)" :key="key"
        :class="{selected:route.path==='/library'&&route.query.tab===label}"
        @click="router.push({path:'/library',query:{tab:label}})">{{label}}
        <small v-if="session.account&&counts">{{counts[count]}}</small>
      </button>
    </nav>
  </div>
  <div class="shell">
    <header>
      <h2>{{route.meta.title}}</h2>
      <div class="search-box" role="search">
        <button type="button" aria-label="确认搜索" @click="searchNow(true)"><Search/></button>
        <input ref="search" v-model="draft" type="search" enterkeyhint="search" maxlength="120" aria-label="搜索番剧"
          placeholder="搜索番名、别名或 ID" @input="update" @compositionstart="cancel" @keydown.enter="enter">
        <kbd>/</kbd>
      </div>
      <small v-if="data">{{data.phase}} 预览</small>
      <button id="account" @click="openAccount" :disabled="!session.ready" :title="session.account?.nickname">
        <CircleUserRound/><span>{{session.account?.nickname || (session.ready?'登录':'…')}}</span>
      </button>
    </header>
    <main>
      <RouterView v-if="route.params.mode" :key="route.path"/>
      <StatePanel v-else-if="isPending" kind="loading" text="正在连接星轨…"/>
      <StatePanel v-else-if="isError" kind="error" text="暂时无法连接星轨服务" @retry="refetch()"/>
      <RouterView v-else :key="route.path+(['/catalog','/season'].includes(route.path)?'':session.account?.id??'')"/>
    </main>
  </div>
</template>

