<script setup lang="ts">
import {ref,watch} from 'vue'
import {useQueryClient} from '@tanstack/vue-query'
import {request,usePrivate} from './api/library'
import {useOptions,type Preferences} from './api/preferences'
import {useSession} from './session'
import {modes} from './api/search'

const props=defineProps<{owner:string}>()
const {data,isError}=usePrivate<Preferences>('preferences')
const {data:options,isError:optionError}=useOptions()
const cache=useQueryClient()
const draft=ref<Preferences>()
const busy=ref(false),message=ref('')
watch(data,p=>{
  if(p&&!draft.value)draft.value={...p,regions:[...p.regions],platforms:[...p.platforms]}
},{immediate:true})
const lists={regions:'region',platforms:'platform'} as const
async function save(){
  if(!draft.value||busy.value)return
  const owner=props.owner
  busy.value=true
  try{
    const csrf=await request<{header:string;token:string}>(session,owner,'auth/csrf')
    const saved=await request<Preferences>(session,owner,'me/preferences',{
      method:'PUT',headers:{[csrf.header]:csrf.token,'Content-Type':'application/json'},body:JSON.stringify(draft.value)
    })
    cache.setQueryData(['me',owner,'preferences'],saved)
    message.value='偏好已保存'
  }catch{message.value='保存失败，请刷新后重试'}finally{busy.value=false}
}
const session=useSession()
</script>
<template>
  <section class="prefs">
    <h3>内容偏好</h3>
    <p v-if="isError||optionError" role="alert">偏好读取失败，请刷新重试</p>
    <template v-else-if="draft&&options">
      <p>用于首页、新番和公共日历。不选表示不限，个人番单始终保留全部作品。</p>
      <fieldset v-for="(dimension,key) in lists" :key="key" :disabled="busy">
        <legend>{{key==='regions'?'地区 · 可多选':'发行形式 · 可多选'}}</legend>
        <label class="pill" v-for="item in options[dimension]" :key="item">
          <input type="checkbox" v-model="draft[key]" :value="item" @change="message=''">{{item}}
        </label>
      </fieldset>
      <label><input type="checkbox" v-model="draft.searchAll" @change="message=''">搜索时包含偏好以外的作品</label>
      <label><input type="checkbox" v-model="draft.preferChinese" @change="message=''">优先显示有中文名的作品</label>
      <fieldset :disabled="busy">
        <legend>搜索模式</legend>
        <label v-for="[mode,title,description] in modes" :key="mode" class="mode">
          <input type="radio" name="searchMode" v-model="draft.searchMode" :value="mode" @change="message=''">
          <span>{{title}}<small>{{description}}</small></span>
        </label>
      </fieldset>
      <button type="button" :disabled="busy" @click="save">{{busy?'保存中…':'保存偏好'}}</button>
      <span role="status">{{message}}</span>
    </template>
  </section>
</template>
<style scoped>
.prefs{margin:20px 0;padding-top:12px;border-top:1px solid var(--edge);font-size:14px}
p,legend{color:#bfb3d7;line-height:1.6}
fieldset{border:0;padding:0;margin:12px 0}
label{padding:6px 0;border:0;background:none;width:auto;gap:7px;margin:0}
.pill{display:inline-flex;padding:6px 9px;margin:5px 5px 0 0;border:1px solid var(--edge);border-radius:10px;cursor:pointer}
.pill:has(:checked){background:#45325e;border-color:var(--accent)}
.mode{cursor:pointer;gap:10px}
.mode:has(:checked){color:var(--accent)}
.mode small{display:block;font-size:13px;color:var(--soft)}
input{accent-color:var(--accent);width:14px;height:14px;padding:0}
button{display:inline-flex;color:var(--accent);margin:12px 12px 0 0}
</style>
