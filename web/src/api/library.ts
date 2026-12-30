import {computed,ref,shallowRef,type Ref} from 'vue'
import {useQuery,useQueryClient,useInfiniteQuery,type InfiniteData} from '@tanstack/vue-query'
import type {Card,Episode} from './catalog'
import {useSession} from '../session'

export const tabs=[
  ['ALL','全部','all'],['FAVORITES','我的收藏','favorites'],['WATCHING','在看','watching'],
  ['PLANNED','待看','planned'],['DONE','已看','done'],['REVIEWS','观后感','reviews']
] as const
type Tab=typeof tabs[number][0]
export type Counts=Record<typeof tabs[number][2],number>
export const states={NONE:'未加入',PLANNED:'待看',WATCHING:'在看',DONE:'已看'}
export type Progress={
  subjectId:number; version:number; state:keyof typeof states; favorite:boolean; plannedWatch:boolean
  whole:boolean; listed:number; aired:number; watched:number; next:Episode|null
  needsCheck:boolean; canWhole:boolean; hasReview:boolean; reviewVersion:number
}
export type Personal={progress:Progress;watchedIds:number[];review:string|null}
type Flag=Pick<Progress,'subjectId'|'favorite'|'version'>
export type Item={subject:Card;progress:Progress;excerpt:string|null;updatedAt:string}
export type Home={watching:Item[];upcoming:{subjectId:number;title:string;poster:string;episode:Episode}[]}
type Page={items:Item[];nextCursor:string|null}
type Result={progress:Progress;resultVersion:number;added:number[]}
type Change={favorite:boolean}|{plannedWatch:boolean;confirmClear?:boolean}|{whole:boolean}
type Operation={path:string;method:'PATCH'|'PUT'|'POST'|'DELETE';body?:object;key?:string}
class WriteFailure extends Error {
  constructor(readonly status:number,message:string){super(message)}
}

export async function request<T>(session:ReturnType<typeof useSession>,owner:string,path:string,
    init:RequestInit={}):Promise<T>{
  if(!owner||session.account?.id!==owner)throw new WriteFailure(401,'账号已变更，请重新登录。')
  const timeout=AbortSignal.timeout(15000)
  const response=await fetch('/api/v1/'+path,{
    ...init,signal:init.signal?AbortSignal.any([init.signal,timeout]):timeout,
    credentials:'same-origin',cache:'no-store',headers:{...init.headers,'X-Expected-Account':owner}
  })
  if(!response.ok){
    if(response.status===401&&session.account?.id===owner)session.changedElsewhere()
    const problem=await response.json().catch(()=>null)
    throw new WriteFailure(response.status,problem?.message||'暂时无法读取个人记录。')
  }
  const data=await response.json()
  if(session.account?.id!==owner)throw new WriteFailure(401,'当前账号已变更。')
  return data
}

export function usePrivate<T>(path:string){
  const session=useSession()
  return useQuery({
    queryKey:computed(()=>['me',session.account?.id??'',path] as const),
    enabled:computed(()=>!!session.account),
    queryFn:({queryKey,signal})=>request<T>(session,queryKey[1],'me/'+path,{signal}),
    retry:false,staleTime:0
  })
}

export function useList(tab:Ref<Tab>){
  const session=useSession()
  return useInfiniteQuery<Page,Error,InfiniteData<Page,string>,readonly [string,string,string,Tab],string>({
    queryKey:computed(()=>['me',session.account?.id??'','list',tab.value] as const),
    enabled:computed(()=>!!session.account),
    initialPageParam:'',
    queryFn:({queryKey,signal,pageParam})=>{
      const query=new URLSearchParams({tab:queryKey[3]})
      if(pageParam)query.set('cursor',pageParam)
      return request<Page>(session,queryKey[1],'me/library?'+query,{signal})
    },
    getNextPageParam:last=>last.nextCursor??undefined,retry:false
  })
}

export function useFlags(items:Ref<Card[]>){
  const session=useSession()
  const ids=computed(()=>Array.from(new Set(items.value.map(item=>item.id))))
  return useQuery({
    queryKey:computed(()=>['me',session.account?.id??'','flags',ids.value] as const),
    enabled:computed(()=>!!session.account&&ids.value.length>0),
    retry:false,
    queryFn:async({queryKey,signal})=>{
      const result=new Map<number,Flag>()
      for(let i=0;i<queryKey[3].length;i+=100){
        const path='me/library/flags?ids='+queryKey[3].slice(i,i+100).join(',')
        for(const flag of await request<Flag[]>(session,queryKey[1],path,{signal}))result.set(flag.subjectId,flag)
      }
      return result
    }
  })
}

function newKey(){
  const bytes=crypto.getRandomValues(new Uint8Array(16))
  bytes[6]=bytes[6]&15|64
  bytes[8]=bytes[8]&63|128
  const hex=Array.from(bytes,b=>b.toString(16).padStart(2,'0')).join('')
  return [hex.slice(0,8),hex.slice(8,12),hex.slice(12,16),hex.slice(16,20),hex.slice(20)].join('-')
}

export function useProgress(){
  const session=useSession(),cache=useQueryClient()
  const busy=ref(false),error=ref(''),notice=ref('')
  const retry=shallowRef<(()=>Promise<Result|undefined>)|null>(null)
  async function send(op:Operation,owner=session.account?.id):Promise<Result|undefined>{
    if(!owner||session.account?.id!==owner||busy.value)return
    busy.value=true
    error.value=''
    notice.value=''
    retry.value=null
    const refresh=()=>cache.invalidateQueries({queryKey:['me',owner]})
    try{
      const csrf=await request<{header:string;token:string}>(session,owner,'auth/csrf')
      const headers:Record<string,string>={[csrf.header]:csrf.token}
      if(op.body)headers['Content-Type']='application/json'
      if(op.key)headers['Idempotency-Key']=op.key
      const result=await request<Result>(session,owner,'me/'+op.path,{
        method:op.method,headers,body:op.body?JSON.stringify(op.body):undefined
      })
      await refresh()
      if(session.account?.id!==owner)return
      if(op.key)notice.value=result.added.length?'本次补记 '+result.added.length+' 集。':'已追平目前的放送进度。'
      return result
    }catch(e){
      if(owner!==session.account?.id)return
      if(e instanceof WriteFailure&&e.status<500){
        error.value=e.message
        if(e.status===409)await refresh()
      }else{
        error.value='网络异常，保存结果尚未确认。'
        if(!op.path.startsWith('reviews/'))retry.value=()=>send(op,owner)
      }
    }finally{busy.value=false}
  }
  function change(p:Flag,fields:Change){
    return send({method:'PATCH',path:'library/'+p.subjectId,body:{version:p.version,...fields}})
  }
  function episode(p:Progress,id:number,watched:boolean){
    return send({method:watched?'PUT':'DELETE',path:'library/'+p.subjectId+'/episodes/'+id+'?version='+p.version})
  }
  function catchUp(p:Progress){
    return send({method:'POST',path:'library/'+p.subjectId+'/catch-up?version='+p.version,key:newKey()})
  }
  function review(id:number,version:number,body:string|null){
    return body===null?send({method:'DELETE',path:'reviews/'+id+'?version='+version})
      :send({method:'PUT',path:'reviews/'+id,body:{body,version}})
  }
  return {busy,error,notice,retry,change,episode,catchUp,review}
}
