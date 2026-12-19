package com.example.realtime.application.port.out;

public interface TokenVerifier {
  record Identity(String uid, long expiresAt, String tokenHash, long authenticatedAt) {}

  Identity verify(String token);

  Identity verifySession(String token);

  boolean active(Identity identity);
  /** Retain live authorization state for an authenticated socket; release on disconnect. */
  AutoCloseable watch(Identity identity);
}
