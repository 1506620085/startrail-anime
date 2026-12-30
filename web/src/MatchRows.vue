<script setup lang="ts">
import {ArrowUpRight} from '@lucide/vue'
import {source,type Match} from './api/catalog'
import {useSession} from './session'

defineProps<{items:Match[];busy:number|null}>()
defineEmits<{open:[id:number]}>()
const session=useSession()
</script>

<template>
  <div v-for="item in items" :key="item.bangumiId" class="match">
    <div>
      <a :href="source(item.bangumiId)" target="_blank" rel="noreferrer">{{item.title||'Bangumi #'+item.bangumiId}} <ArrowUpRight/></a>
      <div class="muted">{{[item.originalName!==item.title?item.originalName:'',item.premiere,'#'+item.bangumiId].filter(Boolean).join(' · ')}}</div>
    </div>
    <div class="commands">
      <RouterLink v-if="item.localId" :to="'/subject/'+item.localId">查看本地</RouterLink>
      <button class="primary" :disabled="!!busy||!session.ready" @click="$emit('open',item.bangumiId)">
        {{busy===item.bangumiId?'同步中…':item.localId?(session.account?'补全并查看':'登录后补全'):session.account?'导入并查看':'登录后导入'}}
      </button>
    </div>
  </div>
</template>

<style scoped>
.match,.commands{display:flex;align-items:center;gap:12px}
.match{justify-content:space-between;padding:14px 0;border-top:1px solid var(--edge);overflow-wrap:anywhere}
.commands{justify-content:flex-end;flex-wrap:wrap;gap:8px;flex-shrink:0;max-width:48%}
.match svg{vertical-align:middle;width:15px}
@media(max-width:650px){.commands button{padding:8px;font-size:13px}}
</style>
