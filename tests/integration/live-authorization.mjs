import assert from 'node:assert/strict';
import {randomUUID} from 'node:crypto';
import {once} from 'node:events';
import {io} from 'socket.io-client';

export async function runLiveAuthorizationChecks({api,auth,firestore,socketPort}) {
  const clients=[];
  const request=(base,path,token,method='GET',body)=>fetch(base+path,{method,
    headers:{...(token?{Authorization:`Bearer ${token}`} : {}),...(body===undefined?{}:{'Content-Type':'application/json'})},
    body:body===undefined?undefined:JSON.stringify(body),signal:AbortSignal.timeout(20000)});
  const docs=`${firestore}/v1/projects/demo-app-meet/databases/(default)/documents`;
  async function account(label) {
    const id=randomUUID().replaceAll('-','').slice(0,12);
    const result=await request(auth,'/identitytoolkit.googleapis.com/v1/accounts:signUp?key=local',null,'POST',
      {email:`live-${id}@example.test`,password:'LiveChecks123!',returnSecureToken:true});
    assert.equal(result.status,200); const user=await result.json();
    assert.equal((await request(api,'/me/complete',user.idToken,'POST',
      {firstName:'Live',lastName:label,username:`l_${id}`,avatar:'avatar-1'})).status,200);
    return user;
  }
  async function connect(user,token=user.idToken) {
    const client=io(`http://127.0.0.1:${socketPort}`,{auth:{token,proofSession:'session-a'},
      transports:['websocket'],extraHeaders:{Origin:'http://localhost:4200'},autoConnect:false,reconnection:false});
    clients.push(client);
    const connected=once(client,'connect',{signal:AbortSignal.timeout(10000)});
    client.connect(); await connected; return client;
  }
  const event=(client,name,id,payload={})=>new Promise((resolve,reject)=>client.timeout(10000)
    .emit(name,{v:1,roomId:id,payload},(error,ack)=>error?reject(error):resolve(ack)));
  async function idleDisconnect(client,change,label) {
    const kicked=once(client,'disconnect',{signal:AbortSignal.timeout(12000)});
    await change(); await kicked;
    assert.equal(client.connected,false,label);
  }
  try {
    const owner=await account('Owner'), guest=await account('Guest');
    const room=await (await request(api,'/rooms',owner.idToken,'POST',{name:'Live authorization'})).json();
    assert.equal((await request(api,`/rooms/${room.id}/join`,guest.idToken,'POST',{})).status,200);
    const first=await connect(owner), second=await connect(owner), remote=await connect(guest);
    for(const client of [first,second,remote]) assert.equal((await event(client,'room:join',room.id)).ok,true);
    first.close();
    assert.equal((await event(second,'media:update',room.id,{micOn:true,camOn:false,screenSharing:false})).ok,true);
    console.log('PASS listeners compartidos: cerrar una conexión no invalida otra del mismo usuario/token');
    await idleDisconnect(remote,async()=>{
      assert.equal((await request(docs,`/rooms/${room.id}/members/${guest.localId}`,'owner','DELETE')).status,200);
    },'Membership removal must invalidate an idle connection');
    console.log('PASS autorización live: eliminar membresía expulsa sin enviar otro evento');
    const kicked=once(second,'disconnect',{signal:AbortSignal.timeout(12000)});
    assert.equal((await request(api,'/session/logout',owner.idToken,'POST',{})).status,204);
    await kicked;
    console.log('PASS autorización live: logout/revokedTokens expulsa una conexión inactiva');

    for(const kind of ['profile','disabled','revoked','deleted']) {
      const user=await account(kind), client=await connect(user);
      await idleDisconnect(client,async()=>{
        if(kind==='profile') {
          const profile=await (await request(docs,`/users/${user.localId}`,'owner')).json();
          profile.fields.status={stringValue:'DELETION_PENDING'};
          assert.equal((await request(docs,`/users/${user.localId}`,'owner','PATCH',{fields:profile.fields})).status,200);
        } else {
          const method=kind==='deleted'?'delete':'update';
          const update={localId:user.localId,...(kind==='disabled'?{disableUser:true}:kind==='revoked'?{validSince:String(Math.floor(Date.now()/1000)+2)}:{})};
          assert.equal((await request(auth,`/identitytoolkit.googleapis.com/v1/accounts:${method}?key=local`,'owner','POST',update)).status,200);
        }
      },kind);
    }
    console.log('PASS autorización live: perfil pendiente, cuenta deshabilitada/borrada y revocación administrativa desconectan sin eventos');
    const expiring=await account('Expiry');
    const parts=expiring.idToken.split('.'); const claims=JSON.parse(Buffer.from(parts[1],'base64url'));
    claims.exp=Math.floor(Date.now()/1000)+4; parts[1]=Buffer.from(JSON.stringify(claims)).toString('base64url');
    const client=await connect(expiring,parts.join('.'));
    await once(client,'disconnect',{signal:AbortSignal.timeout(12000)});
    console.log('PASS autorización live: expiración validada en memoria, sin refrescar documentos Firestore');
  } finally { clients.forEach(client=>client.close()); }
}
