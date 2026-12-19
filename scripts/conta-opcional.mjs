export function corrigir(m,idx){
const line=m.split("\n").find(l=>l.startsWith("export const monitorGalaxyClient = "));
const prefix="export const monitorGalaxyClient = ";
let c=JSON.parse(line.slice(prefix.length).replace(/;$/,""));
function change(a,b){if(c.split(a).length!==2)throw Error("versão inesperada");c=c.replace(a,b)}
change('FIELDS = ("asset", "timer", "account_mode")','FIELDS = ("asset", "timer")');
change("(set(FIELDS) | {'stake'})","(set(FIELDS) | {'stake', 'account_mode'})");
change('Informe os recortes asset, timer e account_mode.', 'Informe os recortes asset e timer.');
change(`    try:
        mode, m = recognize(image, size, regions["account_mode"])
    except ValueError as error:
        raise ScreenError("ERROR_OCR_MODE") from error`,`    mode = ""
    if "account_mode" in regions:
        try:
            label, score = recognize(image, size, regions["account_mode"])
            if score >= 0.85:
                mode = label
        except (ValueError, OSError, subprocess.SubprocessError):
            pass`);
change('"confidence": min(a, t, m)', '"confidence": min(a, t)');
return [m.replace(line,()=>prefix+JSON.stringify(c)+(line.endsWith(";")?";":"")),idx];
}
