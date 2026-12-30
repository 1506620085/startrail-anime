import records from './sample.json'
export const shows = records
export function filterShows(query:string) {
  return shows.filter(s=>(s.name+' '+s.tags).includes(query.trim()))
}
export function art(id:number) {
  return {backgroundPosition: (id%4*100/3)+'% '+Math.floor(id/4)*50+'%'}
}
