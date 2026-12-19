package com.example.realtime.infrastructure.adapter.in.socket;
import com.corundumstudio.socketio.SocketIOClient;
import com.example.realtime.application.port.in.Collaboration;
import com.example.realtime.application.port.out.TokenVerifier;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ClosedSocketTest {
  private SocketIOClient client(Map<String,Object> values) {
    var id=UUID.randomUUID();
    return (SocketIOClient)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{SocketIOClient.class},(proxy,method,args)->{
      if (method.getName().equals("get")) return values.get(args[0]);
      if (method.getName().equals("getSessionId")) return id;
      throw new AssertionError("Unexpected client operation: "+method.getName());
    });
  }
  @Test void packetsQueuedAfterDisconnectCannotRecreatePresenceOrSubscriptions() {
    var socket=new CollaborationSocket();
    var values=new HashMap<String,Object>(); values.put("identityClosed",true);
    // Dependencies and ack are deliberately absent: a closed connection must not invoke any of them.
    assertDoesNotThrow(()->socket.handle("room:join",client(values),Map.of(),null));
  }
  @Test void disconnectDuringAdmissionReleasesThePresenceInsteadOfAcknowledgingIt() {
    var values=new HashMap<String,Object>();
    values.put("identity",new TokenVerifier.Identity("u",Long.MAX_VALUE,"hash",0));
    var leaves=new AtomicInteger(); var socket=new CollaborationSocket();
    socket.tokens=(TokenVerifier)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{TokenVerifier.class},(p,m,a)->{
      if (m.getName().equals("active")) return true;
      throw new AssertionError("Unexpected identity operation");
    });
    socket.collaboration=(Collaboration)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{Collaboration.class},(p,m,a)->{
      if (m.getName().equals("join")) { values.put("identityClosed",true); return Map.of(); }
      if (m.getName().equals("leave")) { leaves.incrementAndGet(); return null; }
      throw new AssertionError("Unexpected collaboration operation");
    });
    var event=Map.of("v",1,"roomId",UUID.randomUUID().toString(),"payload",Map.of());
    assertDoesNotThrow(()->socket.handle("room:join",client(values),event,null));
    assertEquals(1,leaves.get());
  }
}
