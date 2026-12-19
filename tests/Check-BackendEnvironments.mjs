import { spawn } from 'node:child_process';
import { mkdtemp, rm, readdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { once } from 'node:events';
import assert from 'node:assert/strict';
import { setTimeout as delay } from 'node:timers/promises';

const fleet = [['stable',38471],['beta',38473],['alpha',38474],['dev',38475]];
const root = await mkdtemp(join(tmpdir(),'channelcast-isolation-'));
const children = [];
const origin = port => 'http://127.0.0.1:' + port;
async function start(name, port) {
  const server = spawn(process.execPath, ['backend/start.mjs'], {
    env: {...process.env, JELLYCAST_BIND_ADDRESS:'127.0.0.1', JELLYCAST_API_PORT:String(port),
      JELLYCAST_DATA_DIRECTORY:join(root,name), JELLYCAST_PROVIDER_ORIGIN:'http://127.0.0.1:32400',
      JELLYCAST_PROVIDER:'plex', JELLYCAST_PLEX_TOKEN:'fixture-'+name,
      JELLYCAST_LAB_KEY:'isolated-'+name, JELLYCAST_ADMIN_KEY_FILE:'',
      JELLYCAST_PROVIDER_TOKEN_FILE:'', JELLYCAST_EXTRA_SOURCES_FILE:'', JELLYCAST_PUBLIC_ORIGIN:''},
    stdio:['ignore','ignore','pipe'],
  });
  children.push(server);
  for (let i=0; i<40; i++) {
    if (server.exitCode !== null) throw new Error(name+' gateway exited instead of binding its test port.');
    if ((await fetch(origin(port)+'/health').catch(()=>null))?.ok) {
      const files = await readdir(join(root,name)).catch(()=>[]);
      if (files.some(file=>file.endsWith('.sqlite'))) return;
    }
    await delay(100);
  }
  throw new Error(name+' gateway failed to initialize.');
}
const admin = (port, key, method='GET', body) => fetch(origin(port)+'/accounts',{
  method,headers:{Authorization:'Bearer '+key,'Content-Type':'application/json'},body:body && JSON.stringify(body)});
try {
  for (const [name,port] of fleet) {
    if (await fetch(origin(port)+'/health',{signal:AbortSignal.timeout(500)}).catch(()=>null))
      throw new Error('An existing listener occupies '+port);
    await start(name,port);
  }
  assert.equal((await admin(38475,'isolated-dev','POST',{name:'dev_only',password:'fixture-password-long'})).status,201);
  for (const [name,port] of fleet) {
    assert.deepEqual((await (await admin(port,'isolated-'+name)).json()).map(row=>row.name),name==='dev'?['dev_only']:[]);
    if (name!=='dev') assert.equal((await admin(port,'isolated-dev')).status,401);
  }
  console.log('Four simultaneous native gateways passed private database, account and administrator-key isolation.');
} finally {
  await Promise.all(children.filter(child=>child.exitCode===null).map(async child=>{
    const closed=once(child,'exit'); child.kill(); await closed;
  }));
  await rm(root,{recursive:true,force:true});
}
