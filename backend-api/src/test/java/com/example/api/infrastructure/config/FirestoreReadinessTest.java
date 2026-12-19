package com.example.api.infrastructure.config;
import org.junit.jupiter.api.Test;
import org.eclipse.microprofile.health.HealthCheckResponse;
import java.util.concurrent.TimeUnit;
import static org.junit.jupiter.api.Assertions.*;
class FirestoreReadinessTest {
  @Test void frequentHealthyProbesShareAReadButFailureCanRecoverQuickly() {
    class Check extends FirestoreReadiness {
      int reads; boolean failing;
      @Override void probe() throws Exception { reads++; if (failing) throw new Exception("down"); }
    }
    var check = new Check(); long[] now = {0}; check.nanoClock = () -> now[0];
    for (int i=0;i<60;i++) { now[0]=TimeUnit.SECONDS.toNanos(i); assertEquals(HealthCheckResponse.Status.UP,check.check().getStatus()); }
    assertEquals(1,check.reads);
    now[0]=TimeUnit.SECONDS.toNanos(60); check.failing=true;
    assertEquals(HealthCheckResponse.Status.DOWN,check.check().getStatus());
    assertEquals(2,check.reads);
    check.failing=false; now[0]=TimeUnit.SECONDS.toNanos(65);
    assertEquals(HealthCheckResponse.Status.UP,check.check().getStatus());
    assertEquals(3,check.reads);
  }
}
