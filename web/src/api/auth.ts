import type {components} from './generated'
export type Account = Required<components['schemas']['Account']>
type Csrf = Required<components['schemas']['Csrf']>
export type Action = 'register'|'login'|'logout'|'forgot'|'verify'|'reset'

const messages:Record<string,string> = {
  LOGIN_FAILED:'邮箱或密码有误，请重新输入。',
  INVALID_INPUT:'请检查输入内容和格式。',
  LINK_INVALID:'链接已失效或已使用，请重新申请。',
  TOO_MANY_REQUESTS:'操作过于频繁，请稍后再试。',
  MAIL_BUSY:'邮件服务繁忙，请稍后再试。',
  IMPORT_BUSY:'已有作品正在导入，请稍后重试。',
  UPSTREAM_LIMIT:'Bangumi 请求频繁，请稍后再试。',
  UPSTREAM_UNAVAILABLE:'暂时无法获取完整资料，请稍后再试。',
  NOT_FOUND:'条目不存在或不可展示。',
  ACCESS_DENIED:'页面凭据已过期，请再次提交。',
  SESSION_EXPIRED:'登录已过期，请重新登录。'
}

async function request<T>(path:string, options:RequestInit={}):Promise<T> {
  const response = await fetch('/api/v1/'+path,{
    credentials:'same-origin', cache:'no-store', signal:AbortSignal.timeout(12000), ...options
  })
  if(!response.ok){
    const error = await response.json().catch(()=>({}))
    throw new Error(messages[error.code] ?? '暂时无法处理请求，请稍后再试。')
  }
  if([201,202,204].includes(response.status)) return undefined as T
  return response.json()
}

export async function readSession():Promise<Account|null>{
  const response=await fetch('/api/v1/me',{credentials:'same-origin',cache:'no-store',signal:AbortSignal.timeout(8000)})
  if(response.status===401)return null
  if(!response.ok)throw new Error('无法获取账号信息')
  return response.json()
}

// Login, logout and password reset invalidate the previous CSRF session.
export async function submit(action:Action, body:Record<string,string>){
  return post<Account|undefined>('auth/'+action,body)
}

export async function post<T>(path:string,body:object,timeout=12000){
  const csrf=await request<Csrf>('auth/csrf')
  return request<T>(path,{
    signal:AbortSignal.timeout(timeout),
    method:'POST',headers:{'Content-Type':'application/json',[csrf.header]:csrf.token},
    body:JSON.stringify(body)
  })
}
