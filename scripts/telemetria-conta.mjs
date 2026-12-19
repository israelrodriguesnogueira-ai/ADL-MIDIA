export function corrigir(m,idx){
const line=m.split("\n").find(l=>l.startsWith("export const monitorGalaxyClient = "));
const prefix="export const monitorGalaxyClient = ";
let c=JSON.parse(line.slice(prefix.length).replace(/;$/,""));
const start=c.indexOf("    if mode.upper() not in "),end=c.indexOf("    stake = None",start);
if(start<0||end<start||!c.includes('"account_mode": "DEMO"'))throw Error("unexpected client");
c=c.slice(0,start)+`    account_label = " ".join(mode.upper().split())
    if account_label in {"DEMO", "DEMONSTRAÇÃO", "CONTA DEMO", "CONTA DE PRÁTICA"}:
        account_mode = "DEMO"
    elif account_label in {"REAL", "CONTA REAL"}:
        account_mode = "REAL"
    else:
        account_mode = "UNKNOWN"
`+c.slice(end);
c=c.replace('"account_mode": "DEMO"','"account_mode": account_mode');
if(c.includes("ERROR_NOT_DEMO"))throw Error("legacy gate");
return [m.replace(line,()=>prefix+JSON.stringify(c)+(line.endsWith(";")?";":"")),idx.replace('ERROR_NOT_DEMO: "Conta demo não identificada"','ERROR_NOT_DEMO: "Monitor antigo restringiu a leitura à conta demo"')];
}
