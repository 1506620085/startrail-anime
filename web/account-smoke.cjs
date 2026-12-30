// Real local SMTP delivery via Mailpit. Only run against an isolated application database.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
const {randomUUID}=require('node:crypto')
const {spawn}=require('node:child_process')
const {once}=require('node:events')
const fs=require('node:fs/promises')
const web=process.env.WEB_URL||'http://127.0.0.1:15173'
const inbox=process.env.MAILPIT_URL||'http://127.0.0.1:8025'
for(const base of [web,inbox])assert.equal(new URL(base).hostname,'127.0.0.1')

async function link(email,mode){
  for(let n=0;n<40;n++){
    const list=await (await fetch(inbox+'/api/v1/messages')).json()
    for(const entry of list.messages.filter(m=>m.To.some(a=>a.Address===email))){
      const message=await (await fetch(inbox+'/api/v1/message/'+entry.ID)).json()
      const url=message.Text.split(/\s+/).find(s=>s.startsWith(web+'/account/'+mode+'#'))
      if(url)return url
    }
    await new Promise(resolve=>setTimeout(resolve,250))
  }
  throw Error('Mailpit missing '+mode+' email')
}
async function submit(page){
  await page.locator('form button.primary').click()
}
async function emailLink(page,email,mode){
  await page.fill('#email',email)
  await submit(page)
  await page.getByRole('status').waitFor()
  await page.goto(await link(email,mode))
  await page.waitForURL(web+'/account/'+mode)
  await page.locator('#repeat').waitFor()
  assert.equal(new URL(page.url()).hash,'')
}
async function register(page,user){
  await page.goto(web+'/account/register')
  await emailLink(page,user.email,'verify')
  await page.fill('#nickname',user.name)
  await page.fill('#password',user.password)
  await page.fill('#repeat',user.password)
  await submit(page)
  await page.getByText(/邮箱已验证/).waitFor()
}
async function login(page,user){
  await page.fill('#email',user.email)
  await page.fill('#password',user.password)
  await submit(page)
  await page.locator('#account',{hasText:user.name}).waitFor()
}
async function logout(page){
  await page.click('#account')
  await page.getByRole('button',{name:'退出登录'}).click()
  await page.locator('#account',{hasText:'登录'}).waitFor()
}
async function restartSession(browser,user){
  const base='http://127.0.0.1:18181'
  const context=await browser.newContext()
  const http=context.request
  try{
    for(const first of [true,false]){
      const child=spawn('java',['-jar',process.env.RESTART_JAR,'--spring.profiles.active=api',
        '--server.port=18181','--server.address=127.0.0.1','--startrail.sync.enabled=false'],{
        windowsHide:true,stdio:'ignore'
      })
      try{
        let up=false
        for(let i=0;i<90;i++){
          if(child.exitCode!==null)throw Error('Test API process exited')
          const health=await fetch(base+'/actuator/health').catch(()=>null)
          if(health?.ok){up=true;break}
          await new Promise(resolve=>setTimeout(resolve,500))
        }
        assert.ok(up,'Test API not ready')
        if(first){
          const csrf=await (await http.get(base+'/api/v1/auth/csrf')).json()
          const response=await http.post(base+'/api/v1/auth/login',{
            headers:{[csrf.header]:csrf.token},data:{email:user.email,password:user.password}
          })
          assert.equal(response.status(),200)
        }else if(process.env.EXPORT_CONTRACT){
          const docs=await http.get(base+'/v3/api-docs')
          assert.equal(docs.status(),200)
          const spec=await docs.json()
          assert.ok(spec.paths['/api/v1/auth/login'])
          await fs.writeFile(process.env.EXPORT_CONTRACT,JSON.stringify(spec))
        }
        const result=await http.get(base+'/api/v1/me')
        assert.equal(result.status(),200)
        assert.equal((await result.json()).email,user.email)
      }finally{
        if(child.exitCode===null){
          const stopped=once(child,'exit')
          child.kill()
          await stopped
        }
      }
    }
    console.log('JDBC session after API restart PASS')
  }finally{await context.close()}
}
async function run(){
  const browser=await chromium.launch(process.env.EDGE?{channel:'msedge'}:{})
  const account=name=>({name,email:randomUUID()+'@local.test',password:randomUUID()})
  const a=account('星轨甲'),b=account('星轨乙')
  const errors=[]
  try{
    const desktop=await browser.newContext({viewport:{width:1440,height:960}})
    const mobile=await browser.newContext({viewport:{width:390,height:844}})
    const page=await desktop.newPage(),other=await desktop.newPage(),phone=await mobile.newPage()
    for(const tab of [page,other,phone]){
      tab.setDefaultTimeout(12000)
      tab.on('pageerror',e=>errors.push(e.message))
    }
    await register(page,a)
    await register(phone,b)
    if(process.env.RESTART_JAR)await restartSession(browser,a)
    await other.goto(web+'/library')
    await other.getByText('登录后查看你的个人番单').waitFor()
    await page.goto(web+'/library?tab=待看')
    await page.getByRole('link',{name:'登录',exact:true}).click()
    await login(page,a)
    if(process.env.HYBRID_TEST==='true'){
      // Dedicated archive database, Mailpit and test bucket only. One real poster,
      // with browser image caching bypassed so every page checks server-side reuse.
      const lookup=async path=>{
        const res=await desktop.request.get(web+'/api/v1/'+path)
        assert.equal(res.status(),200,path)
        return res.json()
      }
      const hits=(await lookup('subjects?q='+encodeURIComponent('咒术回战'))).items
      assert.equal(hits[0].bangumiId,294993)
      assert(hits.length>=10)
      const selected=hits.find(item=>item.bangumiId===369304)
      assert(selected)
      const tags=new Set()
      const surfaces=new Set()
      let current=''
      await page.route('**/poster',async route=>{
        if(!route.request().url().endsWith(selected.poster))return route.abort()
        const res=await route.fetch({timeout:45000})
        assert.equal(res.status(),200,'real poster')
        assert.match(res.headers().etag,/^"[a-f0-9]{64}"$/)
        tags.add(res.headers().etag)
        surfaces.add(current)
        await route.fulfill({response:res})
      })
      async function open(path,surface,selector=''){
        current=surface
        await page.goto(web+path)
        if(selector)await page.locator(selector).first().scrollIntoViewIfNeeded()
        await page.locator('img.loaded[src="'+selected.poster+'"]').first().waitFor({timeout:50000})
        assert(surfaces.has(surface))
      }
      await page.goto(web+'/account/profile')
      await page.getByRole('radio',{name:/联合搜索/}).check()
      await page.getByText('保存偏好',{exact:true}).click()
      await page.getByText('偏好已保存').waitFor()
      assert.equal((await lookup('me/preferences')).searchMode,'JOINT')
      await open('/catalog?q='+encodeURIComponent('咒术回战'),'catalog')
      await page.locator('input[type=search]').press('Enter')
      const card=page.locator('.grid article').filter({has:page.locator('a[href="/subject/'+selected.id+'"]')})
      await card.locator('.supplement').waitFor({timeout:45000})
      const suggestions=page.locator('.matches details')
      if(await suggestions.count()){
        assert.equal(await suggestions.evaluate(element=>element.open),false)
        await suggestions.locator('summary').click()
        await suggestions.locator('.match').first().waitFor()
        await suggestions.locator('summary').click()
      }
      current='detail'
      await card.locator('.supplement').click()
      await page.waitForURL(web+'/subject/'+selected.id,{timeout:50000})
      await page.locator('.intro img.loaded').waitFor()
      // The SPA can reuse a decoded image without another HTTP request.
      // A direct navigation also checks the server-side hit for this surface.
      if(!surfaces.has('detail'))await open('/subject/'+selected.id,'detail')
      const first=(await lookup('subjects/'+selected.id+'/episodes')).items[0].sort
      await page.getByRole('button',{name:'第 '+first+' 集标为已看',exact:true}).click()
      await page.getByRole('button',{name:'第 '+first+' 集撤销已看',exact:true}).waitFor()
      await open('/library','library')
      await open('/','home')
      await open('/subject/'+hits[0].id+'?relations=1','relations','a.card[href="/subject/'+selected.id+'"]')
      assert.equal(tags.size,1)
      assert.deepEqual([...surfaces],['catalog','detail','library','home','relations'])
      assert.deepEqual(errors,[])
      console.log('Hybrid live search, preferences, supplement, progress and five surfaces PASS',...tags)
      return
    }
    if(process.env.FACET_TEST==='true'){
      await page.goto(web+'/account/profile')
      await page.getByLabel('韩国',{exact:true}).check()
      await page.getByLabel('TV',{exact:true}).check()
      await page.getByLabel('优先显示有中文名的作品').check()
      await page.getByText('保存偏好',{exact:true}).click()
      await page.getByText('偏好已保存',{exact:true}).waitFor()
      await phone.goto(web+'/account/login')
      await login(phone,a)
      await phone.goto(web+'/account/profile')
      await phone.getByLabel('韩国',{exact:true}).waitFor()
      assert(await phone.getByLabel('韩国',{exact:true}).isChecked())
      for(const url of ['/season','/calendar','/']){
        const request=phone.waitForRequest(r=>decodeURIComponent(r.url()).includes('region=韩国')&&r.url().includes('platform=TV'))
        await phone.goto(web+url)
        await request
        assert.equal(await phone.evaluate(()=>document.documentElement.scrollWidth),390)
      }
      await phone.goto(web+'/catalog?q=328609')
      await phone.locator('.grid .card').first().waitFor()
      await phone.getByLabel('地区',{exact:true}).selectOption('日本')
      await phone.getByLabel('题材',{exact:true}).selectOption('日常')
      await phone.locator('.grid .card').first().click()
      await phone.locator('.classification',{hasText:'日本'}).waitFor()
      await page.goto(web+'/catalog?q=533')
      await page.locator('.grid .card').first().click()
      await page.locator('.classification',{hasText:'美国'}).waitFor()
      await page.getByText(/元标签与资料栏不一致/).waitFor()
      await logout(page)
      await page.goto(web+'/account/login')
      await login(page,b)
      await page.goto(web+'/account/profile')
      await page.getByLabel('韩国',{exact:true}).waitFor()
      assert.equal(await page.getByLabel('韩国',{exact:true}).isChecked(),false)
      assert.deepEqual(errors,[])
      console.log('Preferences persistence, account isolation, calendar, home, season, search, detail and conflict PASS')
      return
    }
    if(process.env.LIVE_BANGUMI_TEST==='true'){
      const api=web+'/api/v1/'
      const get=async path=>{
        const r=await desktop.request.get(api+path)
        assert.equal(r.status(),200,path+' status '+r.status())
        return r.json()
      }
      const source=Number(process.env.LIVE_SUBJECT_ID||328609)
      const found=(await get('search/bangumi?q='+source)).items.find(x=>x.bangumiId===source)
      assert(found)
      console.log('Bangumi lookup',source,found.title,found.localId?'existing':'new')
      const csrf=await get('auth/csrf')
      const imported=await desktop.request.post(api+'imports/bangumi',{
        headers:{[csrf.header]:csrf.token},data:{bangumiId:source},timeout:240000
      })
      assert.equal(imported.status(),200,'import status '+imported.status())
      const {id}=await imported.json()
      const detail=await get('subjects/'+id)
      assert.equal(detail.subject.bangumiId,source)
      assert(detail.listed>0)
      console.log('Import PASS',id,detail.listed,'episodes')
      const url=web+detail.subject.poster
      const images=await Promise.all(Array.from({length:30},()=>desktop.request.get(url)))
      const sha=require('node:crypto').createHash
      const digest=async r=>sha('sha256').update(await r.body()).digest('hex')
      const expected=await digest(images[0])
      for(const image of images){
        assert.equal(image.status(),200,'poster status '+image.status())
        assert.match(image.headers()['content-type'],/^image\//)
        assert.equal(await digest(image),expected)
      }
      console.log('30 poster reads PASS',expected)
      const matches=await get('search/bangumi?q='+encodeURIComponent(found.title))
      assert(matches.items.some(x=>x.bangumiId===source&&x.localId===id))
      console.log('Online keyword search with local mapping PASS')
      return
    }
    await page.getByText('待看 · 暂无作品').waitFor()
    assert.equal(new URL(page.url()).searchParams.get('tab'),'待看')
    await other.locator('#account',{hasText:a.name}).waitFor()
    await other.locator('.library-tabs').waitFor()
    await phone.goto(web+'/account/login')
    await login(phone,a)
    if(process.env.CATALOG_TEST==='true'){
      // Exercise only the chosen poster, never prefetch the full home page in this test.
      const api=web+'/api/v1/'
      const read=async path=>{
        const r=await desktop.request.get(api+path)
        assert.equal(r.status(),200,path)
        return r.json()
      }
      let chosen, longest=0, checked=0
      for(const source of [328609,405785,1606,253,277627,236,975,1428]){
        const found=(await read('subjects?q='+source)).items.find(x=>x.bangumiId===source)
        if(!found)continue
        checked++
        const path='subjects/'+found.id
        const detail=await read(path)
        assert.equal(detail.subject.bangumiId,source)
        assert.equal(found.poster,'/api/v1/media/bangumi/subjects/'+source+'/poster')
        await read(path+'/relations')
        let cursor='',seen=new Set()
        do{
          const list=await read(path+'/episodes?limit=24'+cursor)
          for(const ep of list.items){assert(!seen.has(ep.id));seen.add(ep.id)}
          cursor=list.nextCursor?'&cursor='+list.nextCursor:''
        }while(cursor)
        assert.equal(seen.size,detail.listed)
        longest=Math.max(longest,seen.size)
        if(source===328609)chosen=found
        console.log('Catalog',source,found.title,seen.size)
      }
      assert(checked>=5)
      assert(longest>24)
      for(const ctx of [desktop,mobile])await ctx.route('**/media/bangumi/**',route=>
        route.request().url().endsWith(chosen.poster)?route.continue():route.abort())
      const path='/subject/'+chosen.id
      await page.goto(web+path)
      await page.getByRole('button',{name:'标记第 1 集已看',exact:true}).click()
      await page.getByText(/已记录 1 集/).first().waitFor()
      for(const url of [path,'/','/library']){
        await phone.goto(web+url)
        await phone.reload()
        await phone.getByText(url===path?/已记录 1 集/:/下一集待看.*第 2 集/).first().waitFor()
        console.log('mobile progress PASS',url)
      }
      await page.getByRole('button',{name:'关联作品'}).click()
      await page.locator('.grid .card').first().waitFor()
      await page.getByRole('button',{name:'♡ 收藏',exact:true}).click()
      await page.getByText('♥ 已收藏',{exact:true}).waitFor()
      for(const text of ['initial review','edited review']){
        await page.getByLabel('我的私人观后感').fill(text)
        await page.getByRole('button',{name:'保存观后感'}).click()
        await page.getByText('已保存，仅自己可见。').waitFor()
      }
      await phone.goto(web+path)
      await phone.getByLabel('我的私人观后感').waitFor()
      assert.equal(await phone.getByLabel('我的私人观后感').inputValue(),'edited review')
      page.once('dialog',d=>d.accept())
      await page.getByRole('button',{name:'删除',exact:true}).click()
      await page.getByText('已删除观后感。').waitFor()
      const keys=[]
      await page.route('**/catch-up?*',async route=>{
        keys.push(route.request().headers()['idempotency-key'])
        if(keys.length>1)return route.continue()
        const committed=await route.fetch()
        assert.equal(committed.status(),200)
        await route.abort('failed')
      })
      await page.getByRole('button',{name:/看到最新集|全部标为已看/}).click()
      await page.locator('.write-error button').click()
      await page.getByText(/已记录 12 集/).first().waitFor()
      assert(keys[0]&&keys.length===2&&keys[0]===keys[1])
      console.log('relations, favorite, review CRUD and lost response retry PASS')
    }
    await phone.goto(web+'/account/profile')
    await phone.getByText(a.email).waitFor()
    assert.equal(await phone.evaluate(()=>document.documentElement.scrollWidth),390)
    await logout(page)
    await other.getByText('登录后查看你的个人番单').waitFor()
    await page.goto(web+'/account/login')
    await login(page,b)
    await other.locator('#account',{hasText:b.name}).waitFor()
    await other.click('#account')
    await other.getByText(b.email).waitFor()
    assert.equal(await other.getByText(a.email).count(),0)
    await phone.goto(web+'/account/forgot')
    await emailLink(phone,a.email,'reset')
    a.password=randomUUID()
    await phone.fill('#password',a.password)
    await phone.fill('#repeat',a.password)
    await submit(phone)
    await phone.getByText(/密码已更新/).waitFor()
    await login(phone,a)
    await other.reload()
    await other.getByText(b.email).waitFor()
    await logout(phone)
    await logout(page)
    assert.deepEqual(errors,[])
    console.log('Mailpit registration, login return, two accounts, two tabs, mobile reset and logout PASS')
  }finally{await browser.close()}
}
run().catch(e=>{console.error(e.message.replace(/#[\w-]{43}/g,'#redacted'));process.exitCode=1})
