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
 const up=find(/^(ACIMA|HIGHER)$/),down=find(/^(ABAIXO|LOWER)$/);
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
