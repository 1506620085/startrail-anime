<script setup lang="ts">
import {computed,onBeforeUnmount,onMounted,ref,watch} from 'vue'
import {onBeforeRouteLeave,onBeforeRouteUpdate,useRoute} from 'vue-router'
import {LockKeyhole} from '@lucide/vue'
import {useProgress,type Personal} from './api/library'

const props=defineProps<{personal:Personal}>()
const {review,busy,error}=useProgress()
const draft=ref(''),original=ref(''),version=ref(-1),status=ref('')
const p=computed(()=>props.personal.progress)
const dirty=computed(()=>draft.value!==original.value)
const conflict=computed(()=>version.value!==p.value.reviewVersion)
const length=computed(()=>Array.from(draft.value).length)
const allowed=computed(()=>p.value.watched>0||p.value.whole||p.value.hasReview)
function reset(){
  original.value=props.personal.review??''
  draft.value=original.value
  version.value=p.value.reviewVersion
  error.value=''
}
watch(()=>props.personal,()=>{if(!dirty.value&&!busy.value)reset()},{immediate:true})
function takeLatest(){
  if(!dirty.value||window.confirm('放弃当前草稿，采用最新保存的内容？'))reset()
}
function keepDraft(){
  version.value=p.value.reviewVersion
  original.value=props.personal.review??''
  error.value=''
}
async function save(remove=false){
  if(conflict.value||busy.value)return
  if(remove&&!window.confirm('删除这篇私人观后感？未保存的修改也会丢失。'))return
  status.value=''
  const value=remove?null:draft.value
  const result=await review(p.value.subjectId,version.value,value)
  if(!result)return
  version.value=result.progress.reviewVersion
  original.value=value??''
  draft.value=original.value
  status.value=remove?'已删除观后感。':'已保存，仅自己可见。'
}
function preventLoss(event:BeforeUnloadEvent){
  if(dirty.value){event.preventDefault();event.returnValue=true}
}
function canLeave(){return !dirty.value||window.confirm('观后感尚未保存，仍要离开这一页？')}
onBeforeRouteLeave(canLeave)
onBeforeRouteUpdate((to,from)=>to.path===from.path||canLeave())
const route=useRoute()
onMounted(()=>{
  window.addEventListener('beforeunload',preventLoss)
  if(route.query.focus==='review')document.getElementById('review')?.scrollIntoView({block:'center'})
})
onBeforeUnmount(()=>window.removeEventListener('beforeunload',preventLoss))
</script>
<template>
  <section class="panel review" id="review">
    <div class="line"><h2>我的观后感</h2><span class="muted"><LockKeyhole/>仅自己可见</span></div>
    <p v-if="!allowed">看过至少一集后，就可以写下感受。</p>
    <template v-if="allowed||dirty">
      <div v-if="conflict" class="compare" role="alert">
        <strong>观后感已在其他页面修改，下面是最新内容</strong>
        <p>{{personal.review??'这篇观后感已被删除。'}}</p>
        <div class="actions">
          <button :disabled="busy" @click="takeLatest">采用最新内容</button>
          <button :disabled="busy" @click="keepDraft">保留草稿，继续编辑</button>
        </div>
      </div>
      <textarea v-model="draft" :disabled="busy" @input="status=''" aria-label="我的私人观后感" placeholder="哪一幕让你印象最深？"/>
      <div class="controls">
        <span class="muted" :class="{limit:length>5000}">{{length}} / 5000</span>
        <button v-if="p.hasReview" :disabled="busy||conflict" @click="save(true)">删除</button>
        <button v-if="dirty" :disabled="busy" @click="takeLatest">放弃修改</button>
        <button class="primary" :disabled="busy||conflict||!allowed||!dirty||!draft.trim()||length>5000" @click="save()">
          {{busy?'正在保存…':'保存观后感'}}
        </button>
      </div>
      <p v-if="error" role="alert">{{error}}</p>
      <p v-else-if="status" role="status">{{status}}</p>
    </template>
  </section>
</template>
<style scoped>
.review{margin-top:22px}
.line{margin-top:0}
.controls,.muted{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.muted svg{width:14px}
.controls{gap:16px;font-size:14px}
.controls span{margin-right:auto}
.limit,[role=alert] strong{color:#ffadb9}
.compare{background:#33253b;border-radius:12px;margin:14px 0;padding:16px}
textarea{min-height:140px;resize:vertical}
</style>
