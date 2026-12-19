// Root-admin only tag registration/revocation. Body register:
// {action:'register',uid_hex,device_id,label,scopes,file_read_key_hex}
// file_read_key_hex is the per-tag SDM file-read key set on the chip during
// provisioning; it is encrypted before storage and never returned.
import {createClient} from "jsr:@supabase/supabase-js@2";
import {encryptTagKeys,hex} from "../_shared/nfc.ts";
const db=createClient(Deno.env.get('SUPABASE_URL')!,Deno.env.get('SUPABASE_SERVICE_ROLE_KEY')!);
Deno.serve(async(req)=>{
 const {data:{user}}=await db.auth.getUser((req.headers.get('Authorization')??'').replace(/^Bearer /,''));
 if(!user)return Response.json({error:'unauthorized'},{status:401});
 const {data:root}=await db.from('root_admins').select('uid').eq('uid',user.id).maybeSingle();
 const b=await req.json().catch(()=>null);
 if(b?.action==='revoke'){
   const {data:tag}=await db.from('nfc_tags').select('device_id,owner_uid').eq('uid_hex',String(b.uid_hex).toUpperCase()).maybeSingle();
   if(!tag)return Response.json({error:'unknown tag'},{status:400});
   const {data:tagDevice}=await db.from('devices').select('root_admin_access_allowed').eq('device_id',tag.device_id).maybeSingle();
   if(tag.owner_uid!==user.id&&!(root&&tagDevice?.root_admin_access_allowed))
     return Response.json({error:'forbidden'},{status:403});
   const {error}=await db.from('nfc_tags').update({revoked_at:new Date().toISOString()}).eq('uid_hex',String(b.uid_hex).toUpperCase());
   return error?Response.json({error:'failed'},{status:400}):Response.json({revoked:true});
 }
 if(b?.action!=='register'||!/^[0-9A-Fa-f]{14}$/.test(b.uid_hex??'')||
    !/^[0-9A-Fa-f]{32}$/.test(b.file_read_key_hex??'')||!b.device_id)
   return Response.json({error:'bad request'},{status:400});
 const {data:device}=await db.from('devices').select('owner_uid,root_admin_access_allowed').eq('device_id',b.device_id).maybeSingle();
 if(!device)return Response.json({error:'unknown device'},{status:400});
 if(device.owner_uid!==user.id&&!(root&&device.root_admin_access_allowed))
   return Response.json({error:'forbidden'},{status:403});
 const enc=await encryptTagKeys(hex(b.file_read_key_hex));
 const {error}=await db.from('nfc_tags').upsert({uid_hex:b.uid_hex.toUpperCase(),owner_uid:device.owner_uid,
   device_id:b.device_id,label:String(b.label??''),scopes:b.scopes??['admin_settings','kiosk_exit','app_lock'],
   ...enc,revoked_at:null,updated_at:new Date().toISOString()});
 return error?Response.json({error:'failed'},{status:400}):Response.json({registered:true});
});
