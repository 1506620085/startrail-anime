// Build first. All API responses are fixtures, including posters and the authenticated session.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')

async function test(browser,base,width){
  const page=await browser.newPage({viewport:{width,height:880}})
  page.setDefaultTimeout(6500)
  const errors=[],lookups=[],localQueries=[],imports=[]
  const card={id:1,bangumiId:294993,title:'咒术回战',originalName:'呪術廻戦',premiere:'2020-10-02',poster:'/api/v1/media/test'}
  const other={bangumiId:331559,title:'剧场版 咒术回战 0',localId:null}
  const image=Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')
  let prefs={regions:[],platforms:[],searchAll:true,preferChinese:false,searchMode:'SMART'}
  let detailCount=0,rejectImage=false
  page.on('pageerror',e=>errors.push(e.message))
  await page.route('**/api/v1/**',async route=>{
    const request=route.request()
    const {pathname,searchParams}=new URL(request.url())
    const path=pathname.slice('/api/v1/'.length),q=searchParams.get('q')
    const respond=json=>route.fulfill({json})
    if(path==='system/info')return respond({name:'test',phase:'S5.1'})
    if(path==='me')return respond({id:'account',nickname:'测试',email:'test@local.test'})
    if(path==='me/preferences'){
      if(request.method()==='PUT')prefs=request.postDataJSON()
      return respond(prefs)
    }
    if(path==='auth/csrf')return respond({header:'X-CSRF',token:'test'})
    if(path==='subjects/options'||path==='me/library/counts')return respond({})
    if(path==='me/library/flags'||path.endsWith('/relations'))return respond([])
    if(path.startsWith('me/library/'))return respond({progress:{watched:0},watchedIds:[]})
    if(path.startsWith('media/')){
      if(rejectImage){rejectImage=false;return route.fulfill({status:503})}
      return route.fulfill({contentType:'image/png',body:image})
    }
    if(path==='subjects'){
      if(q)localQueries.push(q)
      return respond({items:q==='咒术回战'?[card]:[],nextCursor:null})
    }
    if(path==='search/bangumi'){
      lookups.push(q)
      if(searchParams.has('refresh'))return route.fulfill({status:503})
      return respond({items:[{...card,localId:1},other,other],cached:true,fetchedAt:'2026-12-21T10:00:00Z',
        stale:q==='未匹配',nextCursor:null})
    }
    if(path==='imports/bangumi'){
      imports.push(request.postDataJSON())
      return respond({id:imports.at(-1).bangumiId===card.bangumiId?1:2})
    }
    if(path.endsWith('/episodes'))return respond({items:[],nextCursor:null})
    if(path==='subjects/1'||path==='subjects/2'){
      const first=++detailCount===1
      return respond({subject:{...card,poster:'/api/v1/media/detail'},tags:[],aliases:['Jujutsu Kaisen'],summary:first?'本地简介':'更新后的简介',
        syncedAt:first?'2026-12-19T10:00:00Z':'2026-12-21T10:00:00Z',refreshQueued:first,pendingRelations:[other]})
    }
    errors.push(path)
    return route.abort()
  })

  const input=page.getByRole('searchbox')
  const button=name=>page.getByRole('button',{name,exact:true})
  const fits=async()=>assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width)
  await page.goto(base+'/catalog')
  await page.getByText(/本地暂无匹配作品/).waitFor()
  await input.evaluate(node=>{
    node.dispatchEvent(new CompositionEvent('compositionstart',{bubbles:true}))
    node.value='zhou'
    node.dispatchEvent(new InputEvent('input',{bubbles:true,isComposing:true}))
    node.dispatchEvent(new KeyboardEvent('keydown',{key:'Enter',bubbles:true,isComposing:true}))
  })
  await page.waitForTimeout(300)
  assert.deepEqual(localQueries,[])
  await input.dispatchEvent('compositionend')
  await input.fill('咒')
  await input.fill('咒术回战')
  await page.locator('.grid .card').waitFor()
  await input.press('Enter')
  await input.fill('未匹配')
  await page.getByText(/本地没有匹配的作品/).waitFor()
  assert.deepEqual(localQueries,['咒术回战','未匹配'])
  await input.fill('咒术回战')
  await input.press('Enter')
  await page.locator('.grid .card').waitFor()
  await input.fill('未匹配')
  await page.getByText(/本地没有匹配的作品/).waitFor()
  assert.deepEqual(lookups,[])
  await input.press('Enter')
  await page.getByText(/上游数据暂未更新/).waitFor()
  assert.deepEqual(lookups,['未匹配'])
  async function mode(title){
    await page.goto(base+'/account/profile')
    await page.getByRole('radio',{name:new RegExp(title)}).check()
    await button('保存偏好').click()
    await page.getByText('偏好已保存').waitFor()
    await page.goto(base+'/catalog')
    await page.getByText(/本地暂无匹配作品/).waitFor()
  }
  await mode('仅本地')
  await input.fill('另一条查询')
  await input.press('Enter')
  await page.getByText(/本地没有匹配的作品/).waitFor()
  await page.getByText(/仅本地 ·/).waitFor()
  await page.goto(base+'/catalog?q=bookmark&remote=1&resumeImport=331559')
  await button('确认同步并查看').waitFor()
  assert.equal(lookups.length,1)
  assert.deepEqual(imports,[])
  await button('取消').click()
  await button('在 Bangumi 补搜').click()
  await page.locator('.match').first().waitFor()
  assert.deepEqual(lookups,['未匹配','bookmark'])
  await button('收起补搜').click()
  await mode('联合搜索')
  await input.fill('咒术回战')
  await button('确认搜索').click()
  await page.locator('.grid .supplement').waitFor()
  assert.equal(await page.locator('.match').count(),1)
  await button('重新补搜').click()
  await page.getByText(/上游数据暂未更新/).waitFor()
  await fits()
  rejectImage=true
  await page.locator('.grid .supplement').click()
  await button('重试封面').click()
  await page.locator('.intro .poster .loaded').waitFor()
  await page.getByText('更新后的简介').waitFor()
  assert.equal(detailCount,2)
  await button('关联作品').click()
  await button('导入并查看').click()
  await page.waitForURL(base+'/subject/2')
  assert.deepEqual(imports,[{bangumiId:294993,supplement:true},{bangumiId:331559,supplement:true}])
  assert.deepEqual(errors,[])
  await page.close()
  console.log('Search policy, cache fallback, detail refresh, pending relation and poster retry',width,'PASS')
}
async function run(){
  const {preview}=await import('vite')
  const server=await preview({configFile:false,preview:{host:'127.0.0.1',port:0}})
  try{
    const browser=await chromium.launch(process.env.EDGE?{channel:'msedge'}:{})
    try{
      for(const width of [1440,390])await test(browser,'http://127.0.0.1:'+server.httpServer.address().port,width)
    }finally{await browser.close()}
  }finally{await server.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
