// Use the real catalog and Vue components with deterministic viewport geometry.
const {chromium}=require('playwright')
const assert=require('node:assert/strict')
async function run(){
  const browser=await chromium.launch(process.env.EDGE?{channel:'msedge'}:{})
  try{
    const page=await browser.newPage({viewport:{width:1440,height:800}})
    const seen=[]
    await page.route('**/api/v1/media/**',async route=>{
      seen.push(new URL(route.request().url()).pathname)
      await route.fulfill({contentType:'image/png',body:Buffer.from(
        'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=','base64')})
    })
    const base='http://127.0.0.1:15173'
    const data=await (await page.request.get(base+'/api/v1/subjects?limit=100')).json()
    assert.equal(data.items.length,100)
    assert.equal(seen.length,0)
    await page.route('**/api/v1/subjects*',route=>route.fulfill({json:data}))
    await page.addInitScript(()=>{
      const style=document.createElement('style')
      style.textContent='.grid{position:fixed!important;inset:0!important;overflow:auto!important;display:grid!important;grid-template-columns:repeat(4,200px)!important;grid-auto-rows:400px!important;gap:0!important;padding:0!important}.grid .poster{height:260px!important}'
      document.addEventListener('DOMContentLoaded',()=>document.head.append(style))
    })
    await page.goto(base+'/catalog')
    await page.waitForFunction(()=>document.querySelectorAll('.grid img.loaded').length>=8)
    assert.deepEqual(seen.slice().sort(),data.items.slice(0,8).map(x=>x.poster).sort())
    await page.locator('.grid').evaluate(el=>el.scrollTop=800)
    await page.waitForFunction(()=>document.querySelectorAll('.grid img.loaded').length>=16)
    assert.equal(seen.length,16)
    await page.locator('.grid').evaluate(el=>el.scrollTop=0)
    await page.waitForTimeout(350)
    assert.equal(seen.length,16)
    console.log('100 results, 8 visible, 8 after scroll, 0 repeated on return PASS')
  }finally{await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
