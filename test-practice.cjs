const {chromium}=require('playwright'),assert=require('node:assert/strict'),fs=require('fs');
const fn=fs.readFileSync('app/src/main/assets/practice.js','utf8').trim();
(async()=>{
 const browser=await chromium.launch({channel:'chrome'});
 try{
 const page=await browser.newPage();
 await page.route('**/*',route=>route.fulfill({contentType:'text/html; charset=utf-8',body:`<meta charset=utf-8><button aria-haspopup="menu" aria-expanded="false" id="acc">Conta de prática<br>$ 10000</button>
 <div role="tab" aria-selected="true">EUR/JPY (OTC)</div>Binária
 <section><label>Invest<input id="value" value="$ 6"></label><label>Expiração<input id="time" value="16:15"></label>
 <button onclick="document.title+='u'">Acima</button><button onclick="document.title+='d'">Abaixo</button></section>
 <button onclick="document.title+='h'">Histórico de trading</button>`}));
 await page.goto('https://iqoption.com/traderoom/');
 const run=(cmd,key='',dir=1,deadline=Date.now()+2000)=>page.evaluate(fn+'('+[cmd,key,dir,deadline].map(x=>JSON.stringify(x)).join(',')+')');
 console.log(await page.locator('#acc').innerText());const check=await run('check');console.log(check.summary||check.reason);assert(check.ok);
 for(const [sel,change] of [['#acc',"e.innerHTML='Conta real<br>$ 500'"],['#acc',"e.innerHTML='$ 500'"],['#value',"e.value='10'"],['[role=tab]',"e.innerText='USD/CAD'"],['section',"e.innerHTML+='<button>Acima</button>'"],['section',"e.hidden=true"],['section',"e.innerHTML+='<div>Saldo real</div>'"]]){
  await page.evaluate("(()=>{const e=document.querySelector('"+sel+"');"+change+"})()");
  const response=await run('send',check.key);
  assert(!response.ok);assert.equal(await page.title(),'');console.log(response.reason);
  await page.reload();
 }
 await page.evaluate(()=>{document.querySelector('#time').remove();document.querySelector('#acc').innerHTML='Conta de prática';});
 assert.equal((await run('check')).key,check.key);
 console.log('Sem relogio e sem saldo numerico OK');
 await page.evaluate(()=>{const e=document.querySelector('#acc');e.innerText='Perfil';e.setAttribute('data-active-balance-type','PRACTICE')});
 assert.equal((await run('check')).key,check.key);
 await page.evaluate(()=>document.querySelector('#acc').setAttribute('data-active-balance-type','REAL'));
 assert(!(await run('send',check.key)).ok);
 await page.evaluate(()=>document.querySelector('#acc').setAttribute('data-active-balance-type','PRACTICE'));
 console.log('Sem texto de conta e troca para real OK');
 assert(!(await run('send',check.key,1,0)).ok);
 assert(!(await run('send',check.key,0)).ok);
 assert((await run('send',check.key)).ok);
 assert((await run('send',check.key,-1)).ok);
 assert((await run('history')).ok);assert.equal(await page.title(),'udh');
 console.log('OK');
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exit(1)});
