(function checkPractice(command, expected, direction, deadline, centers){
 'use strict';
 const fail=reason=>({ok:false,reason});
 if(window.top!==window)return fail('Sala em quadro secundário');
 if(location.origin!=='https://iqoption.com')return fail('Domínio da sala diferente');
 if(!/^\/traderoom\/?$/.test(location.pathname))return fail('Caminho da sala diferente');
 if(document.hidden)return fail('Página oculta');
 if(!document.hasFocus())return fail('Página visível sem foco no navegador');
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
 // Read the selected instrument once per invocation, including non-FX symbols.
 const product=/\b(BINARIA|BINARY|BINAIRE|BINAR|BINARIO|BINER|DIGITAL|BLITZ|CFD|MARGEM|MARGIN|COMMODITIES|FOREX)\b/g;
 const modesOf=t=>[...new Set((norm(t).match(product)||[]).map(x=>
   /^(BINARIA|BINARY|BINAIRE|BINAR|BINARIO|BINER)$/.test(x)?'BINARY':x))];
 function currentInstrument(){
   const tabs=all('[role=tab][aria-selected=true],[aria-current=true],[role=tab][aria-current=page]').filter(visible);
   const candidates=[];
   for(const tab of tabs){
     const raw=tab.innerText||tab.getAttribute('aria-label')||'';
     const name=norm(raw.split('\n')[0]).replace(/\s*\/\s*/g,'/').replace(/\s+\(OTC\)$/,' (OTC)');
     if(!/^[A-Z0-9][A-Z0-9 .&'()/+_-]{0,79}$/.test(name)||!/[A-Z]/.test(name)||/\.{3}/.test(name))continue;
     if(/^(INICIO|HOME|HISTORICO|PORTFOLIO|OPCOES|OPTIONS|TRADING|CONTA|DEMO|REAL)$/.test(name)||modesOf(name).length)continue;
     const kinds=modesOf(raw);
     if(!kinds.length&&!/^[A-Z]{3}\/[A-Z]{3}(?: \(OTC\))?$/.test(name)&&!tab.matches('[role=tab]'))continue;
     candidates.push({name,kinds});
   }
   return unique(candidates)||{name:'',kinds:[]};
 }
 const current=currentInstrument();
 const controls='button,[role=button],[role=switch],[role=combobox],[aria-haspopup]';
 const enabled=e=>!e.matches(':disabled,[aria-disabled=true]')&&getComputedStyle(e).pointerEvents!=='none';
 const buttons=all(controls).filter(visible);
 // Exact phrases, not positions. A direction is never proof of a preview.
 const locales=[
 ['Acima|Para cima|Alta','Abaixo|Para baixo|Baixa','Abrir confirmação #|Pré-visualizar ordem #|Prévia da ordem #','Confirmar|Confirmar ordem','Cancelar'],
 ['Higher|Up|Call','Lower|Down|Put','Open # confirmation|Preview # order','Confirm|Confirm order','Cancel'],
 ['Arriba|Más alto|Sube|Al alza','Abajo|Más bajo|Baja|A la baja','Abrir confirmación #|Vista previa de orden #','Confirmar','Cancelar'],
 ['Plus haut|Hausse','Plus bas|Baisse','Ouvrir la confirmation #|Aperçu de l’ordre #','Confirmer','Annuler'],
 ['Su|Rialzo|Più alto','Giù|Ribasso|Più basso','Apri conferma #|Anteprima ordine #','Conferma','Annulla'],
 ['Höher|Aufwärts','Niedriger|Abwärts','Bestätigung öffnen #|Vorschau #','Bestätigen','Abbrechen'],
 ['Выше|Вверх','Ниже|Вниз','Открыть подтверждение #','Подтвердить','Отмена'],
 ['Yukarı|Daha yüksek','Aşağı|Daha düşük','# onayını aç','Onayla','İptal'],
 ['Naik|Lebih tinggi','Turun|Lebih rendah','Buka konfirmasi #','Konfirmasi','Batal'],
 ['أعلى|صعود','أسفل|هبوط','فتح تأكيد #','تأكيد','إلغاء'],
 ['上涨|看涨','下跌|看跌','预览#订单','确认','取消'],
 ['上昇|上','下降|下','#注文のプレビュー','確認','キャンセル']
 ].map(row=>row.map(field=>field.split('|').map(norm)));
 const bySide=i=>locales.flatMap(row=>row[i]);
 const rise=bySide(0),fall=bySide(1);
 const clean=t=>norm(t).replace(/[↑↓▲▼↗↘⬆⬇🔺🔻\uFE0F]/gu,' ').trim();
 const dirOf=b=>{
   const a=[b.innerText,b.getAttribute('aria-label'),b.title].map(clean).filter(Boolean);
   if(!a.length)return 0;
   return a.every(x=>rise.includes(x))?1:a.every(x=>fall.includes(x))?-1:0;
 };
 
 // Observation never submits an order. Labels and pixel candidates remain separate evidence.
 if(command==='scene'||command==='historyState'||command==='openHistory'){
   const hist=/^(HISTORICO DE TRADING|HISTORICO DE NEGOCIACOES|TRADING HISTORY|HISTORIAL DE OPERACIONES|HISTORIQUE DE TRADING)$/;
   const name=e=>norm(e.getAttribute('aria-label')||e.title||e.innerText);
   const panels=all('dialog[open],[role=dialog],[role=region],aside,section,[role=tabpanel]').filter(e=>{
     const heading=e.querySelector('h1,h2,h3,[role=heading]');
     return (hist.test(norm(e.getAttribute('aria-label')))||heading&&visible(heading)&&hist.test(label(heading)))&&visible(e);
   });
   const panel=unique(panels);
   if(command==='historyState'){
     if(!panel)return fail('Painel do histórico não verificado');
     const rows=all('tr,[role=row],[data-order-id],[data-position-id]',panel)
       .filter(e=>!e.querySelector('th,[role=columnheader]')&&visible(e));
     const ids=[...new Set(rows.map(e=>e.getAttribute('data-order-id')||e.getAttribute('data-position-id')||'')
       .filter(v=>/^[a-z0-9-]{4,64}$/i.test(v)))];
     return {ok:true,summary:'Histórico visível · '+rows.length+' linhas detectadas · '+ids.length+' identificadores. Sem vínculo confirmado com a ordem.'};
   }
   const overlay=all('dialog[open],[role=dialog],[role=alertdialog],[role=menu],input[type=password]').some(visible);
   if(command==='openHistory'){
     if(panel)return {ok:true};
     if(overlay||panels.length||Date.now()>deadline)return fail('Janela sobreposta ou solicitação vencida');
     const tab=unique(buttons.filter(b=>enabled(b)&&!b.form&&!b.closest('form,a')&&hist.test(name(b))&&hist.test(label(b))));
     if(!tab)return fail('Histórico não identificável. Abra na IQ.');
     return fail('Laboratório');return {ok:true};
   }
   const pos=side=>{
     const b=unique(buttons.filter(b=>dirOf(b)===side&&enabled(b)));
     if(!b)return null;
     const r=b.getBoundingClientRect();
     return [Math.round((r.x+r.width/2)*100/innerWidth),Math.round((r.y+r.height/2)*100/innerHeight)];
   };
   const up=pos(1),down=pos(-1);
   const asset=current.name;
   const state=panel?'Histórico':overlay?'Janela sobreposta':asset||'Sala IQ';
   return {ok:true,up,down,summary:state+' · '+(up&&down?'direções identificadas':'direções não verificadas')};
 }
 // Review is independent of the practice executor. Never select a submit or confirmation action.
 if(command==='review'||command==='inspect'){
   const blocked=reason=>({ok:false,reason,summary:''});
   if(direction!==1&&direction!==-1)return blocked('Direção ausente');
   const dialogs=all('dialog[open],[role=dialog],[role=alertdialog]').filter(visible);
   const index=direction===1?0:1;
   const aliases=bySide(index),opposite=bySide(1-index);
   if(command==='inspect'){
     const modal=unique(dialogs);
     if(!modal)return blocked('Janela da IQ não verificada');
     const copy=modal.cloneNode(true);
     for(const btn of all(controls,copy))btn.remove();
     const phrase=' '+norm(copy.textContent).replace(/[^\p{L}\p{M}]+/gu,' ')+' ';
     const includes=t=>phrase.includes(' '+t+' ');
     const choices=buttons.filter(b=>modal.contains(b)&&enabled(b)).map(label);
     return {ok:aliases.some(includes)&&!opposite.some(includes)&&choices.some(x=>bySide(3).includes(x))&&choices.some(x=>bySide(4).includes(x))};
   }
   if(dialogs.length||all('[role=menu],[aria-expanded=true],input[type=password]').some(visible))
     return blocked('Outra janela aberta');
   const pair=current.name;
   const readField=(key,pattern)=>{
     const input=unique(all('input:not([type=password])').filter(e=>visible(e)&&key.test(norm(e.getAttribute('aria-label')||e.labels?.[0]?.innerText||e.placeholder).replace(/\s*\((?:R?\$|USD|BRL|€)\)$/,''))));
     const value=input?norm(input.value):'';
     return pattern.test(value)?value:'';
   };
   const stake=readField(/^(INVEST|INVESTIMENTO|AMOUNT|VALOR|IMPORTE|INVERSION|MONTANT|IMPORTO|BETRAG|СУММА|TUTAR|JUMLAH|المبلغ|金额|金額)$/, /^(?:(?:R?\$|USD|BRL|€)\s*)?\d{1,6}(?:[.,]\d\d?)?$/);
   const end=readField(/^(HORARIO|EXPIRACAO|VENCIMENTO|EXPIRATION|EXPIRY|EXPIRATION TIME|EXPIRACION|SCADENZA|ABLAUF|ЭКСПИРАЦИЯ)$/, /^(?:[01]?\d|2[0-3]):[0-5]\d(:[0-5]\d)?$/);
   const summary=[pair||'Ativo na IQ',stake||'Valor na IQ',end||'Prazo na IQ'].join(' · ');
   const local=reason=>({ok:false,reason,summary});
   return local('Laboratório');
   // Fields are informational. Only a verified control that opens confirmation may be clicked.
   if(/(ONE CLICK|1 CLICK|UM CLIQUE|1 CLIQUE|UN CLIC|1 CLIC|UN CLICK|EIN KLICK|ОДИН КЛИК|TEK TIK|SATU KLIK|نقرة واحدة|一键交易|ワンクリック)/.test([norm(document.body.innerText),...buttons.map(b=>norm(b.getAttribute('aria-label')))].join(' ').replace(/[-‑–]/g,' ')))return local('Modo de envio ambíguo');
   const matches=buttons.filter(b=>{
     if(!b.matches('button:not([type]),button[type="button"],[role=button]:not(button)')||b.form||!enabled(b)||
       b.closest('form,a,[role=link]')||b.hasAttribute('formaction')||b.hasAttribute('commandfor'))return false;
     const id=b.getAttribute('aria-controls')||b.getAttribute('popovertarget');
     const dialog=id&&document.getElementById(id);
     const linked=dialog&&dialog.matches('dialog:not([open]),[role=dialog][hidden]')&&!visible(dialog);
     if(id&&!linked&&!b.matches('[aria-haspopup="dialog"]'))return false;
     if(!linked&&!b.matches('[aria-haspopup="dialog"]')){
       // The user's IQ configuration governs what the ordinary direction button opens.
       // Require both controls before using the mobile layout fallback.
       if(dirOf(b)!==direction)return false;
       const opposite=unique(buttons.filter(other=>enabled(other)&&dirOf(other)===-direction));
       return !!opposite;
     }
     const name=clean(b.innerText);
     const descriptions=[b.getAttribute('aria-label'),b.title].map(norm).filter(Boolean);
     return locales.some(row=>row[index].some(alias=>{
        const preview=row[2].map(t=>t.replace('#',alias));
        if(descriptions.some(t=>!preview.includes(t)&&t!==alias))return false;
        if(linked&&name===alias){
          const choices=all(controls,dialog).map(label);
          if(choices.some(x=>row[3].includes(x))&&choices.some(x=>row[4].includes(x)))return true;
        }
        return preview.includes(name)||((name===alias||!name)&&descriptions.some(t=>preview.includes(t)));
     }));
   });
   if(matches.length>1)return local('Mais de um botão para a direção escolhida');
   const mobileAction=(element,side)=>{
     if(!visible(element)||!enabled(element)||getComputedStyle(element).cursor!=='pointer')return false;
     if(element.closest('form,a,[role=link],[inert],[aria-disabled=true]')||
        element.hasAttribute('formaction')||element.hasAttribute('commandfor')||
        element.matches('button[type=submit],button[type=reset]'))return false;
     const directionLabels=bySide(side===1?0:1),oppositeLabels=bySide(side===1?1:0);
     if(!directionLabels.includes(clean(element.innerText)))return false;
     if([element.getAttribute('aria-label'),element.title].map(clean).some(value=>oppositeLabels.includes(value)))return false;
     return true;
   };
   let b=unique(matches);
   if(!b){
     const surfaces=all('button,div,span,[role=button]');
     const onSide=side=>surfaces.filter(e=>mobileAction(e,side))
       .filter(e=>!e.parentElement?.closest('button,[role=button]'))
       .filter((e,_,items)=>!items.some(parent=>parent!==e&&parent.contains(e)));
     const up=onSide(1),down=onSide(-1);
     if(up.length>1||down.length>1)return local('Mais de um par Acima/Abaixo na IQ');
     if(up.length===1&&down.length===1){
       const u=up[0].getBoundingClientRect(),d=down[0].getBoundingClientRect();
       const near=Math.abs(u.x-d.x)<=Math.max(u.width,d.width)*1.5&&
         Math.abs(u.y-d.y)<=Math.max(u.height,d.height)*2.5;
       if(near&&u.width>=32&&d.width>=32&&u.height>=18&&d.height>=18)b=direction===1?up[0]:down[0];
     }
   }
   // Use only the current full-frame detection. A pixel alone cannot establish a direction.
   if(Array.isArray(centers)&&centers.length===4){
     const viewport=window.visualViewport;
     const width=viewport?.width||innerWidth;
     const height=viewport?.height||innerHeight;
     const hit=(offset)=>document.elementFromPoint(width*centers[offset]/100,height*centers[offset+1]/100);
     const selected=hit(direction===1?0:2);
     const other=hit(direction===1?2:0);
     if(!selected||!other)return local('Par visual fora da área tocável');
     if(selected===other){
       if(selected.matches('canvas')&&visible(selected)&&enabled(selected)&&
          centers.every(value=>Number.isFinite(value)&&value>0&&value<100)&&
          Math.abs(centers[0]-centers[2])<=4&&centers[0]>65&&centers[2]>65&&
          centers[1]<centers[3]&&Date.now()<=deadline)
         return {ok:false,nativeTap:true,summary,reason:'Par visual na superfície de toque da IQ'};
       return local('Par visual alvo de superfície coberta ou não reconhecida');
     }
     if(b&&!b.contains(selected))return local('Botão e posição visual divergentes');
     if(!b){
       const resolve=(node,side)=>{
         if(node.closest('form,a,[inert],[aria-disabled=true],[role=dialog],dialog'))return null;
         for(let el=node;el&&el!==document.body;el=el.parentElement){
           if(!visible(el)||!enabled(el)||el.matches('button[type=submit],input,[formaction]'))continue;
           const rect=el.getBoundingClientRect();
           if(rect.width>width*.45||rect.height>height*.35)break;
           if(dirOf(el)===side)return el;
         }
         return null;
       };
       const target=resolve(selected,direction);
       const oppositeControl=resolve(other,-direction);
       if(!target||!oppositeControl)return local('Par visual encontrado · rótulos da IQ inacessíveis');
       const surface=target.closest('[aria-haspopup=dialog],[aria-controls],[popovertarget]');
       const id=surface?.getAttribute('aria-controls')||surface?.getAttribute('popovertarget');
       const modal=id&&document.getElementById(id);
       const choices=modal?all(controls,modal).map(label):[];
       const linked=modal?.matches('dialog:not([open]),[role=dialog][hidden]')&&
         choices.some(x=>bySide(3).includes(x))&&choices.some(x=>bySide(4).includes(x));
       if(!surface||!linked||!visible(surface)||!enabled(surface)||surface.contains(other)||
          surface.matches('input,button[type=submit],[formaction]')||surface.form)
         return local('Par visual reconhecido · confirmação da IQ sem vínculo verificável');
       b=surface;
     }
   }
   if(!b)return local('Par Acima/Abaixo ausente na página e na captura');
   if(Date.now()>deadline)return local('Prazo do primeiro toque encerrado');
   if(!document.hasFocus())return local('IQ perdeu o foco antes do primeiro toque');
   return fail('Laboratório');
   return {ok:true,summary};
 }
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
 const practiceFailure=reason=>({ok:false,reason,practice:true});
 const actions=buttons.filter(b=>b.matches('button,[role=button]')&&enabled(b));
 const find=re=>unique(actions.filter(b=>re.test(label(b))));
 if(command==='history'){
   const history=find(/^(HISTORICO DE TRADING|HISTORICO DE NEGOCIACOES|TRADING HISTORY)$/);
   if(!history)return practiceFailure('Abra Histórico de trading na IQ');
   return fail('Laboratório');return {ok:true};
 }
 const up=unique(actions.filter(b=>dirOf(b)===1)),down=unique(actions.filter(b=>dirOf(b)===-1));
 if(!up||!down)return practiceFailure('Botões Acima e Abaixo ausentes ou ambíguos');
 let panel=up.parentElement;
 while(panel&&!panel.contains(down))panel=panel.parentElement;
 const values=(p,re)=>all('input',p).filter(visible).filter(e=>{
   let key=norm(e.getAttribute('aria-label')||e.placeholder||e.labels?.[0]?.innerText);
   return re.test(key)||[e.parentElement,e.parentElement?.parentElement].some(a=>a&&all('input',a).length===1&&
     (a.innerText||'').split('\n').map(norm).some(t=>re.test(t)));
 });
 let invest;
 for(;panel&&panel!==document.body;panel=panel.parentElement){
   invest=unique(values(panel,/^(INVEST|INVESTIMENTO|AMOUNT|VALOR|IMPORTE|INVERSION|MONTANT|IMPORTO|BETRAG|СУММА|TUTAR|JUMLAH|المبلغ|金额|金額)$/));
   if(invest)break;
 }
 if(!invest)return practiceFailure('Valor da entrada não identificável');
 const value=norm(invest.value);
 if(!/^(?:(?:R?\$|USD|BRL|€)\s*)?\d{1,6}(?:[.,]\d{1,2})?$/.test(value)||!/[1-9]/.test(value))return practiceFailure('Confira o valor da entrada');
 const active=current.name;
 if(!active)return practiceFailure('Ativo selecionado não identificável');
 const kinds=current.kinds.length?current.kinds:modesOf(panel.innerText);
 const mode=unique(kinds.length?kinds:modesOf(text));
 if(mode!=='BINARY'&&mode!=='DIGITAL')return practiceFailure('Confira a modalidade Binária ou Digital do ativo selecionado');
 const key=[active,mode,value].join('|');
 if(command==='check')return {ok:true,practice:true,key,summary:active+' · '+mode+' · '+value+' · prazo da IQ'};
 if(command!=='send'||(direction!==1&&direction!==-1)||expected!==key)return practiceFailure('Conta ou parâmetros mudaram');
 const target=direction===1?up:down;
 if(!visible(target)||!enabled(target)||!visible(selector)||!document.hasFocus()||Date.now()>deadline)
    return practiceFailure('Controle indisponível ou sinal vencido');
 return fail('Laboratório');
 return {ok:true,reason:'Clique solicitado. Aceite ainda não confirmado.'};
})
