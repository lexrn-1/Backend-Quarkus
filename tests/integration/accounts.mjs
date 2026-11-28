import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';

export async function runAccountChecks({ api, auth, firestore, restartApi }) {
  const suffix = randomUUID().replaceAll('-', '').slice(0, 8);
  const password = 'AccountTests123!';
  const request = (path, token, method='GET', body) => fetch(api+path, {
    method, headers:{ Authorization:`Bearer ${token}`, ...(body === undefined ? {} : {'Content-Type':'application/json'}) },
    body:body===undefined?undefined:JSON.stringify(body), signal:AbortSignal.timeout(20000),
  });
  const documents = `${firestore}/v1/projects/demo-app-meet/databases/(default)/documents`;
  const raw = (path, method='GET', body) => fetch(documents+'/'+path, {
    method, headers:{Authorization:'Bearer owner','Content-Type':'application/json'},
    body:body===undefined?undefined:JSON.stringify(body),
  });
  const draft = name => ({firstName:'Ana',lastName:'Pérez',username:name,avatar:'avatar-1'});
  async function account(n) {
    const email = `account-${suffix}-${n}@example.test`;
    const response = await fetch(`${auth}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=local`, {
      method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({email,password,returnSecureToken:true}),
    });
    assert.equal(response.status,200);
    const user = await response.json();
    assert.equal((await request('/me/complete',user.idToken,'POST',draft(`a_${suffix}_${n}`))).status,200);
    return {...user,email};
  }
  const [a,b,c] = await Promise.all([account(1),account(2),account(3)]);
  const original = await (await request('/me',a.idToken)).json();
  const edited = {...draft(`edited_${suffix}`),firstName:'Updated',avatar:'avatar-3'};
  let response = await request('/me',a.idToken,'PATCH',edited);
  assert.equal(response.status,200); const saved = await response.json();
  assert.equal(saved.firstName,'Updated'); assert.equal(saved.createdAt,original.createdAt);
  assert.equal((await raw(`usernames/a_${suffix}_1`)).status,404);
  assert.equal((await request('/me',a.idToken,'PATCH',{...edited,username:`a_${suffix}_2`})).status,409);
  assert.equal((await (await request('/me',a.idToken)).json()).username,edited.username);
  assert.equal((await request('/me',a.idToken,'PATCH',{...edited,uid:b.localId})).status,400);
  const race = await Promise.all([a,b].map(u => request('/me',u.idToken,'PATCH',draft(`race_${suffix}`))));
  assert.deepEqual(race.map(r=>r.status).sort(),[200,409]);
  // Restore a deterministic username for deletion and verify case-only renaming.
  assert.equal((await request('/me',a.idToken,'PATCH',draft(`EDITED_${suffix}`))).status,200);
  assert.equal((await request('/me/email/check',a.idToken,'POST',{email:b.email})).status,409);
  assert.equal((await request('/me/email/check',a.idToken,'POST',{email:`new-${suffix}@example.test`})).status,204);
  assert.equal((await request('/me',a.idToken,'PATCH',{...edited,email:b.email})).status,400);
  const synced = await request('/me/email/sync',a.idToken,'POST',{});
  assert.equal(synced.status,200); assert.equal((await synced.json()).email,a.email);
  console.log('PASS US-04: persistencia, createdAt estable, reserva/liberación atómica, carrera de username, colisiones y uid/email no editables por PATCH');

  const own = await (await request('/rooms',a.idToken,'POST',{name:'Account owned'})).json();
  const foreign = await (await request('/rooms',b.idToken,'POST',{name:'Account foreign'})).json();
  assert.equal((await request(`/rooms/${foreign.id}/join`,a.idToken,'POST',{})).status,200);
  const messageFields = uid => ({ sender:{mapValue:{fields:{uid:{stringValue:uid},displayName:{stringValue:'Author'},avatar:{stringValue:'avatar-1'}}}},
    text:{stringValue:'cleanup'},createdAt:{timestampValue:new Date().toISOString()} });
  const writes = Array.from({length:201},(_,n)=>({ update:{name:`projects/demo-app-meet/databases/(default)/documents/rooms/${own.id}/messages/m${n}`,fields:messageFields(a.localId)} }));
  writes.push(...[a,b].map((u,n)=>({update:{name:`projects/demo-app-meet/databases/(default)/documents/rooms/${foreign.id}/messages/m${n}`,fields:messageFields(u.localId)}})));
  const seeded = await fetch(documents+':commit',{method:'POST',headers:{Authorization:'Bearer owner','Content-Type':'application/json'},body:JSON.stringify({writes})});
  assert.equal(seeded.status,200);
  response = await request('/me',a.idToken,'DELETE'); assert.equal(response.status,202);
  assert.equal((await (await raw(`users/${a.localId}`)).json()).fields.status.stringValue,'DELETION_PENDING');
  assert.ok([401,403].includes((await request('/rooms',a.idToken,'POST',{name:'must not create'})).status));
  await restartApi(async () => {
    // Simulate a crash with a persisted expired lease, not a clean in-memory retry.
    const job = await (await raw(`accountDeletionJobs/${a.localId}`)).json();
    assert.ok(job.fields);
    job.fields.status={stringValue:'RUNNING'};
    job.fields.leaseUntil={timestampValue:'2000-01-01T00:00:00Z'};
    assert.equal((await raw(`accountDeletionJobs/${a.localId}`,'PATCH',{fields:job.fields})).status,200);
  });
  let removed = false;
  for(let n=0;n<160;n++) {
    if((await raw(`users/${a.localId}`)).status===404) { removed=true; break; }
    await delay(1000);
  }
  assert.ok(removed,'Durable account cleanup must complete');
  for(const path of [`rooms/${own.id}`,`rooms/${own.id}/messages/m0`,`rooms/${own.id}/messages/m200`,
    `rooms/${own.id}/members/${a.localId}`,`rooms/${foreign.id}/members/${a.localId}`,`rooms/${foreign.id}/messages/m0`,
    `accountDeletionJobs/${a.localId}`,`usernames/edited_${suffix}`]) assert.equal((await raw(path)).status,404,path);
  assert.equal((await raw(`rooms/${foreign.id}`)).status,200);
  assert.equal((await raw(`rooms/${foreign.id}/messages/m1`)).status,200);
  const lookup = await fetch(`${auth}/identitytoolkit.googleapis.com/v1/accounts:lookup?key=local`,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({idToken:a.idToken})});
  assert.equal(lookup.status,400);
  assert.equal((await request('/me',c.idToken,'PATCH',draft(`edited_${suffix}`))).status,200);
  console.log('PASS US-05: bloqueo inmediato, recuperación tras reinicio/lease vencida, >200 mensajes, salas propias borradas, mensajes/membresías ajenos limpiados, Auth y username liberados');
}
