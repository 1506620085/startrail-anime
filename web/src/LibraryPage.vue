<script setup lang="ts">
import {computed} from 'vue'
import {useRoute} from 'vue-router'
import {Heart} from '@lucide/vue'
import {states,tabs,useList,usePrivate,useProgress,type Counts} from './api/library'
import PosterImage from './PosterImage.vue'
import StatePanel from './StatePanel.vue'

const route=useRoute()
const current=computed(()=>tabs.find(t=>t[1]===route.query.tab)??tabs[0])
const tab=computed(()=>current.value[0])
const {data:counts}=usePrivate<Counts>('library/counts')
const {data,isPending,isError,refetch,fetchNextPage,isFetchingNextPage,hasNextPage}=useList(tab)
const items=computed(()=>data.value?.pages.flatMap(page=>page.items)??[])
const {busy,error,retry,change}=useProgress()
</script>

<template>
  <nav class="library-tabs" aria-label="番单分类">
    <RouterLink v-for="[key,label,count] in tabs" :key="key"
      :to="{path:'/library',query:key==='ALL'?{}:{tab:label}}" :class="{active:tab===key}">
      {{label}} <span v-if="counts">{{counts[count]}}</span>
    </RouterLink>
  </nav>
  <div v-if="error" class="feedback" role="alert">{{error}}<button v-if="retry" @click="retry()">重试</button></div>
  <StatePanel v-if="isPending" kind="loading" text="正在读取个人番单…"/>
  <StatePanel v-else-if="!items.length&&isError" kind="error" text="暂时无法读取番单" @retry="refetch()"/>
  <StatePanel v-else-if="!items.length" kind="empty" :text="tab==='REVIEWS'?'还没有写过观后感。看完一集后，去详情页记下感受吧。':current[1]+' · 暂无作品'">
    <RouterLink to="/catalog">浏览番剧库</RouterLink>
  </StatePanel>
  <div v-else class="shelves">
    <article v-for="{subject,progress:p,excerpt} in items" :key="subject.id" class="panel entry">
      <RouterLink :to="'/subject/'+subject.id" class="cover">
        <PosterImage :src="subject.poster" :title="subject.title"/>
      </RouterLink>
      <div class="body">
        <div class="heading">
          <span>{{p.state==='NONE'?(p.favorite?'仅收藏':'留有笔记'):p.whole?'整部已看':states[p.state]}}</span>
          <button :aria-label="(p.favorite?'取消收藏':'收藏')+subject.title" :aria-pressed="p.favorite"
            :disabled="busy" @click="change(p,{favorite:!p.favorite})"><Heart :fill="p.favorite?'currentColor':'none'"/></button>
        </div>
        <RouterLink :to="'/subject/'+subject.id"><h3>{{subject.title}}</h3></RouterLink>
        <p v-if="excerpt" class="excerpt">{{excerpt}}</p>
        <template v-else>
          <div class="muted">已记录 {{p.watched}} / {{subject.planned??'待定'}} 集 · 预计已播 {{p.aired}} 集</div>
          <progress v-if="subject.planned" :max="subject.planned" :value="p.whole?subject.planned:p.watched" aria-label="观看进度"/>
          <div class="muted" v-if="p.needsCheck">放送资料有变化，请核对</div>
          <div v-else-if="p.next" class="muted">下一集待看 · 第 {{p.next.sort}} 集</div>
          <div v-else-if="p.state==='WATCHING'" class="muted">暂无已播待看集</div>
        </template>
        <RouterLink v-if="p.hasReview" :to="{path:'/subject/'+subject.id,query:{focus:'review'}}" class="note">查看观后感 ›</RouterLink>
      </div>
    </article>
  </div>
  <button class="load" v-if="hasNextPage" :disabled="isFetchingNextPage" @click="fetchNextPage()">
    {{isFetchingNextPage?'正在加载…':isError?'重试加载':'加载更多'}}
  </button>
</template>
<style scoped>
.library-tabs,.heading,.feedback{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.library-tabs{margin-bottom:24px}
.library-tabs a{padding:9px 15px;border-radius:12px;font-size:14px;color:#ccc6dd}
.library-tabs span{font-size:12px;color:var(--accent);margin-left:6px}
.shelves{display:grid;grid-template-columns:repeat(auto-fill,minmax(min(100%,375px),1fr));gap:18px}
.entry{display:grid;grid-template-columns:30% minmax(0,1fr);gap:18px;padding:16px}
.cover{align-self:start}
.heading{justify-content:space-between;color:var(--accent);font-size:13px}
.heading button{padding:6px}
.heading button[aria-pressed=true]{color:#ffa5cc}
.body{align-self:center}
.body h3{color:white;margin:3px 0 8px}
.excerpt{font-size:14px;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
.note{display:inline-block;margin-top:8px;font-size:13px}
.feedback{margin-bottom:16px;color:#ffa5cc}
@media(max-width:600px){.library-tabs{gap:4px}.library-tabs a{padding:8px 10px}.entry{gap:12px;padding:12px}}
</style>
