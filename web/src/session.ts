import {defineStore} from 'pinia'
import {ref} from 'vue'
import {useQueryClient} from '@tanstack/vue-query'
import {readSession,submit,type Account} from './api/auth'

export const useSession = defineStore('session',()=>{
  const account=ref<Account|null>(null)
  const ready=ref(false)
  const unavailable=ref(false)
  const queries=useQueryClient()
  let generation=0

  function replace(next:Account|null){
    generation++
    if(account.value?.id!==next?.id || !next){
      queries.removeQueries({queryKey:['me']})
    }
    account.value=next
    ready.value=true
    unavailable.value=false
  }

  async function refresh(){
    const ticket=++generation
    try{
      const next=await readSession()
      if(ticket===generation)replace(next)
    }catch{
      if(ticket===generation){
        if(!account.value)replace(null)
        unavailable.value=true
      }
    }
  }

  function changedElsewhere(){
    replace(null)
    ready.value=false
    void refresh()
  }

  function changed(next:Account|null){
    replace(next)
    // Only send an invalidation signal. Never store account data or credentials.
    try{localStorage.setItem('startrail:session-event',String(Date.now()))}catch{}
  }

  async function login(email:string,password:string){
    const next=await submit('login',{email,password})
    if(!next)throw new Error('未收到账号信息')
    changed(next)
  }

  async function logout(){
    await submit('logout',{})
    changed(null)
  }

  return {account,ready,unavailable,refresh,login,logout,changed,changedElsewhere}
})
