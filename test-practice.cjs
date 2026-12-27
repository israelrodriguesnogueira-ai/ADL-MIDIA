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
 await page.evaluate(()=>{
   document.querySelector('section').hidden=true;
   for(const [i,label] of ['ACIMA','ABAIXO'].entries()){
     const d=document.createElement('dialog');
     d.id='confirm'+i;
     d.innerHTML=label+'<button>Confirmar</button><button>Cancelar</button>';
     const box=document.createElement('div');
     box.style='position:fixed;left:90vw;width:8vw;height:8vh;top:'+(61+i*12)+'vh';
     box.setAttribute('aria-controls',d.id);
     box.innerHTML='<span>'+label+'</span>';
     box.onclick=()=>d.showModal();
     document.body.append(box,d);
   }
 });
 for(const side of [1,-1]){
   const review=points=>page.evaluate(fn+"('review','',"+side+",Date.now()+1500,"+JSON.stringify(points)+")");
   assert(!(await review([94,77,94,65])).ok);
   assert((await review([94,65,94,77])).ok);
   assert((await run('inspect','',side)).ok);
   await page.evaluate(()=>document.querySelector('dialog[open]').close());
 }
 await page.reload();
 await page.evaluate(()=>{
   const canvas=document.createElement('canvas');
   canvas.id='iq-surface';
   canvas.style='position:fixed;inset:0;width:100vw;height:100vh;z-index:99';
   document.body.append(canvas);
 });
 const surface=points=>page.evaluate(fn+"('review','',-1,Date.now()+1500,"+JSON.stringify(points)+")");
 assert((await surface([94,65,94,77])).nativeTap);
 assert(!(await surface([94,77,94,65])).nativeTap);
 await page.evaluate(()=>document.querySelector('#iq-surface').remove());
 await page.evaluate(()=>{document.querySelector('#acc').innerText='Conta real';});
 let local=await run('review');
 assert(local.ok&&local.summary.includes('16:15')&&local.summary.includes('EUR/JPY'));
 assert.equal(await page.title(),'u');
 await page.evaluate(()=>document.title='');
 assert((await run('review','',-1)).ok);
 assert.equal(await page.title(),'d');
 await page.evaluate(()=>document.title='');
 await page.evaluate(()=>{
   document.querySelector('section').insertAdjacentHTML('beforeend',
     '<div id="mobile" style="display:flex; flex-direction:column; width:90px; gap:4px">'+
     '<div style="cursor:pointer;height:26px" onclick="document.title+=\'U\'"><span>ACIMA</span></div>'+
     '<div style="cursor:pointer;height:26px" onclick="document.title+=\'D\'"><span>ABAIXO</span></div></div>');
   document.querySelectorAll('section button').forEach(b=>b.hidden=true);
 });
 assert((await run('review','',1)).ok);
 assert((await run('review','',-1)).ok);
 assert.equal(await page.title(),'UD');
 await page.evaluate(()=>{
   document.title='';
   document.querySelector('#mobile').remove();
   document.querySelectorAll('section button').forEach(b=>b.hidden=false);
 });
 await page.evaluate(()=>{
   const buttons=document.querySelectorAll('section button');
   ['Acima','Abaixo'].forEach((d,i)=>{
      const b=buttons[i];
      b.type='button';b.setAttribute('aria-haspopup','dialog');b.setAttribute('aria-label','Abrir confirmação '+d);
      b.onclick=()=>{
        const dialog=document.createElement('dialog');
        dialog.innerHTML=d+'<button onclick="document.title+=1">Confirmar</button><button onclick="document.title+=2">Cancelar</button>';
        document.body.appendChild(dialog);dialog.showModal();
      };
   });
 });
 assert(!(await run('review','',1,0)).ok);
 await page.evaluate(()=>{document.querySelector('section button').type='submit'});
 assert(!(await run('review')).ok);
 await page.evaluate(()=>{document.querySelector('section button').type='button';document.body.insertAdjacentHTML('beforeend','<span id="one">Um clique</span>')});
 assert(!(await run('review')).ok);
 await page.evaluate(()=>document.querySelector('#one').remove());
 await page.evaluate(()=>{
   document.querySelector('[role=tab]').removeAttribute('aria-selected');
   const value=document.querySelector('#value');
   value.parentElement.replaceWith(Object.assign(document.createElement('div'),{textContent:'Invest R$ 2'}));
 });
 assert((await run('review','',-1)).ok);
 assert((await run('inspect','',-1)).ok);
 assert.equal(await page.title(),'');
 await page.evaluate(()=>{
   document.querySelector('dialog').remove();
   document.querySelector('[role=tab]').setAttribute('aria-selected','true');
   document.querySelector('section div').outerHTML='<label>Invest<input id="value" value="$ 6"></label>';
 });
 for(const side of [1,-1]){
   assert((await run('review','',side)).ok);
   assert((await run('inspect','',side)).ok);
   assert(!(await run('inspect','',-side)).ok);
   assert(!(await run('review','',side)).ok);
   assert.equal(await page.title(),'');
   await page.evaluate(()=>document.querySelector('dialog').remove());
 }
 for(const account of ['Conta demo','Conta real','Perfil',null]){
   await page.evaluate(a=>{
     const b=document.querySelector('#acc');
     if(a===null)b.remove();else b.textContent=a;
     document.querySelector('#value').setAttribute('aria-label','Valor ($)');
     document.querySelector('#time').setAttribute('aria-label','Horário');
   },account);
   for(const side of [1,-1]){
     const result=await run('review','',side);
     assert(result.ok&&result.summary.includes('16:15')&&result.summary.includes('$ 6'));
     assert((await run('inspect','',side)).ok);
     assert.equal(await page.title(),'');
     await page.evaluate(()=>document.querySelector('dialog').remove());
   }
 }
 console.log('Preview with practice, real, profile and absent selector OK');
 for(const names of [['Higher','Lower'],['Up','Down'],['Call','Put']]){
   await page.evaluate(names=>{
     const b=document.querySelectorAll('section button');
     document.querySelector('#time').setAttribute('aria-label','Expiration time');
     document.querySelector('#value').setAttribute('aria-label','Amount');
     names.forEach((name,i)=>{
       b[i].textContent=name;b[i].setAttribute('aria-label','Open '+name+' confirmation');
       b[i].onclick=()=>{
         const d=document.createElement('dialog');
         d.innerHTML='<span>'+name+'</span><button onclick="document.title+=1">Confirm</button><button onclick="document.title+=2">Cancel</button>';
         document.body.appendChild(d);d.showModal();
       };
     });
   },names);
   for(const side of [1,-1]){
     assert((await run('review','',side)).ok);
     assert((await run('inspect','',side)).ok);
     assert(!(await run('inspect','',-side)).ok);
     assert.equal(await page.title(),'');
     await page.evaluate(()=>document.querySelector('dialog').remove());
   }
   console.log('English OK '+names.join('/'));
 }
 await page.evaluate(()=>document.querySelector('#time').remove());
 for(const [up,down,hint,yes,no] of [
   ['Arriba','Abajo','Abrir confirmación #','Confirmar','Cancelar'],
   ['Hausse','Baisse','Ouvrir la confirmation #','Confirmer','Annuler'],
   ['Rialzo','Ribasso','Apri conferma #','Conferma','Annulla'],
   ['Höher','Niedriger','Bestätigung öffnen #','Bestätigen','Abbrechen'],
   ['Выше','Ниже','Открыть подтверждение #','Подтвердить','Отмена'],
   ['Yukarı','Aşağı','# onayını aç','Onayla','İptal'],
   ['Naik','Turun','Buka konfirmasi #','Konfirmasi','Batal'],
   ['أعلى','أسفل','فتح تأكيد #','تأكيد','إلغاء'],
   ['上涨','下跌','预览#订单','确认','取消'],
   ['上昇','下降','#注文のプレビュー','確認','キャンセル']
 ]){
   await page.evaluate(([u,d,h,y,n])=>{
     const buttons=document.querySelectorAll('section button');
     [u,d].forEach((t,i)=>{
       const b=buttons[i]; b.textContent=t;b.setAttribute('aria-label',h.replace('#',t));
       b.style.position='absolute';b.style.top=(i?120:260)+'px';b.style.left='620px';
       b.onclick=()=>{const modal=document.createElement('dialog');modal.innerHTML='<span>'+t+'</span><button>'+y+'</button><button>'+n+'</button>';
        document.body.appendChild(modal);modal.showModal()};
     });
   },[up,down,hint,yes,no]);
   for(const direction of [1,-1]){
     const r=await run('review','',direction);
     assert(r.ok,up+' '+r.reason);
     assert((await run('inspect','',direction)).ok,down);
     await page.evaluate(()=>document.querySelector('dialog').remove());
   }
 }
 for(const dir of [1,-1]){
   await page.reload();
   await page.evaluate(dir=>{
     const b=document.querySelectorAll('section button')[dir===1?0:1];
     b.setAttribute('aria-controls','review');
     const d=document.createElement('dialog');d.id='review';
     d.innerHTML=b.textContent+'<button>Confirmar</button>';
     document.body.appendChild(d);b.onclick=()=>d.showModal();
   },dir);
   assert(!(await run('review','',dir)).ok);
   await page.evaluate(()=>document.querySelector('dialog').insertAdjacentHTML('beforeend','<button>Cancelar</button>'));
   assert((await run('review','',dir)).ok);
   assert((await run('inspect','',dir)).ok);
   assert.equal(await page.title(),'');
 }
 await page.reload();
 console.log('12 idiomas OK, controles deslocados sem relogio');
 console.log('Revisao: janela nas duas direcoes, sem confirmar, sem envio direto OK');
 await page.reload();
 console.log(await page.locator('#acc').innerText());const check=await run('check');console.log(check.summary||check.reason);assert(check.ok);
 const selectInstrument=label=>page.locator('[role=tab]').evaluate((el,text)=>el.innerText=text,label);
 for(const name of ['Ouro','Ouro/Prata (OTC)','S&P 500']){
   await selectInstrument(name+'\nDigital');
   const digital=await run('check');
   assert(digital.ok&&digital.summary.includes('DIGITAL'));
   assert(!(await run('send',check.key)).ok);
   assert((await run('send',digital.key)).ok);
   assert.equal(await page.title(),'u');
   await page.evaluate(()=>document.title='');
   await selectInstrument(name+'\nBinária');
   assert(!(await run('send',digital.key)).ok);
   await selectInstrument(name+'\nCommodities');
   assert(!(await run('check')).ok);
 }
 await selectInstrument('EUR/JPY (OTC)');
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
 await page.reload();
 const before=await run('scene');
 assert(before.up&&before.down);
 await page.evaluate(()=>{document.querySelector('#acc').remove();document.querySelector('section').style.marginLeft='290px'});
 const shifted=await run('scene');
 assert(shifted.up[0]>before.up[0]);
 assert(!(await run('historyState')).ok);
 assert((await run('openHistory')).ok);
 assert(!(await run('historyState')).ok);
 await page.evaluate(()=>document.body.insertAdjacentHTML('beforeend','<aside aria-label="Trading history"><div data-order-id="123456">EUR/JPY</div></aside>'));
 const panel=await run('historyState');
 assert(panel.ok&&panel.summary.includes('1 linhas'));
 assert((await run('openHistory')).ok);
 assert.equal(await page.title(),'h');
 console.log('Scene movement and history verification OK');
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exit(1)});
