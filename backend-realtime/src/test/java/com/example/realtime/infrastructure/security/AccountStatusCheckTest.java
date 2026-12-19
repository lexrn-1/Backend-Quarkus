package com.example.realtime.infrastructure.security;
import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
class AccountStatusCheckTest {
  @Test void checksPerUidAreBoundedAndRevocationDistinguishesOldAndFreshLogins() {
    var check=new AccountStatusCheck(); var calls=new AtomicInteger();
    java.util.function.Supplier<AccountStatusCheck.State> read=()->{ calls.incrementAndGet(); return new AccountStatusCheck.State(false,1000); };
    assertTrue(check.active(1000,0,read)); assertFalse(check.active(999,1,read));
    assertTrue(check.active(2000,4999,read)); assertEquals(1,calls.get());
    assertFalse(check.active(2000,5000,()->new AccountStatusCheck.State(true,0)));
    assertFalse(check.active(2000,5001,read));
    assertTrue(check.active(2000,10000,read)); assertEquals(2,calls.get());
  }
  @Test void authFailureNeverReusesAnEarlierSuccess() {
    var check=new AccountStatusCheck();
    assertTrue(check.active(10,0,()->new AccountStatusCheck.State(false,0)));
    assertFalse(check.active(10,5000,()->{ throw new IllegalStateException("offline"); }));
    assertFalse(check.active(10,5001,()->new AccountStatusCheck.State(false,0)));
  }
}
