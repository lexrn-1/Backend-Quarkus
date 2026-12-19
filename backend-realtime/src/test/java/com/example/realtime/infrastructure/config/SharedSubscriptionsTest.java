package com.example.realtime.infrastructure.config;
import org.junit.jupiter.api.Test;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import static org.junit.jupiter.api.Assertions.*;
class SharedSubscriptionsTest {
  @Test void oneHourOfChecksAndSeveralConnectionsShareOneInitialSubscriptionPerDocument() {
    var opened=new AtomicInteger(); var removed=new AtomicInteger();
    Map<String,BiConsumer<String,Throwable>> callbacks=new HashMap<>();
    var streams=new SharedSubscriptions<String,String>((path,callback)->{
      opened.incrementAndGet(); callbacks.put(path,callback); callback.accept("allowed",null);
      return removed::incrementAndGet;
    });
    var first=streams.acquire("users/student"); var second=streams.acquire("users/student");
    var member=streams.acquire("rooms/a/members/student"); assertEquals(2,opened.get());
    for (int tick=0;tick<720;tick++) {
      assertEquals("allowed",first.current()); assertEquals("allowed",second.current()); assertEquals("allowed",member.current());
    }
    assertEquals(2,opened.get());
    callbacks.get("users/student").accept("disabled",null);
    assertEquals("disabled",first.current()); assertEquals("disabled",second.current());
    first.close(); first.close(); assertEquals(0,removed.get());
    second.close(); assertEquals(1,removed.get());
    member.close(); assertEquals(2,removed.get()); assertEquals(0,streams.size());
  }
  @Test void terminalErrorsShutdownAndLateCallbacksNeverServeAnEarlierAllowedState() {
    List<BiConsumer<String,Throwable>> callbacks=new ArrayList<>(); var removed=new AtomicInteger();
    var streams=new SharedSubscriptions<String,String>((path,callback)->{
      callbacks.add(callback); callback.accept("allowed",null); return removed::incrementAndGet;
    });
    var lease=streams.acquire("profile"); assertEquals("allowed",lease.current());
    callbacks.getFirst().accept(null,new IllegalStateException("permission denied"));
    assertThrows(IllegalStateException.class,lease::current);
    callbacks.getFirst().accept("allowed",null);
    assertThrows(IllegalStateException.class,lease::current);
    lease.close(); var fresh=streams.acquire("profile"); assertEquals("allowed",fresh.current());
    callbacks.getFirst().accept("stale",null); assertEquals("allowed",fresh.current());
    streams.close(); fresh.close(); assertEquals(2,removed.get());
    assertThrows(IllegalStateException.class,fresh::current);
    assertThrows(IllegalStateException.class,()->streams.acquire("other"));
  }
  @Test void registrationFailureRejectsAccessAndCanBeDisposed() {
    var streams=new SharedSubscriptions<String,String>((path,callback)->{ throw new IllegalStateException("offline"); });
    var lease=streams.acquire("member"); assertThrows(IllegalStateException.class,lease::current);
    lease.close(); assertEquals(0,streams.size());
  }
}
