import type { paths } from './generated'
const path = '/api/v1/system/info' satisfies keyof paths
type Info = paths[typeof path]['get']['responses'][200]['content']['*/*']
export async function loadInfo(): Promise<Info> {
  const response = await fetch(path, {signal:AbortSignal.timeout(7000)})
  if(!response.ok) throw new Error('服务暂不可用')
  const info: Info = await response.json()
  if(!info.name || !info.phase) throw new Error('服务信息缺失')
  return info
}
