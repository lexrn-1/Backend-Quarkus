package com.example.realtime.infrastructure.config;
import org.junit.jupiter.api.Test;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
class FirestoreReadinessTest {
  @Test void repeatedMonitoringDoesNotReadFirestoreOnEveryRequest() {
    class Check extends FirestoreReadiness {
      int reads;
      @Override void probe() { reads++; }
    }
    var check = new Check(); long[] now = {0}; check.nanoClock = () -> now[0];
    for (int i=0;i<60;i++) { now[0]=TimeUnit.SECONDS.toNanos(i); check.check(); }
    assertEquals(1,check.reads);
    now[0]=TimeUnit.SECONDS.toNanos(60); check.check();
    assertEquals(2,check.reads);
  }
}
