<script setup lang="ts">
import {computed,ref} from 'vue'
import {CalendarDays,ChevronRight,Check,Undo2} from '@lucide/vue'
import {useProgress,type Home,type Progress} from './api/library'
import PosterImage from './PosterImage.vue'

const props=defineProps<{home:Home}>()
const hero=computed(()=>props.home.watching[0])
const {episode,busy,error,notice,retry,catchUp}=useProgress()
const last=ref<{progress:Progress;episodeId:number;message:string}|null>(null)
async function mark(){
  const {progress,subject}=hero.value
  if(!progress.next)return
  const next=progress.next
  const result=await episode(progress,next.id,true)
  if(result)last.value={progress:result.progress,episodeId:next.id,message:'已记录《'+subject.title+'》第 '+next.sort+' 集'}
}
async function undo(){
  if(last.value&&await episode(last.value.progress,last.value.episodeId,false))last.value=null
}
async function latest(){
  if(!window.confirm('补齐这部番目前已经放送的所有未看正篇？'))return
  last.value=null
  await catchUp(hero.value.progress)
}
</script>

<template>
  <section v-if="hero" class="continue">
    <div>
      <div class="caption">继续追番 · 在看</div>
      <h1>{{hero.subject.title}}</h1>
      <p v-if="hero.progress.next">下一集待看 · 第 {{hero.progress.next.sort}} 集　{{hero.progress.next.title}}</p>
      <p v-else>暂无新的已播正篇，等待下次更新</p>
      <div class="track">
        <div>已看 {{hero.progress.watched}} 集 · 预计已播 {{hero.progress.aired}} 集</div>
        <span v-if="hero.subject.planned">共 {{hero.subject.planned}} 集</span>
      </div>
      <progress v-if="hero.subject.planned" :value="hero.progress.watched" :max="hero.subject.planned" aria-label="追番进度"/>
      <div class="actions">
        <button v-if="hero.progress.next" class="primary" :disabled="busy" @click="mark"><Check/>标记第 {{hero.progress.next.sort}} 集已看</button>
        <button v-if="hero.progress.next" :disabled="busy" @click="latest">看到最新集</button>
        <RouterLink :to="'/subject/'+hero.subject.id">查看详情 <ChevronRight/></RouterLink>
      </div>
    </div>
    <RouterLink :to="'/subject/'+hero.subject.id">
      <PosterImage :key="hero.subject.id" :src="hero.subject.poster" :title="hero.subject.title"/>
    </RouterLink>
  </section>
  <div v-if="last" class="message" role="status">
    {{last.message}} <button :disabled="busy" @click="undo"><Undo2/>撤销</button>
    <button @click="last=null">关闭</button>
  </div>
  <div v-if="error" role="alert" class="message">{{error}} <button v-if="retry" @click="retry()">重试</button></div>
  <p v-else-if="notice" role="status">{{notice}}</p>
  <div v-if="hero||home.upcoming.length" class="dashboard personal">
    <section v-if="hero">
      <div class="line"><h2>正在追的番</h2><RouterLink to="/library?tab=在看">查看全部 ›</RouterLink></div>
      <div class="series">
        <RouterLink v-for="{subject,progress:p} in home.watching" :key="subject.id" :to="'/subject/'+subject.id" class="card">
          <PosterImage :src="subject.poster" :title="subject.title"/>
          <h3>{{subject.title}}</h3>
          <span>已看 {{p.watched}} 集 · {{p.next?'待看第 '+p.next.sort+' 集':'等待更新'}}</span>
        </RouterLink>
      </div>
    </section>
    <section class="schedule">
      <div class="line"><h2>近期放送</h2><CalendarDays/></div>
      <div class="panel" v-if="home.upcoming.length">
        <RouterLink class="release" v-for="item in home.upcoming" :key="item.subjectId" :to="'/subject/'+item.subjectId">
          <PosterImage :src="item.poster" :title="item.title"/>
          <div><strong>{{item.title}}</strong><div class="muted">第 {{item.episode.sort}} 集</div></div>
          <time>{{item.episode.airdate?.slice(5)}}</time>
        </RouterLink>
      </div>
      <p v-else>在看和待看的番暂未公布后续放送日期。</p>
    </section>
  </div>
</template>
<style scoped>
.continue{display:grid;grid-template-columns:minmax(0,1fr) 25%;align-items:center;gap:6%;padding:4% 6%;background:radial-gradient(ellipse at 87% 10%,#604783,transparent 62%),linear-gradient(125deg,#302444,#19182c);border-radius:22px}
.continue p{color:#e4dbf6}
.caption{color:#e5d1ff;font-weight:bold;letter-spacing:2px}
.actions a,.message{display:flex;align-items:center;gap:5px}
.message{margin-top:16px;gap:16px;flex-wrap:wrap;overflow-wrap:anywhere}
.message button,time{color:var(--accent)}
[role=alert]{color:#ffabb9}
.series{display:grid;gap:16px;grid-template-columns:repeat(4,minmax(0,1fr))}
.release{display:grid;grid-template-columns:42px minmax(0,1fr) auto;align-items:center;padding:12px 0;gap:12px;color:inherit}
.release+.release{border-top:1px solid var(--edge)}
.release strong{display:block;overflow:hidden;white-space:nowrap;text-overflow:ellipsis}
.personal{margin-bottom:30px}
@media(max-width:720px){
.series{grid-template-columns:repeat(2,minmax(0,1fr))}
.continue{grid-template-columns:minmax(0,1fr) 29%;padding:20px 16px}
.continue h1{font-size:22px}
.continue .track{display:block;margin:12px 0 4px}
.continue .actions{width:145%;font-size:13px}
.continue>a{align-self:start}
.actions a{padding:6px}
}
</style>
