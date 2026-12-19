// Ajuste de telemetria para o Worker de homologação de 120 minutos.
// Aplicar aos módulos da versão ativa, nunca ao snapshot antigo de dez minutos.
// O código não modifica o cliente Python, o pacote assinado ou o executor.
export function corrigir(m,idx) {
  function unica(texto,antes,depois){
    if(texto.split(antes).length!==2) throw Error("Versão diferente da homologação: "+antes.slice(0,55));
    return texto.replace(antes,()=>depois);
  }
  m=unica(m,'SELECT expires, state, reads, market, updated, stopped','SELECT expires, state, seq, reads, market, updated, stopped');
  m=unica(m,'SELECT id, state, reads, market, updated, expires, stopped','SELECT id, state, seq, reads, market, updated, expires, stopped');
  m=unica(m,'  const market = state === "MONITORING" ? normalizeMarket(payload.market) : null;',`  // Aceita contexto parcial sem contar uma leitura completa nem inferir um sinal.
  const origem = payload.market;
  const parcialSemTempo = (state === "MONITORING" || state === "ERROR_OCR_TIMER")
    && origem && typeof origem === "object" && !Array.isArray(origem)
    && origem.timer_sec == null && origem.asset != null
    ? normalizePartial({asset: origem.asset, account_mode: origem.account_mode ?? "UNKNOWN", timer_sec:null}) : null;
  if (parcialSemTempo) state = "ERROR_OCR_TIMER";
  const market = state === "MONITORING" ? normalizeMarket(payload.market) : null;`);
  m=unica(m,'const partial = state === "ERROR_OCR_TIMER" ? normalizePartial(payload.partial) : null;', 'const partial = state === "ERROR_OCR_TIMER" ? (payload.partial == null ? parcialSemTempo : normalizePartial(payload.partial)) : null;');
  m=unica(m,'if (payload.partial != null && !partial) return json({ erro: "Leitura parcial inválida." }, 400);','if (payload.partial != null && !partial && state === "ERROR_OCR_TIMER") state = "ERROR_OCR_UNCERTAIN";\\n  else if (payload.partial != null && !partial) return json({ erro: "Leitura parcial inválida." }, 400);'.replace('\\n','\n'));
  idx=unica(idx,' · Leituras válidas: " + session.reads',' · Amostras: " + (session.seq ?? 0) + " · Leituras completas: " + session.reads + " · Ordens não verificadas aqui"');
  idx=idx.replaceAll('Leituras válidas: " + status.reads','Amostras: " + (status.seq ?? 0) + " · Leituras completas: " + status.reads');
  idx=unica(idx,'ERROR_OCR_TIMER: "Cronômetro ainda não identificado"','ERROR_OCR_TIMER: "Sem leitura do cronômetro nesta amostra"');
  return [m,idx];
}

if (typeof process!=="undefined" && process.argv[1]) {
  const {pathToFileURL}=await import("node:url");
  if (import.meta.url===pathToFileURL(process.argv[1]).href) {
    const fs=await import("node:fs/promises");
    const root=process.argv[2];
    const out=process.argv[3];
    if(!root || !out) throw Error("Uso: node telemetria-parcial.mjs pasta-worker-ion nova-pasta");
    const files=["monitor-galaxy.mjs","index.mjs"];
    const modules=await Promise.all(files.map(f=>fs.readFile(root+"/"+f,"utf8")));
    if(!modules[0].includes("const duration = 120 * 60_000;")) throw Error("Confira a versão do Worker");
    const result=corrigir(...modules);
    await fs.mkdir(out);
    for(const [i,f] of files.entries())await fs.writeFile(out+"/"+f,result[i],{flag:"wx"});
  }
}
