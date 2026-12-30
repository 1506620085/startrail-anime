import {expect,it} from 'vitest'
import {filterShows,shows} from './catalog'
it('supports title, genre and trimmed queries',()=>{
  expect(filterShows('  月夜 ')).toEqual([shows[5]])
  expect(filterShows('奇幻')).toHaveLength(4)
})
it('distinguishes empty query from empty results',()=>{
  expect(filterShows('')).toHaveLength(12)
  expect(filterShows('未收录示例')).toHaveLength(0)
})
