const {chromium}=require('playwright');
const {execFileSync}=require('node:child_process');
const fs=require('node:fs'),path=require('node:path');
const {pathToFileURL}=require('node:url');
(async()=>{
 fs.mkdirSync('tests/backups',{recursive:true});
 fs.mkdirSync('build',{recursive:true});
 const browser=await chromium.launch({channel:'chrome'});
 try{
  for(const tag of ['v2.3.2','v2.3.3','v2.5.0']){
   const file=path.resolve('build',tag+'.html');
   fs.writeFileSync(file,execFileSync('git',['show',tag+':assets/index.html']));
   const page=await browser.newPage({acceptDownloads:true});
   page.setDefaultTimeout(5000);
   await page.goto(pathToFileURL(file).href);
   await page.waitForSelector('.tile');
   const dl=page.waitForEvent('download');
   await page.evaluate(tag=>{
    c.city='Тест '+tag;c.dock=['ar.tvplayer.tv'];c.labels={'ar.tvplayer.tv':'Эфир'};
    c.floatOn=true;c.floatSize=38;c.keys={'4143':['block','','']};
    if(tag==='v2.5.0')c.zone='Europe/Berlin';
    backup();
   },tag);
   await (await dl).saveAs('tests/backups/'+tag+'.json');
   await page.close();
  }
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});
