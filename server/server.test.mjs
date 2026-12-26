import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { createRelay } from './server.mjs';

test('OAuth state, encrypted credentials, e-bike type and upload idempotency',async()=>{
  const dir=mkdtempSync(join(tmpdir(),'trailpulse-test-')); let uploads=0;
  const config={publicUrl:'https://relay.example.com',clientId:'123',clientSecret:'secret',appToken:'a'.repeat(64),encryptionKey:'b'.repeat(64),dataDir:dir};
  const mock=async(url,options)=>{
    if(url.endsWith('/oauth/token')) return Response.json({access_token:'test-private-access',refresh_token:'test-private-refresh',expires_at:Math.floor(Date.now()/1000)+3600});
    if(url.endsWith('/uploads')) { uploads++; assert.equal(options.body.get('sport_type'),'EBikeRide'); assert.equal(options.body.get('data_type'),'tcx'); return Response.json({id:42,id_str:'42'}); }
    if(url.endsWith('/uploads/42')) return Response.json({activity_id:987,error:null});
    throw Error(`Unexpected URL ${url}`);
  };
  const server=createRelay(config,mock); await new Promise(r=>server.listen(0,'127.0.0.1',r));
  const base=`http://127.0.0.1:${server.address().port}`, headers={Authorization:`Bearer ${config.appToken}`};
  try {
    assert.equal((await fetch(base+'/status')).status,401);
    const login=await (await fetch(base+'/auth/start',{method:'POST',headers})).json();
    const nonce=new URL(login.url).searchParams.get('state');
    const callback=`${base}/oauth/callback?state=${nonce}&code=ok&scope=activity:write`;
    assert.equal((await fetch(callback)).status,200); assert.equal((await fetch(callback)).status,400);
    assert.ok(!readFileSync(join(dir,'state.enc')).includes(Buffer.from('test-private-access')));
    const id='12345678-1234-1234-1234-123456789abc';
    const request={method:'POST',headers,body:'<TrainingCenterDatabase><Trackpoint></Trackpoint></TrainingCenterDatabase>'};
    const first=await (await fetch(`${base}/uploads/${id}`,request)).json(); assert.equal(first.status,'complete');
    const second=await (await fetch(`${base}/uploads/${id}`,request)).json(); assert.equal(second.activityId,'987'); assert.equal(uploads,1);
  } finally { await new Promise(r=>server.close(r)); rmSync(dir,{recursive:true,force:true}); }
});

test('uncertain upload is never blindly resubmitted',async()=>{
  const dir=mkdtempSync(join(tmpdir(),'trailpulse-test-')); let posts=0;
  const cfg={publicUrl:'https://relay.example.com',clientId:'1',clientSecret:'s',appToken:'c'.repeat(40),encryptionKey:'d'.repeat(64),dataDir:dir};
  const server=createRelay(cfg,async url=>{
    if(url.endsWith('/oauth/token')) return Response.json({access_token:'a',refresh_token:'r',expires_at:9999999999});
    posts++; throw Error('Connection lost after server accepted data');
  });
  await new Promise(r=>server.listen(0,'127.0.0.1',r));
  const base=`http://127.0.0.1:${server.address().port}`,headers={Authorization:`Bearer ${cfg.appToken}`};
  try {
    const login=await (await fetch(base+'/auth/start',{method:'POST',headers})).json(); const state=new URL(login.url).searchParams.get('state');
    await fetch(`${base}/oauth/callback?state=${state}&code=x&scope=activity:write`);
    const url=base+'/uploads/12345678-1234-1234-1234-123456789abc';
    for(let i=0;i<2;i++) { const result=await (await fetch(url,{method:'POST',headers,body:'<TrainingCenterDatabase><Trackpoint></Trackpoint></TrainingCenterDatabase>'})).json(); assert.equal(result.status,'uncertain'); }
    assert.equal(posts,1);
  } finally { await new Promise(r=>server.close(r)); rmSync(dir,{recursive:true,force:true}); }
});
