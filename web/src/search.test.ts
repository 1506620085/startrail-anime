import {expect,it} from 'vitest'
import {combineResults,groupAdditions,shouldSearchOnline} from './api/search'

it('waits for explicit confirmation, then only uses SMART on a successful empty local response',()=>{
  expect(shouldSearchOnline('SMART',false,true,0)).toBe(false)
  expect(shouldSearchOnline('SMART',true,false,0)).toBe(false)
  expect(shouldSearchOnline('SMART',true,true,1)).toBe(false)
  expect(shouldSearchOnline('SMART',true,true,0)).toBe(true)
})

it('respects local-only and supports simultaneous lookup on confirmation',()=>{
  expect(shouldSearchOnline('LOCAL',true,true,0)).toBe(false)
  expect(shouldSearchOnline('JOINT',false,true,0)).toBe(false)
  expect(shouldSearchOnline('JOINT',true,false,1)).toBe(true)
})

it('deduplicates by Bangumi ID across pages without dropping different works sharing a title',()=>{
  const matches=[7,2,8,7,9,2].map(bangumiId=>({bangumiId,title:'同名',originalName:'',localId:null,premiere:null}))
  const combined=combineResults([{bangumiId:2}],matches)
  expect(combined.additions.map(item=>item.bangumiId)).toEqual([7,8,9])
  expect(combined.unique.get(2)).toBe(matches[1])
  expect(combineResults([{bangumiId:8},{bangumiId:2}],matches).additions.map(item=>item.bangumiId)).toEqual([7,9])
})

it('keeps loosely related upstream suggestions accessible without displacing a direct title match',()=>{
  const suggestions=['风语咒','剧场版 咒术回战 0','血咒圣痕'].map((title,bangumiId)=>({
    bangumiId,title,originalName:'',localId:null,premiere:null
  }))
  const groups=groupAdditions('咒术 回战',true,suggestions)
  expect(groups.direct).toEqual([suggestions[1]])
  expect(groups.other).toEqual([suggestions[0],suggestions[2]])
  expect(groupAdditions('别名',false,suggestions).direct).toEqual(suggestions)
  expect(groupAdditions('2',true,suggestions).direct).toEqual([suggestions[2]])
})
