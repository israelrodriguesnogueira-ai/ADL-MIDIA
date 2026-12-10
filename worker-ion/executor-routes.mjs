// Homologation only. No physical execution authorization.
const json=(data,status=200)=>Response.json(data,{status});
export async function handleExecutorRoutes(request,env){
 const path=new URL(request.url).pathname;
 if(!path.startsWith('/executor/')) return null;
 const db=env.ION_VIDEOS_DB;
 if(!db) return json({error:'DB_UNAVAILABLE'},503);
 const token=/^Bearer ([a-f0-9]{64})$/.exec(request.headers.get('Authorization')||'')?.[1];
 if(!token) return json({error:'UNAUTHORIZED'},401);
 const hash=Array.from(new Uint8Array(await crypto.subtle.digest('SHA-256',new TextEncoder().encode(token))),b=>b.toString(16).padStart(2,'0')).join('');
 if(!await db.prepare('SELECT id FROM ion_galaxy_device WHERE id=1 AND token_hash=?').bind(hash).first()) return json({error:'UNAUTHORIZED'},401);
 if(request.method==='GET'&&path==='/executor/status'){
 const recent=await db.prepare("SELECT pnl_minor FROM ion_demo_order_results WHERE is_synthetic=0 AND status='CLOSED' ORDER BY closed_at DESC,order_id DESC LIMIT 3").all();
 const active=await db.prepare("SELECT order_id,status FROM ion_demo_order_results WHERE is_synthetic=0 AND status IN ('RESERVED','OPEN','UNCONFIRMED')").all();
 return json({ok:true,physical_execution:false,loss_lock:recent.results.length===3&&recent.results.every(x=>x.pnl_minor<0),active:active.results});
 }
 if(request.method!=='POST') return json({error:'NOT_FOUND'},404);
 let b;try{b=await request.json()}catch{return json({error:'INVALID_JSON'},400)}
 if(!b||typeof b!=='object'||b.account_mode!=='DEMO')return json({error:'NON_DEMO'},403);
 if(path==='/executor/reserve')return json({error:'PHYSICAL_UI_NOT_VALIDATED',can_execute:false},409);
 if(path==='/executor/confirm')return json({error:'PHYSICAL_UI_NOT_VALIDATED',can_execute:false},409);
 if(path==='/executor/close'){
 if(typeof b.order_id!=='string'||!Number.isSafeInteger(b.balance_after_minor)||b.balance_after_minor<0)return json({error:'INVALID_RECEIPT'},400);
 // Closing remains disabled until physical evidence verification is integrated.
 return json({error:'RECEIPT_VERIFIER_NOT_VALIDATED'},409);
 }
 return json({error:'NOT_FOUND'},404);
}
