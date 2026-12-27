const {chromium}=require('playwright');
const {spawn}=require('node:child_process');
const readline=require('node:readline');
const assert=require('node:assert/strict');
const path=require('node:path');
(async()=>{
 const server=spawn('java',['-Dfile.encoding=UTF-8','-cp','build/tests'+path.delimiter+'json.jar','tv.minimal.home.Loopback'],{stdio:['pipe','pipe','inherit']});
 let browser;
 try {
  const lines=readline.createInterface({input:server.stdout});
  const first=await lines[Symbol.asyncIterator]().next();
  const [addr,pin]=first.value.split(' ');
  browser=await chromium.launch({channel:'chrome',headless:true});
  const page=await browser.newPage();
  const errors=[];
  page.on('pageerror',e=>errors.push(e.message));
  page.setDefaultTimeout(6000);
  await page.goto('http://'+addr);
  await page.locator('#login input').fill(pin);
  const loaded=page.waitForResponse(r=>r.url().endsWith('/preview'));
  await page.locator('#login button').click();
  assert.equal((await loaded).status(),200);
  const tab=t=>page.locator('nav button').filter({hasText:t}).click();
  await tab('Диагностика');
  await page.getByText('Тестовый замер').waitFor();
  await tab('Погода');
  await page.locator('#edit select').first().selectOption('city');
  await page.locator('#apply').click();
  await page.getByText('Настройки применены').waitFor();
  assert.equal(await page.evaluate(()=>data.config.zone),'city');
  assert.equal(await page.evaluate(()=>data.revision),1);
  assert.deepEqual(errors,[]);
  console.log('Online browser OK');
 } finally {server.stdin.end();if(browser)await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
