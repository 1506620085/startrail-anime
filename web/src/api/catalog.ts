import {post} from './auth'
import {computed,ref,watch,type Ref} from 'vue'
import {useInfiniteQuery,useQueryClient,type InfiniteData} from '@tanstack/vue-query'
import {useRoute,useRouter} from 'vue-router'
import {useSession} from '../session'

export type Card = {
  id:number; bangumiId:number; title:string; originalName:string; platform:string
  premiere:string|null; planned:number|null; score:number|null; poster:string; relation:string|null
}
export type Episode = {id:number; sort:number; title:string; airdate:string|null}
export type Detail = {
  refreshQueued:boolean
  pendingRelations:Match[]
  aliases:string[]
  airing:string
  facets:{regions:string[];groups:string[];source:string;hints:string[];conflict:boolean;
    genres:string[];audiences:string[];origins:string[];forms:string[]}
  subject:Card; summary:string; tags:string[]; listed:number; aired:number
  next:Episode|null; asOf:string; syncedAt:string
}
export type Match = {bangumiId:number; title:string; originalName:string; premiere:string|null; localId:number|null}
type Page<T>={items:T[]; nextCursor:number|null}
type SearchPage=Page<Match>&{stale:boolean;cached:boolean;fetchedAt:string}

export async function get<T>(path:string,signal?:AbortSignal):Promise<T>{
  const timeout=AbortSignal.timeout(40000)
  const res=await fetch('/api/v1/'+path,{signal:signal?AbortSignal.any([signal,timeout]):timeout})
  if(!res.ok){
    const problem=await res.json().catch(()=>null)
    throw new Error(problem?.message||'暂时无法加载，请稍后再试。')
  }
  return res.json()
}

export function usePages<T,P extends Page<T>=Page<T>>(path:Ref<string>,name:string,enabled:Ref<boolean>=computed(()=>true)){
  type Result=P & {requestPath:string}
  const query=useInfiniteQuery<Result,Error,InfiniteData<Result,number>,readonly [string,string],number>({
    queryKey:computed(()=>[name,path.value] as const),enabled,
    initialPageParam:0,
    queryFn:({queryKey,pageParam,signal})=>{
      const url=queryKey[1]
      const suffix=pageParam?(url.includes('?')?'&':'?')+'cursor='+pageParam:''
      return get<P>(url+suffix,signal).then(page=>({...page,requestPath:url}))
    },
    getNextPageParam:(last:Page<T>)=>last.nextCursor??undefined,
    refetchOnWindowFocus:false,retry:false,staleTime:60000
  })
  const items=computed(()=>query.data.value?.pages.flatMap(page=>page.items)??[])
  // During a route change Vue Query can still report success for the previous key.
  const current=computed(()=>query.isSuccess.value&&query.data.value?.pages[0]?.requestPath===path.value)
  return {...query,items,current}
}

export function useOnlineSearch(keyword:Ref<string>,enabled:Ref<boolean>){
  const url=computed(()=>'search/bangumi?q='+encodeURIComponent(keyword.value))
  const query=usePages<Match,SearchPage>(url,'bangumi',enabled)
  const cache=useQueryClient()
  const refreshing=ref(false),refreshError=ref(false)
  const firstPage=computed(()=>query.data.value?.pages[0])
  const stale=computed(()=>query.data.value?.pages.some(page=>page.stale))
  let controller:AbortController|undefined
  watch([url,enabled],(_value,_old,cleanup)=>{
    refreshing.value=false
    refreshError.value=false
    cleanup(()=>controller?.abort())
  },{immediate:true})
  async function refresh(){
    if(!enabled.value||refreshing.value||query.isFetching.value)return
    const path=url.value
    const request=controller=new AbortController()
    refreshing.value=true
    refreshError.value=false
    // Replace the whole cursor chain only after success. Never persist refresh=true
    // in the query key, browser history, or subsequent pagination requests.
    try{
      const page=await get<SearchPage>(path+'&refresh=true',request.signal)
      if(!request.signal.aborted)
        cache.setQueryData(['bangumi',path],{pages:[{...page,requestPath:path}],pageParams:[0]})
    }catch{
      if(!request.signal.aborted)refreshError.value=true
    }finally{
      if(!request.signal.aborted)refreshing.value=false
    }
  }
  return {...query,firstPage,stale,refreshing,refreshError,refresh}
}

export function importSubject(bangumiId:number){
  return post<{id:number}>('imports/bangumi',{bangumiId,supplement:true},240000)
}

export function useImport(){
  const route=useRoute(),router=useRouter(),session=useSession(),cache=useQueryClient()
  const busy=ref<number|null>(null),failure=ref('')
  watch(()=>route.fullPath,()=>failure.value='')
  async function open(bangumiId:number){
    if(busy.value)return
    if(!session.account){
      const from=router.resolve({path:route.path,query:{...route.query,resumeImport:String(bangumiId)}}).fullPath
      return router.push({path:'/account/login',query:{from}})
    }
    busy.value=bangumiId
    failure.value=''
    const before=route.fullPath,owner=session.account.id
    try{
      const result=await importSubject(bangumiId)
      for(const key of ['home','catalog','relations','bangumi','detail','episodes','calendar','me'])
        void cache.invalidateQueries({queryKey:[key],refetchType:'none'})
      if(before===route.fullPath&&owner===session.account?.id)await router.push('/subject/'+result.id)
    }catch(e){
      if(before===route.fullPath&&owner===session.account?.id)
        failure.value=e instanceof Error&&e.name==='Error'?e.message:'导入未确认，请稍后在本地番剧库重新搜索。'
      void session.refresh()
    }finally{busy.value=null}
  }
  return {busy,failure,open}
}
export const source=(id:number)=>'https://bgm.tv/subject/'+id
export function season(){
  const parts=new Intl.DateTimeFormat('en',{timeZone:'Asia/Shanghai',year:'numeric',month:'numeric'}).formatToParts(new Date())
  const value=(type:string)=>Number(parts.find(p=>p.type===type)?.value)
  return {year:value('year'),quarter:Math.ceil(value('month')/3)}
}
