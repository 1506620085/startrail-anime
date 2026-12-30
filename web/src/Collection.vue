<script setup lang="ts">
import {useRoute} from 'vue-router'
import StatePanel from './StatePanel.vue'
import {useSession} from './session'
import LibraryPage from './LibraryPage.vue'
const session=useSession()
const route=useRoute()
</script>
<template>
    <StatePanel v-if="!session.ready" kind="loading" text="正在读取账号…"/>
    <StatePanel v-else-if="session.unavailable&&!session.account" kind="error" text="暂时无法获取账号信息" @retry="session.refresh()"/>
    <StatePanel v-else-if="!session.account" kind="empty" text="登录后查看你的个人番单">
      <RouterLink :to="{path:'/account/login',query:{from:route.fullPath}}">登录</RouterLink>
      　<RouterLink :to="{path:'/account/register',query:{from:route.fullPath}}">注册新账号</RouterLink>
    </StatePanel>
    <LibraryPage v-else/>
</template>
