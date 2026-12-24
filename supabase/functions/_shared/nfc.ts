// Shared NTAG 424 DNA SUN crypto. Provisioning contract: SDM MAC input
// offset == SDM MAC offset (empty MAC input); session key still binds UID
// and read counter. Encrypted file data (enc) is not accepted.
export const hex=(s:string)=>Uint8Array.from(s.match(/../g)!.map(x=>parseInt(x,16)));
export const toHex=(b:Uint8Array)=>[...b].map(x=>x.toString(16).padStart(2,'0')).join('').toUpperCase();
const gfMul=(a:number,b:number)=>{let r=0;while(b){if(b&1)r^=a;a=((a<<1)^(a&128?27:0))&255;b>>=1}return r};
const sbox=(()=>{const s=new Uint8Array(256);for(let i=0;i<256;i++){let inv=0;if(i){inv=1;for(let e=0;e<254;e++)inv=gfMul(inv,i)}let x=inv;for(let k=1;k<=4;k++)x^=((inv<<k)|(inv>>(8-k)))&255;s[i]=(x^0x63)&255}return s})();
const rcon=[1,2,4,8,16,32,64,128,27,54];
export function aesBlock(key:Uint8Array,input:Uint8Array){
 const w=new Uint8Array(176);w.set(key);
 for(let i=4;i<44;i++){let t=[...w.slice((i-1)*4,i*4)];if(i%4===0){t=[sbox[t[1]]^rcon[i/4-1],sbox[t[2]],sbox[t[3]],sbox[t[0]]]}for(let j=0;j<4;j++)w[i*4+j]=w[(i-4)*4+j]^t[j]}
 let s=Uint8Array.from(input,(v,i)=>v^w[i]);
 for(let round=1;round<=10;round++){
  s=Uint8Array.from(s,v=>sbox[v]);
  const t=new Uint8Array(16);for(let r=0;r<4;r++)for(let c=0;c<4;c++)t[c*4+r]=s[((c+r)%4)*4+r];s=t;
  if(round<10){for(let c=0;c<4;c++){const a=[...s.slice(c*4,c*4+4)];for(let r=0;r<4;r++)s[c*4+r]=gfMul(a[r],2)^gfMul(a[(r+1)%4],3)^a[(r+2)%4]^a[(r+3)%4]}}
  s=Uint8Array.from(s,(v,i)=>v^w[round*16+i]);
 }return s;
}
const xor=(a:Uint8Array,b:Uint8Array)=>Uint8Array.from(a,(v,i)=>v^b[i]);
function dbl(b:Uint8Array){const out=new Uint8Array(16);let carry=0;for(let i=15;i>=0;i--){out[i]=((b[i]<<1)|carry)&255;carry=b[i]>>7}if(carry)out[15]^=0x87;return out}
export function cmac(key:Uint8Array,msg:Uint8Array){
 const L=aesBlock(key,new Uint8Array(16)),K1=dbl(L),K2=dbl(K1);
 const blocks=Math.max(1,Math.ceil(msg.length/16));let x=new Uint8Array(16);
 for(let i=0;i<blocks;i++){let block=msg.slice(i*16,(i+1)*16);
  if(i===blocks-1){if(block.length===16)block=xor(block,K1);else{const p=new Uint8Array(16);p.set(block);p[block.length]=128;block=xor(p,K2)}}
  x=aesBlock(key,xor(x,block));}
 return x;
}
export async function aesCbcDecrypt(key:Uint8Array,data:Uint8Array){
 const keyBuffer=new ArrayBuffer(key.byteLength);new Uint8Array(keyBuffer).set(key);
 const k=await crypto.subtle.importKey('raw',keyBuffer,{name:'AES-CBC'},false,['decrypt']);
 // WebCrypto requires PKCS7; append a block that decrypts to 16x16 padding:
 // encrypt padding block with CBC chaining value = last ciphertext block.
 const pad=aesBlock(key,xor(new Uint8Array(16).fill(16),data.slice(-16)));
 const joined=new Uint8Array(data.length+16);joined.set(data);joined.set(pad,data.length);
 return new Uint8Array(await crypto.subtle.decrypt({name:'AES-CBC',iv:new Uint8Array(16)},k,joined));
}
export async function masterKey(){
 const raw=Deno.env.get('NFC_MASTER_KEY_HEX')??'';
 if(!/^[0-9a-fA-F]{64}$/.test(raw))throw new Error('NFC_MASTER_KEY_HEX missing');
 return crypto.subtle.importKey('raw',hex(raw),{name:'AES-GCM'},false,['encrypt','decrypt']);
}
export async function encryptTagKeys(keys:Uint8Array){
 const iv=crypto.getRandomValues(new Uint8Array(12));
 const keyData=new ArrayBuffer(keys.byteLength);new Uint8Array(keyData).set(keys);
 const ct=new Uint8Array(await crypto.subtle.encrypt({name:'AES-GCM',iv},await masterKey(),keyData));
 return {key_ciphertext:toHex(ct),key_iv:toHex(iv)};
}
export async function decryptTagKeys(ctHex:string,ivHex:string){
 return new Uint8Array(await crypto.subtle.decrypt({name:'AES-GCM',iv:hex(ivHex)},await masterKey(),hex(ctHex)));
}
