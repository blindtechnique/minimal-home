const {chromium}=require('playwright');
const path=require('path'),fs=require('fs'),assert=require('assert'),{pathToFileURL}=require('url');
(async()=>{
const b=await chromium.launch({channel:'chrome',headless:true});
try{
 const page=await b.newPage({viewport:{width:1440,height:940},acceptDownloads:true});
 const errors=[];page.on('pageerror',e=>{errors.push(e.message);console.log(e.message)});
 page.setDefaultTimeout(4000);
 await page.goto(pathToFileURL(path.resolve('assets/index.html')).href);
 const press=t=>page.getByRole('button',{name:t,exact:true}).first().click();
 await page.waitForSelector('.tile');await page.waitForTimeout(300);
 await page.screenshot({path:'Studio.png'});
 await press('Жидкое стекло');await page.screenshot({path:'Glass.png'});
 await press('Приложения');await page.locator('.item input').first().fill('Мой эфир');await page.locator('[title=Ниже]').first().click();
 await press('Сохранить локально');await page.reload();await press('Приложения');
 assert.equal(await page.locator('.item input').nth(1).inputValue(),'Мой эфир');
 await press('Обои');
 let fc=page.waitForEvent('filechooser');await press('Загрузить фото');await (await fc).setFiles('Studio.png');
 await page.waitForSelector('text=Вернуть Bing');await press('Копии');let dl=page.waitForEvent('download');await press('Скачать JSON');let file=await (await dl).path();
 assert(JSON.parse(fs.readFileSync(file)).config.photo.length>10000);
 await press('Стандартное оформление');fc=page.waitForEvent('filechooser');await press('Импорт JSON');await (await fc).setFiles(file);await page.waitForSelector('text=Копия загружена в черновик');
 await press('Пульт');assert.equal(await page.locator('.remote button').count(),6);
 await page.locator('.remote button').last().click();
 await page.locator('#edit select').first().selectOption('ar.tvplayer.tv');
 await page.locator('#edit select').nth(1).selectOption('block');
 await page.locator('#edit input[type=checkbox]').check();
 await page.locator('#notify').evaluate(n=>n.hidden=true);await page.screenshot({path:'Remote.png'});
 await press('Запуск');await page.locator('#edit select').first().selectOption('ar.tvplayer.tv');
 await press('Обои');fc=page.waitForEvent('filechooser');await press('Добавить в альбом');await (await fc).setFiles('Studio.png');
 await page.waitForSelector('.album .photo');await page.locator('[title=Избранное]').click();
 await press('Сохранить локально');await page.reload();await press('Пульт');
 assert(await page.locator('#edit input').isChecked());await page.locator('#edit input').uncheck();
 await page.locator('[data-key="4186"]').click();assert.equal(await page.locator('#edit select').first().inputValue(),'ar.tvplayer.tv');
 assert.equal(await page.locator('#edit select').nth(1).inputValue(),'block');
 await press('Запуск');assert.equal(await page.locator('#edit select').first().inputValue(),'ar.tvplayer.tv');
 await press('Погода');
 await page.locator('#edit select').first().selectOption('Europe/Berlin');
 assert.equal(await page.evaluate(()=>validate(c).zone),'Europe/Berlin');
 assert(await page.evaluate(()=>{try{validate({...c,icons:{[c.dock[0]]:'data:image/jpeg;base64,'+'a'.repeat(150000)}});return false}catch{return true}}));
 await press('Часы');await page.locator('#edit input[type=checkbox]').first().check();
 await page.locator('#edit select').selectOption('bl');
 assert((await page.locator('#overlayExample').getAttribute('style')).includes('bottom'));
 await page.screenshot({path:'Clock.png'});
 await page.setViewportSize({width:390,height:844});
 for(const name of ['Оформление','Приложения','Обои','Погода','Пульт','Запуск','Часы','Диагностика','Копии']){
  await press(name);let width=await page.evaluate(()=>document.documentElement.scrollWidth);console.log(name,width);if(width>390)errors.push(name+' overflow');
  if(name==='Оформление')await page.locator('#notify').evaluate(n=>n.hidden=true);if(name==='Оформление')await page.screenshot({path:'Mobile.png',fullPage:true})
 }
 assert.deepEqual(errors,[]);
 console.log('Offline OK');
}finally{await b.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
