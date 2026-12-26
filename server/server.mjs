import http from 'node:http';
import { randomBytes, timingSafeEqual, createCipheriv, createDecipheriv, createHash } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync, renameSync, existsSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

export function createRelay(config, fetcher=fetch) {
  if (!/^https:\/\//.test(config.publicUrl)) throw Error('PUBLIC_URL must use HTTPS');
  if (!/^[a-f0-9]{64}$/i.test(config.encryptionKey)) throw Error('ENCRYPTION_KEY must be 64 hex characters');
  if (!config.appToken || config.appToken.length<32) throw Error('APP_TOKEN needs at least 32 random characters');
  if (!config.clientId || !config.clientSecret) throw Error('Register a Strava app and configure its credentials');
  const key=Buffer.from(config.encryptionKey,'hex');
  mkdirSync(config.dataDir,{recursive:true,mode:0o700});
  const path=resolve(config.dataDir,'state.enc');
  let state={tokens:null,oauth:{},jobs:{}};
  if(existsSync(path)) {
    const b=readFileSync(path), d=createDecipheriv('aes-256-gcm',key,b.subarray(0,12)); d.setAuthTag(b.subarray(12,28));
    state=JSON.parse(Buffer.concat([d.update(b.subarray(28)),d.final()]).toString());
  }
  const persist=()=>{
    const iv=randomBytes(12), c=createCipheriv('aes-256-gcm',key,iv);
    const data=Buffer.concat([c.update(JSON.stringify(state)),c.final()]);
    writeFileSync(path+'.tmp',Buffer.concat([iv,c.getAuthTag(),data]),{mode:0o600,flush:true}); renameSync(path+'.tmp',path);
  };
  // A crash during POST may have created an activity. Never blindly retry an uncertain upload.
  for(const job of Object.values(state.jobs)) if(job.status==='submitting') { job.status='uncertain'; job.message='Upload interrupted. Check Strava before creating another upload.'; }
  persist();
  const locks=new Set(); let refreshing=null;
  const request=async(url,options={})=>{
    const response=await fetcher(url,{...options,signal:AbortSignal.timeout(45000)});
    const text=await response.text(); let json; try { json=JSON.parse(text); } catch { throw Error(`Strava returned HTTP ${response.status}`); }
    if(!response.ok) { const error=Error(`Strava HTTP ${response.status}: ${json.message??'request failed'}`); error.status=response.status; throw error; }
    return json;
  };
  const accessToken=async()=>{
    if(!state.tokens) throw Error('Connect your Strava account first.');
    if(state.tokens.expires_at*1000>Date.now()+60000) return state.tokens.access_token;
    if(!refreshing) refreshing=(async()=>{
      const tokens=await request('https://www.strava.com/oauth/token',{method:'POST',body:new URLSearchParams({client_id:config.clientId,client_secret:config.clientSecret,grant_type:'refresh_token',refresh_token:state.tokens.refresh_token})});
      state.tokens=tokens; persist(); return tokens.access_token;
    })().finally(()=>{ refreshing=null; });
    return refreshing;
  };
  const runUpload=async(id)=>{
    if(locks.has(id)) return; locks.add(id);
    const job=state.jobs[id];
    try {
      const token=await accessToken();
      if(job.status==='queued') {
        job.status='submitting'; job.message='Sending recording to Strava'; persist();
        const form=new FormData(); form.set('file',new Blob([job.tcx],{type:'application/xml'}),`${id}.tcx`);
        form.set('data_type','tcx'); form.set('sport_type','EBikeRide'); form.set('external_id',`trailpulse-${id}.tcx`);
        form.set('name','E-bike ride'); form.set('trainer','false'); form.set('commute','false');
        const uploaded=await request('https://www.strava.com/api/v3/uploads',{method:'POST',headers:{Authorization:`Bearer ${token}`},body:form});
        job.uploadId=uploaded.id_str??String(uploaded.id); job.status='processing'; job.message='Strava is processing the ride'; delete job.tcx; persist();
      }
      if(job.status==='processing') {
        const result=await request(`https://www.strava.com/api/v3/uploads/${job.uploadId}`,{headers:{Authorization:`Bearer ${token}`}});
        if(result.error) { job.status='error'; job.message=String(result.error); }
        else if(result.activity_id) { job.status='complete'; job.activityId=String(result.activity_id); job.message=`Uploaded as an e-bike ride. Activity ${job.activityId}`; }
        persist();
      }
    } catch(error) {
      if(job.status==='submitting') {
        job.status=error.status ? 'error':'uncertain'; job.message=error.status ? error.message:'Upload result is uncertain. Check Strava before retrying.';
      } else job.message=error.message;
      persist();
    } finally { locks.delete(id); }
  };
  const respond=(res,code,value)=>{ res.writeHead(code,{'Content-Type':'application/json','Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}); res.end(JSON.stringify(value)); };
  const body=async req=>{ let size=0; const chunks=[]; for await(const chunk of req) { size+=chunk.length; if(size>20*1024*1024) throw Error('Recording exceeds 20 MB'); chunks.push(chunk); } return Buffer.concat(chunks).toString(); };
  const authorized=req=>{ const actual=Buffer.from(req.headers.authorization??''), expected=Buffer.from(`Bearer ${config.appToken}`); return actual.length===expected.length && timingSafeEqual(actual,expected); };
  const server=http.createServer(async(req,res)=>{
    try {
      const url=new URL(req.url,'http://localhost');
      if(url.pathname==='/oauth/callback' && req.method==='GET') {
        const nonce=url.searchParams.get('state'); const expires=state.oauth[nonce]; delete state.oauth[nonce]; persist();
        if(!expires || expires<Date.now()) return respond(res,400,{message:'Authorization expired or already used. Start again in the phone app.'});
        if(url.searchParams.has('error')) return respond(res,400,{message:'Strava authorization was declined.'});
        const scopes=(url.searchParams.get('scope')??'').split(',');
        if(!scopes.includes('activity:write')) return respond(res,400,{message:'Activity upload permission was not granted.'});
        const code=url.searchParams.get('code'); if(!code) return respond(res,400,{message:'Missing authorization code'});
        state.tokens=await request('https://www.strava.com/oauth/token',{method:'POST',body:new URLSearchParams({client_id:config.clientId,client_secret:config.clientSecret,code,grant_type:'authorization_code'})}); persist();
        return respond(res,200,{message:'Strava connected. Return to TrailPulse and choose a saved ride to upload.'});
      }
      if(!authorized(req)) return respond(res,401,{message:'Invalid relay API token'});
      if(url.pathname==='/auth/start' && req.method==='POST') {
        const nonce=randomBytes(32).toString('hex'); const now=Date.now();
        state.oauth=Object.fromEntries(Object.entries(state.oauth).filter(([,expiry])=>expiry>now)); state.oauth[nonce]=now+600000; persist();
        const params=new URLSearchParams({client_id:config.clientId,redirect_uri:config.publicUrl.replace(/\/$/,'')+'/oauth/callback',response_type:'code',approval_prompt:'auto',scope:'activity:write',state:nonce});
        return respond(res,200,{url:`https://www.strava.com/oauth/mobile/authorize?${params}`});
      }
      if(url.pathname==='/status' && req.method==='GET') return respond(res,200,{connected:!!state.tokens});
      const match=/^\/uploads\/([a-f0-9-]{36})$/.exec(url.pathname);
      if(match && ['GET','POST'].includes(req.method)) {
        const id=match[1];
        if(req.method==='POST') {
          if(!state.tokens) return respond(res,409,{message:'Connect Strava first in Settings.'});
          const tcx=await body(req); if(!tcx.includes('<TrainingCenterDatabase') || !tcx.includes('<Trackpoint>')) return respond(res,400,{message:'Expected a TCX recording with GPS trackpoints'});
          const hash=createHash('sha256').update(tcx).digest('hex');
          if(!state.jobs[id]) { state.jobs[id]={status:'queued',message:'Upload queued',hash,tcx}; persist(); }
          // Same ride always refers to the existing upload, including if delayed HR changed its export.
        }
        const job=state.jobs[id]; if(!job) return respond(res,404,{message:'Upload not found'});
        if(['queued','processing'].includes(job.status)) await runUpload(id);
        return respond(res,200,{status:job.status,message:job.message,activityId:job.activityId,done:['complete','error','uncertain'].includes(job.status)});
      }
      respond(res,404,{message:'Not found'});
    } catch(error) { respond(res,400,{message:error.message}); }
  });
  return server;
}

if(process.argv[1] && resolve(process.argv[1])===fileURLToPath(import.meta.url)) {
  const server=createRelay({publicUrl:process.env.PUBLIC_URL,clientId:process.env.STRAVA_CLIENT_ID,clientSecret:process.env.STRAVA_CLIENT_SECRET,appToken:process.env.APP_TOKEN,encryptionKey:process.env.ENCRYPTION_KEY,dataDir:process.env.DATA_DIR??'./data'});
  server.listen(Number(process.env.PORT??8787),process.env.HOST??'127.0.0.1',()=>process.stdout.write('TrailPulse Strava relay listening\n'));
}
