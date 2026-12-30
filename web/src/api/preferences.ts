import {computed} from 'vue'
import {useQuery} from '@tanstack/vue-query'
import {get} from './catalog'
import {usePrivate} from './library'
import {useSession} from '../session'
import type {SearchMode} from './search'

export type Preferences={regions:string[];platforms:string[];searchAll:boolean;preferChinese:boolean;searchMode:SearchMode}
export type Dimension='region'|'platform'|'genre'|'audience'|'origin'|'form'|'airing'
export function useOptions(){
  return useQuery({
    queryKey:['classification-options'],staleTime:Infinity,
    queryFn:({signal})=>get<Record<Dimension,string[]>>('subjects/options',signal)
  })
}
export function usePreferences(){
  const {data}=usePrivate<Preferences>('preferences')
  const session=useSession()
  // Do not send queries upstream until we know the active account's preference.
  return computed<Preferences>(()=>data.value??{regions:[],platforms:[],searchAll:true,preferChinese:false,
    searchMode:session.ready&&!session.account&&!session.unavailable?'SMART':'LOCAL'})
}
export function discovery(p:Preferences){
  const params=new URLSearchParams()
  if(p.regions.length)params.set('region',p.regions.join(','))
  if(p.platforms.length)params.set('platform',p.platforms.join(','))
  if(p.preferChinese)params.set('preferChinese','true')
  return params
}
