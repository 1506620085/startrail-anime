import {beforeEach,expect,it,vi} from 'vitest'
import {createPinia,setActivePinia} from 'pinia'
import {QueryClient} from '@tanstack/vue-query'
import {useSession} from './session'
import {readSession} from './api/auth'

const cache=new QueryClient()
vi.mock('@tanstack/vue-query',async importOriginal=>({
  ...await importOriginal<typeof import('@tanstack/vue-query')>(),useQueryClient:()=>cache
}))
vi.mock('./api/auth',()=>({readSession:vi.fn(),submit:vi.fn()}))
const a={id:'a',nickname:'甲',email:'a@local.test'}
const b={id:'b',nickname:'乙',email:'b@local.test'}
beforeEach(()=>{
  setActivePinia(createPinia())
  cache.clear()
  vi.resetAllMocks()
})

it('removes private entries on logout and account change while keeping public catalog data',async()=>{
  const session=useSession()
  session.changed(a)
  cache.setQueryData(['catalog'],['public'])
  cache.setQueryData(['me','a','library/1'],'note')
  session.changed(b)
  expect(cache.getQueryData(['me','a','library/1'])).toBeUndefined()
  cache.setQueryData(['me','b','home'],'progress')
  await session.logout()
  expect(session.account).toBeNull()
  expect(cache.getQueriesData({queryKey:['me']})).toEqual([])
  expect(cache.getQueryData(['catalog'])).toEqual(['public'])
})

it('ignores a late session response after a different account signs in',async()=>{
  const session=useSession()
  let resolve!:(value:typeof a)=>void
  vi.mocked(readSession).mockReturnValueOnce(new Promise(done=>{resolve=done}))
  const pending=session.refresh()
  session.changed(b)
  resolve(a)
  await pending
  expect(session.account?.id).toBe('b')
})
