const assert = require('node:assert/strict')
const { chromium } = require('playwright')
async function run(){
  const browser = await chromium.launch(process.env.EDGE ? {channel:'msedge'} : {})
  try {
    for (const width of [1440,390]) {
      const page = await browser.newPage({viewport:{width,height:width===390?844:960}})
      const errors = []
      page.setDefaultTimeout(6000)
      page.on('pageerror', error=>errors.push(error.message))
      await page.goto(process.env.WEB_URL || 'http://127.0.0.1:15173')
      await page.locator('.spotlight').waitFor()
      assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),width)
      if (process.env.SCREENSHOT) await page.screenshot({path:'../docs/s1/home-'+width+'.jpg',quality:90})
      await page.click('.spotlight button')
      await page.waitForURL(/\/(catalog|subject\/\d+)$/)
      await page.goBack()
      await page.waitForSelector('.spotlight')
      for(const label of ['番剧库','季度新番','放送日历','我的番单','追番首页']){
        await page.getByRole('button',{name:label,exact:true}).click()
        await page.getByRole('heading',{name:label,exact:true}).waitFor()
      }
      await page.keyboard.press('/')
      await page.locator('input[type=search]:focus').fill('s1-no-match-'+Date.now())
      await page.getByText(/本地没有匹配的作品/).waitFor()
      await page.getByText('在 Bangumi 补搜').waitFor()
      await page.route('**/api/v1/system/info',async route=>{
        await new Promise(resolve=>setTimeout(resolve,600))
        await route.fulfill({status:503})
      },{times:1})
      await page.reload()
      await page.getByText('正在连接星轨…').waitFor()
      await page.getByText('重新加载').click()
      await page.getByText(/本地没有匹配的作品/).waitFor()
      assert.deepEqual(errors,[])
      console.log(width,'PASS')
      await page.close()
    }
  } finally {await browser.close()}
}
run().catch(e=>{console.error(e);process.exitCode=1})
