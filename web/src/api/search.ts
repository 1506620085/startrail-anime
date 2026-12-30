import type {InjectionKey,Ref} from 'vue'
import type {Card,Match} from './catalog'

// A bookmark or an unfinished IME composition must not trigger a remote search.
export const confirmation:InjectionKey<Ref<string>>=Symbol('search confirmation')
export type SearchMode='SMART'|'JOINT'|'LOCAL'
export const modes=[
  ['SMART','智能搜索','确认搜索后，本地无匹配时自动补搜'],
  ['JOINT','联合搜索','确认搜索后，同时查询本地和 Bangumi'],
  ['LOCAL','仅本地','只查本地目录，仍可手动补搜']
] as const

export function shouldSearchOnline(mode:SearchMode,confirmed:boolean,localDone:boolean,count:number){
  return confirmed&&(mode==='JOINT'||(mode==='SMART'&&localDone&&count===0))
}

// Keep local ranking, upstream order within additions, and only one action per source ID.
export function combineResults(local:Pick<Card,'bangumiId'>[],matches:Match[]){
  const existing=new Set(local.map(item=>item.bangumiId))
  const unique=new Map<number,Match>()
  for(const item of matches)if(!unique.has(item.bangumiId))unique.set(item.bangumiId,item)
  const additions=[...unique.values()].filter(item=>!existing.has(item.bangumiId))
  return {unique,additions}
}

// Keep every upstream result accessible. When the local catalogue is empty,
// even a loose match may be the only way to find an unindexed alias.
export function groupAdditions(keyword:string,hasLocal:boolean,additions:Match[]){
  const normalize=(s:string)=>s.normalize('NFKC').toLowerCase().replace(/\s/g,'')
  const q=normalize(keyword)
  const direct:Match[]=[],other:Match[]=[]
  for(const item of additions){
    const matches=!hasLocal||String(item.bangumiId)===q||
      normalize(item.title).includes(q)||normalize(item.originalName).includes(q)
    if(matches)direct.push(item)
    else other.push(item)
  }
  return {direct,other}
}
