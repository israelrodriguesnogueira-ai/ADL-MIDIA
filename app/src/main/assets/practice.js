(function checkPractice(command, expected, direction, deadline){
 'use strict';
 const fail=reason=>({ok:false,reason});
 if(window.top!==window || location.origin!=='https://iqoption.com' ||
    !/^\/traderoom\/?$/.test(location.pathname)||document.hidden||!document.hasFocus())
    return fail('Sala oficial fora de foco');
 const norm=t=>(t||'').normalize('NFD').replace(/[\u0300-\u036f]/g,'').replace(/\s+/g,' ').trim().toUpperCase();
 const label=e=>norm(e.innerText||e.getAttribute('aria-label')||e.title);
 function visible(e){
   let r=e.getBoundingClientRect();
   if(!r.width||!r.height||r.left<0||r.top<0||r.right>innerWidth+1||r.bottom>innerHeight+1)return false;
   for(let a=e;a;a=a.parentElement){
     let s=getComputedStyle(a);
     if(s.visibility!=='visible'||+s.opacity<.7||a.hidden||a.inert||a.getAttribute('aria-hidden')==='true')return false;
   }
   return e.contains(document.elementFromPoint(r.left+r.width/2,r.top+r.height/2));
 }
 const all=(q,root=document)=>Array.from(root.querySelectorAll(q));
 const unique=a=>a.length===1?a[0]:null;
 const controls='button,[role=button],[role=switch],[role=combobox],[aria-haspopup]';
 const enabled=e=>!e.matches(':disabled,[aria-disabled=true]')&&getComputedStyle(e).pointerEvents!=='none';
 const buttons=all(controls).filter(visible);
 const text=norm(document.body.innerText);
 // Review is independent of the practice executor. Never select a submit or confirmation action.
 if(command==='review'||command==='inspect'){
   const blocked=reason=>({ok:false,reason,summary:''});
   if(direction!==1&&direction!==-1)return blocked('Direção ausente');
   const dialogs=all('dialog[open],[role=dialog],[role=alertdialog]').filter(visible);
   const aliases=direction===1?['ACIMA','HIGHER','UP','CALL']:['ABAIXO','LOWER','DOWN','PUT'];
   const side=aliases[0];
   if(command==='inspect'){
     const modal=unique(dialogs);
     if(!modal)return blocked('Janela da IQ não verificada');
     const copy=modal.cloneNode(true);
     for(const btn of all(controls,copy))btn.remove();
     const words=norm(copy.textContent).split(/[^A-Z]+/);
     const choices=buttons.filter(b=>modal.contains(b)&&enabled(b)).map(label);
     const present=words.some(t=>aliases.includes(t))&&!words.some(t=>['ACIMA','ABAIXO','HIGHER','LOWER','UP','DOWN','CALL','PUT'].includes(t)&&!aliases.includes(t));
     return {ok:present&&choices.some(x=>/^(CONFIRMAR|CONFIRM|CONFIRMAR ORDEM|CONFIRM ORDER)$/.test(x))
       &&choices.some(x=>/^(CANCELAR|CANCEL)$/.test(x))};
   }
   if(dialogs.length||all('[role=menu],[aria-expanded=true],input[type=password]').some(visible))
     return blocked('Outra janela aberta');
   const pair=unique(all('[role=tab][aria-selected=true],[aria-current=true],[role=tab][aria-current=page]').filter(visible)
     .map(e=>norm((e.innerText||'').split('\n')[0])).filter(x=>/^[A-Z]{3}\s*\/\s*[A-Z]{3}(?:\s*\(OTC\))?$/.test(x)));
   const readField=(key,pattern)=>{
     const input=unique(all('input:not([type=password])').filter(e=>visible(e)&&key.test(norm(e.getAttribute('aria-label')||e.labels?.[0]?.innerText||e.placeholder))));
     const value=input?norm(input.value):'';
     return pattern.test(value)?value:'';
   };
   const stake=readField(/^(INVEST|INVESTIMENTO|AMOUNT|VALOR)$/, /^(?:(?:R?\$|USD|BRL|€)\s*)?\d{1,6}(?:[.,]\d\d?)?$/);
   const end=readField(/^(EXPIRACAO|VENCIMENTO|EXPIRATION|EXPIRY|EXPIRATION TIME)$/, /^(?:[01]?\d|2[0-3]):[0-5]\d(:[0-5]\d)?$/);
   const summary=[pair||'Ativo na IQ',stake||'Valor na IQ',end||'Prazo na IQ'].join(' · ');
   const local=reason=>({ok:false,reason,summary});
   if(!pair||!stake||!/[1-9]/.test(stake)||!end)return local('Confira os campos na IQ');
   if(/(ONE CLICK|1 CLICK|UM CLIQUE|1 CLIQUE)/.test([text,...buttons.map(b=>norm(b.getAttribute('aria-label')))].join(' ').replace(/[-‑–]/g,' ')))return local('Modo de envio ambíguo');
   const matches=buttons.filter(b=>{
     if(!b.matches('button[type="button"][aria-haspopup="dialog"]')||b.form||!enabled(b)||
       b.closest('form,a,[role=link]')||b.hasAttribute('formaction')||b.hasAttribute('commandfor'))return false;
     const name=norm(b.innerText);
     const preview=['PRE-VISUALIZAR ORDEM '+side,'PREVIA DA ORDEM '+side,'ABRIR CONFIRMACAO '+side,
       ...aliases.slice(1).flatMap(en=>['PREVIEW '+en+' ORDER','OPEN '+en+' CONFIRMATION'])];
     const descriptions=[b.getAttribute('aria-label'),b.title].map(norm).filter(Boolean);
     if(descriptions.some(t=>!preview.includes(t)&&!aliases.includes(t)))return false;
     return preview.includes(name)||(aliases.includes(name)&&descriptions.some(t=>preview.includes(t)));
   });
   const b=unique(matches);
   if(!b||Date.now()>deadline||!document.hasFocus())return local('Abertura de confirmação não verificada');
   b.click();
   return {ok:true,summary};
 }
 const real=/\b(CONTA REAL|REAL ACCOUNT|REAL BALANCE|SALDO REAL|LIVE ACCOUNT|CONTA DE TORNEIO|TOURNAMENT ACCOUNT)\b/;
 if(real.test(text)||buttons.some(b=>real.test(label(b))))return fail('Conta real, torneio ou seletor de conta visível');
 if(all('dialog[open],[role=dialog],[role=menu],[aria-expanded=true],input[type=password]').some(visible))return fail('Feche menus ou janelas da IQ');
 // Check explicit current mode on the rendered selector, never the amount, color or user's name.
 const modes=e=>['data-current-account-type','data-active-balance-type','data-active-account-type','data-current-balance-type']
    .map(k=>norm(e.getAttribute(k))).filter(Boolean);
 const practiceMode=v=>v==='PRACTICE'||v==='DEMO';
 if(buttons.some(e=>modes(e).some(v=>!practiceMode(v))||real.test(norm(e.getAttribute('aria-label')))||real.test(norm(e.title))))
    return fail('Modo ativo incompatível ou conflitante');
 const demo=/^(CONTA DE PRATICA|CONTA DE DEMONSTRACAO|CONTA DEMO|PRACTICE ACCOUNT|DEMO ACCOUNT|PRACTICE BALANCE|SALDO DE PRATICA)$/;
 const selector=unique(buttons.filter(e=>{
   if(e.closest('[role=option],[role=menuitem],li,[role=listbox]'))return false;
   const lines=(e.innerText||'').split(/\n+/).map(norm).filter(Boolean);
   const description=norm(e.getAttribute('aria-label')||e.title);
   const tag=modes(e).some(practiceMode)||lines.some(l=>demo.test(l))||demo.test(description);
   return tag && (modes(e).length>0||e.hasAttribute('aria-haspopup')||e.matches('[aria-pressed=true],[aria-selected=true]')||e.closest('header,[role=banner]')) &&
    !real.test(description)&&!e.matches('[aria-selected=false],[aria-pressed=false]');
 }));
 if(!selector)return fail('Tipo de conta ativa não identificável na página');
 const actions=buttons.filter(b=>b.matches('button,[role=button]')&&enabled(b));
 const find=re=>unique(actions.filter(b=>re.test(label(b))));
 if(command==='history'){
   const history=find(/^(HISTORICO DE TRADING|HISTORICO DE NEGOCIACOES|TRADING HISTORY)$/);
   if(!history)return fail('Abra Histórico de trading na IQ');
   history.click();return {ok:true};
 }
 const up=find(/^(ACIMA|HIGHER|UP|CALL)$/),down=find(/^(ABAIXO|LOWER|DOWN|PUT)$/);
 if(!up||!down)return fail('Botões Acima e Abaixo ausentes ou ambíguos');
 let panel=up.parentElement;
 while(panel&&!panel.contains(down))panel=panel.parentElement;
 const values=(p,re)=>all('input',p).filter(visible).filter(e=>{
   let key=norm(e.getAttribute('aria-label')||e.placeholder||e.labels?.[0]?.innerText);
   return re.test(key)||[e.parentElement,e.parentElement?.parentElement].some(a=>a&&all('input',a).length===1&&
     (a.innerText||'').split('\n').map(norm).some(t=>re.test(t)));
 });
 let invest;
 for(;panel&&panel!==document.body;panel=panel.parentElement){
   invest=unique(values(panel,/^(INVEST|INVESTIMENTO|AMOUNT|VALOR)$/));
   if(invest)break;
 }
 if(!invest)return fail('Valor da entrada não identificável');
 const value=norm(invest.value);
 if(!/^(?:(?:R?\$|USD|BRL|€)\s*)?\d{1,6}(?:[.,]\d{1,2})?$/.test(value)||!/[1-9]/.test(value))return fail('Confira o valor da entrada');
 const active=unique(all('[role=tab][aria-selected=true],[aria-current=true],[role=tab][aria-current=page]').filter(visible)
   .map(e=>norm((e.innerText||'').split('\n')[0])).filter(x=>/^[A-Z]{3}\s*\/\s*[A-Z]{3}(?:\s*\(OTC\))?$/.test(x)));
 if(!active)return fail('Par de moedas ativo não identificável');
 if(!/\b(BINARIA|BINARY)\b/.test(text))return fail('Modalidade binária não identificada');
 const key=[active,value].join('|');
 if(command==='check')return {ok:true,key,summary:active+' · '+value+' · prazo da IQ'};
 if(command!=='send'||(direction!==1&&direction!==-1)||expected!==key)return fail('Conta ou parâmetros mudaram');
 const target=direction===1?up:down;
 if(!visible(target)||!enabled(target)||!visible(selector)||!document.hasFocus()||Date.now()>deadline)
    return fail('Controle indisponível ou sinal vencido');
 target.click();
 return {ok:true,reason:'Clique solicitado. Aceite ainda não confirmado.'};
})
