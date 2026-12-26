// POST verify. Secrets: NFC_META_READ_KEY_HEX (system SDM meta key),
// NFC_MASTER_KEY_HEX (encrypts per-tag file-read keys in DB).
// Requires signed-in user JWT; device must belong to user or approved admin.
import {createClient} from "jsr:@supabase/supabase-js@2";
import {aesCbcDecrypt,cmac,decryptTagKeys,hex,toHex} from "../_shared/nfc.ts";
const db=createClient(Deno.env.get('SUPABASE_URL')!,Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!);
const deny=()=>Response.json({error:'rejected'},{status:403});
Deno.serve(async(req)=>{
 if(req.method!=='POST')return deny();
 const auth=req.headers.get('Authorization')??'';
 const {data:{user}}=await db.auth.getUser(auth.replace(/^Bearer /,''));
 if(!user)return deny();
 const b=await req.json().catch(()=>null);
 if(!b||!/^[0-9A-Fa-f]{32}$/.test(b.picc_data??'')||!/^[0-9A-Fa-f]{16}$/.test(b.cmac??'')||
    !/^[0-9A-Fa-f]{64}$/.test(b.nonce??'')||b.enc||!['admin_settings','kiosk_exit','app_lock'].includes(b.scope)||!b.device_id)return deny();
 const {data:device}=await db.from('devices').select('owner_uid').eq('device_id',b.device_id).maybeSingle();
 let allowed=device?.owner_uid===user.id;
 if(!allowed){const {data:a}=await db.from('approved_admins').select('admin_uid').eq('device_id',b.device_id).eq('admin_uid',user.id).gt('expires_at',new Date().toISOString()).maybeSingle();allowed=!!a}
 if(!allowed)return deny();
 const metaHex=Deno.env.get('NFC_META_READ_KEY_HEX')??'';
 if(!/^[0-9a-fA-F]{32}$/.test(metaHex))return Response.json({error:'not configured'},{status:503});
 let plain:Uint8Array;try{plain=await aesCbcDecrypt(hex(metaHex),hex(b.picc_data))}catch{return deny()}
 if(plain[0]!==0xC7)return deny();
 const uid=plain.slice(1,8),counterBytes=plain.slice(8,11);
 const counter=counterBytes[0]|counterBytes[1]<<8|counterBytes[2]<<16;
 const uidHex=toHex(uid);
 const {data:tag}=await db.from('nfc_tags').select('*').eq('uid_hex',uidHex).eq('device_id',b.device_id).is('revoked_at',null).maybeSingle();
 if(!tag||!tag.scopes.includes(b.scope))return deny();
 let fileKey:Uint8Array;try{fileKey=await decryptTagKeys(tag.key_ciphertext,tag.key_iv)}catch{return deny()}
 if(fileKey.length!==16)return deny();
 const sv2=new Uint8Array(16);sv2.set([0x3C,0xC3,0,1,0,0x80]);sv2.set(uid,6);sv2.set(counterBytes,13);
 const session=cmac(fileKey,sv2);
 const full=cmac(session,new Uint8Array(0));
 const expected=Uint8Array.from({length:8},(_,i)=>full[2*i+1]);
 const got=hex(b.cmac);let diff=0;for(let i=0;i<8;i++)diff|=expected[i]^got[i];
 if(diff)return deny();
 const {data:burned}=await db.rpc('nfc_burn_counter',{_uid:uidHex,_device:b.device_id,_counter:counter});
 await db.from('nfc_audit').insert({uid_hex:uidHex,device_id:b.device_id,scope:b.scope,granted:burned===true});
 if(burned!==true)return deny(); // replay / counter not increasing
 const now=Date.now();
 return Response.json({session_id:crypto.randomUUID(),scope:b.scope,issued_at:now,expires_at:now+5*60_000,nonce:b.nonce});
});
