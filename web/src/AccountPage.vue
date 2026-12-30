<script setup lang="ts">
import {computed,ref} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {Orbit,ArrowLeft,MailCheck} from '@lucide/vue'
import {submit} from './api/auth'
import {useSession} from './session'
import ContentPreferences from './ContentPreferences.vue'

const route=useRoute(),router=useRouter(),session=useSession()
const headings={
  login:'欢迎回来', register:'创建星轨账号', forgot:'找回密码',
  verify:'完成注册', reset:'设置新密码', profile:'我的账号'
}
type Mode=keyof typeof headings
const mode=route.params.mode as Mode
const email=ref(''),nickname=ref(''),password=ref(''),repeat=ref('')
const error=ref(''),busy=ref(false),sent=ref(false)
const fromLink=mode==='verify'||mode==='reset'
const token=fromLink?route.hash.slice(1):''
if(fromLink && route.hash)void router.replace({path:route.path,query:route.query,hash:''})
const validLink=/^[\w-]{43}$/.test(token)
const returnTo=computed(()=>{
  const target=route.query.from
  return typeof target==='string' && /^\/(catalog|season|calendar|library|subject\/\d+)?(\?.*)?$/.test(target)
    ?target:'/'
})
function destination(step:Mode){
  return {path:'/account/'+step,query:{from:returnTo.value}}
}
async function send(){
  if(busy.value)return
  error.value=''
  if(fromLink&&password.value!==repeat.value){
    error.value='两次输入的密码不一致。'
    return
  }
  busy.value=true
  try{
    if(mode==='profile'){
      await session.logout()
      await router.replace('/')
    }else if(mode==='login'){
      await session.login(email.value.trim(),password.value)
      await router.replace(returnTo.value)
    }else if(mode==='register'||mode==='forgot'){
      await submit(mode,{email:email.value.trim()})
      sent.value=true
    }else{
      const fields:Record<string,string>={token,password:password.value}
      if(mode==='verify')fields.nickname=nickname.value.trim()
      await submit(mode,fields)
      if(mode==='reset')session.changed(null)
      await router.replace({path:'/account/login',query:{done:mode}})
    }
  }catch(e){
    error.value=e instanceof Error && e.name==='Error'?e.message:'网络连接异常，请稍后再试。'
  }finally{
    busy.value=false
  }
}
</script>

<template>
  <section class="identity">
    <div class="sky">
      <div><Orbit/> 星轨</div>
      <p>记住每一集，也记住看完时的心情。</p>
    </div>
    <div class="box">
      <RouterLink class="back" :to="returnTo"><ArrowLeft/>返回</RouterLink>
      <h1>{{ headings[mode] }}</h1>
      <p v-if="mode==='login' && route.query.done==='verify'" role="status">邮箱已验证，请使用新账号登录。</p>
      <p v-if="mode==='login' && route.query.done==='reset'" role="status">密码已更新，请重新登录。</p>
      <p v-if="error" role="alert">{{error}}</p>
      <template v-if="mode==='profile'">
        <p v-if="!session.ready">正在读取账号…</p>
        <template v-else-if="session.unavailable">
          <p role="alert">暂时无法获取账号信息。</p>
          <button @click="session.refresh()">重新加载</button>
        </template>
        <div v-else-if="session.account">
          <h2>{{session.account.nickname}}</h2>
          <p>{{session.account.email}}</p>
          <RouterLink to="/library">打开我的番单</RouterLink>
            <ContentPreferences :owner="session.account.id" :key="session.account.id"/>
          <button :disabled="busy" class="primary" @click="send">退出登录</button>
        </div>
        <RouterLink v-else :to="destination('login')">请重新登录</RouterLink>
      </template>
      <template v-else-if="fromLink && !validLink">
        <p>请从最新一封星轨邮件打开完整链接，或重新申请。</p>
        <RouterLink :to="destination(mode==='verify'?'register':'forgot')">重新申请</RouterLink>
      </template>
      <template v-else-if="sent">
        <MailCheck class="sent"/>
        <p role="status">{{mode==='register'?'若邮箱尚未注册，你将收到一封注册邮件。':'若邮箱已注册，你将收到一封密码重置邮件。'}}请在 30 分钟内打开最新链接。</p>
        <button @click="sent=false">更换邮箱或重新申请</button>
      </template>
      <form v-else @submit.prevent="send">
        <template v-if="!fromLink">
          <label for="email">邮箱</label>
          <input id="email" type="email" autocomplete="email" v-model.trim="email" required maxlength="254" placeholder="name@example.com"/>
        </template>
        <template v-if="mode==='verify'">
          <label for="nickname">昵称</label>
          <input id="nickname" v-model.trim="nickname" autocomplete="nickname" required maxlength="24" placeholder="在星轨使用的名字"/>
        </template>
        <template v-if="mode==='login'||fromLink">
          <label for="password">{{mode==='login'?'密码':'新密码'}}</label>
          <input id="password" v-model="password" type="password" required :minlength="fromLink?12:1" maxlength="128"
            :autocomplete="fromLink?'new-password':'current-password'" :placeholder="fromLink?'至少 12 个字符':'输入密码'"/>
        </template>
        <template v-if="fromLink">
          <label for="repeat">确认密码</label>
          <input id="repeat" v-model="repeat" type="password" required maxlength="128" autocomplete="new-password"/>
        </template>
        <button class="primary" :disabled="busy">{{ busy?'正在提交…':mode==='login'?'登录':fromLink?headings[mode]:'发送邮件' }}</button>
      </form>
      <div class="links" v-if="mode!=='profile'">
        <RouterLink v-if="mode!=='login'" :to="destination('login')">已有账号，登录</RouterLink>
        <template v-else>
          <RouterLink :to="destination('register')">注册新账号</RouterLink>
          <RouterLink :to="destination('forgot')">忘记密码？</RouterLink>
        </template>
      </div>
    </div>
  </section>
</template>

<style scoped>
.identity{max-width:960px;margin:4vh auto;display:grid;grid-template-columns:1fr 1fr;overflow:hidden;border-radius:22px;background:var(--panel);border:1px solid var(--edge)}
.sky{padding:34px;min-height:490px;background:linear-gradient(0deg,#101023ed,transparent 58%),url(./moon.png) 68% center/cover;display:flex;flex-direction:column;justify-content:end}
.sky div,.back{display:flex;align-items:center;gap:8px}
.sky div{font-size:24px;font-weight:bold}
.sky p{color:white}
.box{padding:clamp(24px,4vw,54px);min-width:0;overflow-wrap:anywhere}
h1{font-size:27px;margin:26px 0}
form{display:grid;gap:8px}
label{border:none;background:none;margin:0;width:auto;padding:4px 0;color:inherit}
input{background:var(--bg);padding:13px}
button.primary{margin-top:16px;width:100%;height:46px}
.links{display:flex;justify-content:space-between;gap:16px;margin-top:24px;font-size:14px}
[role=alert]{color:#ffa8ae}
.sent{color:var(--accent);width:36px;height:36px}
@media(max-width:760px){.identity{display:block;margin:0 auto}.sky{min-height:132px;padding:16px 22px}.sky p{margin:0;font-size:13px}}
</style>
