package com.example.realtime.infrastructure.security;
import java.util.function.Supplier;

/** Firebase Auth metadata (not Firestore), shared per uid with a bounded five-second window. */
final class AccountStatusCheck {
  record State(boolean disabled,long validAfter) {}
  private State state;
  private long checkedAt;
  synchronized boolean active(long authenticatedAt,long now,Supplier<State> read) {
    if (state==null || now<checkedAt || now-checkedAt>=5000) {
      state=new State(true,Long.MAX_VALUE); checkedAt=now;
      try { state=read.get(); } catch (RuntimeException ignored) { /* fail closed */ }
    }
    return !state.disabled() && state.validAfter()<=authenticatedAt;
  }
}
