package com.example.realtime.infrastructure.security;

import com.example.realtime.application.port.out.TokenVerifier;
import com.example.realtime.infrastructure.config.FirebaseProvider;
import com.example.realtime.infrastructure.config.DocumentSubscriptions;
import com.example.realtime.infrastructure.config.SharedSubscriptions;
import com.google.cloud.firestore.DocumentSnapshot;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
public class FirebaseTokenVerifier implements TokenVerifier {
  @Inject FirebaseProvider firebase;
  @Inject DocumentSubscriptions documents;
  private static final class AccountWatch {
    final AccountStatusCheck status=new AccountStatusCheck(); int references;
  }
  private static final class SessionWatch {
    final SharedSubscriptions<String,DocumentSnapshot>.Lease profile,revoked;
    final AccountWatch account; int references;
    SessionWatch(SharedSubscriptions<String,DocumentSnapshot>.Lease profile,
        SharedSubscriptions<String,DocumentSnapshot>.Lease revoked,AccountWatch account) {
      this.profile=profile; this.revoked=revoked; this.account=account;
    }
  }
  private final Map<Identity,SessionWatch> watching=new HashMap<>();
  private final Map<String,AccountWatch> accounts=new HashMap<>();

  public AutoCloseable watch(Identity identity) {
    SessionWatch watch;
    synchronized (watching) {
      watch=watching.get(identity);
      if (watch==null) {
        var profile=documents.acquire("users/"+identity.uid());
        try {
          var revoked=documents.acquire("revokedTokens/"+identity.tokenHash());
          var account=accounts.computeIfAbsent(identity.uid(),uid->new AccountWatch()); account.references++;
          watch=new SessionWatch(profile,revoked,account); watching.put(identity,watch);
        } catch (RuntimeException e) { profile.close(); throw e; }
      }
      watch.references++;
    }
    var retained=watch; var released=new java.util.concurrent.atomic.AtomicBoolean();
    AutoCloseable close=()->{
      if (!released.compareAndSet(false,true)) return;
      synchronized (watching) {
        if (--retained.references==0) {
          watching.remove(identity,retained); retained.profile.close(); retained.revoked.close();
          if (--retained.account.references==0) accounts.remove(identity.uid(),retained.account);
        }
      }
    };
    try {
      if (!active(identity)) throw new SecurityException("Sesión inválida o no disponible");
      return close;
    } catch (RuntimeException e) { try { close.close(); } catch (Exception ignored) {} throw e; }
  }

  @jakarta.annotation.PreDestroy
  void close() {
    synchronized (watching) {
      for (var watch:watching.values()) { watch.profile.close(); watch.revoked.close(); }
      watching.clear(); accounts.clear();
    }
  }

  public Identity verify(String token) {
    var identity = verifySession(token);
    if (!freshActive(identity)) throw new SecurityException("Sesión inválida o perfil incompleto");
    return identity;
  }

  public Identity verifySession(String token) {
    try {
      if (token == null || token.isBlank() || token.length() > 16384)
        throw new SecurityException("Sesión inválida");
      var verified = firebase.auth().verifyIdToken(token, true);
      var claims = (Map<?, ?>) verified.getClaims().get("firebase");
      if (claims == null
          || !Set.of("password", "google.com")
              .contains(String.valueOf(claims.get("sign_in_provider"))))
        throw new SecurityException("Proveedor no permitido");
      String hash =
          HexFormat.of()
              .formatHex(
                  MessageDigest.getInstance("SHA-256")
                      .digest(token.getBytes(StandardCharsets.UTF_8)));
      if (firebase
          .firestore()
          .collection("revokedTokens")
          .document(hash)
          .get()
          .get(3, TimeUnit.SECONDS)
          .exists()) throw new SecurityException("Sesión cerrada");
      return new Identity(
          verified.getUid(),
          ((Number) verified.getClaims().get("exp")).longValue() * 1000L,
          hash,
          ((Number) verified.getClaims().get("auth_time")).longValue() * 1000L);
    } catch (com.google.firebase.auth.FirebaseAuthException e) {
      var code = e.getAuthErrorCode();
      if (code != null
          && Set.of(
                  com.google.firebase.auth.AuthErrorCode.INVALID_ID_TOKEN,
                  com.google.firebase.auth.AuthErrorCode.EXPIRED_ID_TOKEN,
                  com.google.firebase.auth.AuthErrorCode.REVOKED_ID_TOKEN,
                  com.google.firebase.auth.AuthErrorCode.USER_DISABLED,
                  com.google.firebase.auth.AuthErrorCode.USER_NOT_FOUND)
              .contains(code)) throw new SecurityException("Sesión inválida");
      throw new com.example.realtime.domain.collaboration.CollaborationProblem(
          "DEPENDENCY_UNAVAILABLE", "Identidad no disponible");
    } catch (SecurityException e) {
      throw e;
    } catch (IllegalArgumentException e) {
      throw new SecurityException("Sesión inválida");
    } catch (Exception e) {
      if (e instanceof InterruptedException) Thread.currentThread().interrupt();
      throw new com.example.realtime.domain.collaboration.CollaborationProblem(
          "DEPENDENCY_UNAVAILABLE", "Identidad no disponible");
    }
  }

  public boolean active(Identity identity) {
    if (identity==null || identity.expiresAt()<=System.currentTimeMillis()) return false;
    SessionWatch watch;
    synchronized (watching) { watch=watching.get(identity); }
    if (watch==null) return false;
    try {
      var profile=watch.profile.current();
      if (!profile.exists() || !"COMPLETE".equals(profile.getString("status")) || watch.revoked.current().exists()) return false;
      return watch.account.status.active(identity.authenticatedAt(),System.currentTimeMillis(),()->{
        try {
          var user=firebase.auth().getUser(identity.uid());
          return new AccountStatusCheck.State(user.isDisabled(),user.getTokensValidAfterTimestamp());
        } catch (Exception e) { throw new IllegalStateException("Firebase Auth unavailable",e); }
      });
    } catch (RuntimeException e) { return false; }
  }

  private boolean freshActive(Identity identity) {
    if (identity == null || identity.expiresAt() <= System.currentTimeMillis()) return false;
    try {
      var store = firebase.firestore();
      var profile =
          store.collection("users").document(identity.uid()).get().get(3, TimeUnit.SECONDS);
      var revoked =
          store
              .collection("revokedTokens")
              .document(identity.tokenHash())
              .get()
              .get(3, TimeUnit.SECONDS);
      if (!profile.exists() || !"COMPLETE".equals(profile.getString("status")) || revoked.exists())
        return false;
      var user = firebase.auth().getUser(identity.uid());
      return !user.isDisabled()
          && user.getTokensValidAfterTimestamp() <= identity.authenticatedAt();
    } catch (Exception e) {
      if (e instanceof InterruptedException) Thread.currentThread().interrupt();
      return false;
    }
  }
}
