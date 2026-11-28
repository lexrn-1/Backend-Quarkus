package com.example.api.infrastructure.security;
import com.example.api.application.port.out.AccountIdentity;
import com.example.api.domain.exception.*;
import com.example.api.infrastructure.config.FirebaseProvider;
import com.google.firebase.auth.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
@ApplicationScoped
public class FirebaseAccountIdentity implements AccountIdentity {
  @Inject FirebaseProvider firebase;
  public String currentEmail(String uid) {
    try { return firebase.auth().getUser(uid).getEmail(); }
    catch (FirebaseAuthException e) { throw new DependencyUnavailableException(e); }
  }
  public void checkEmail(String uid, String email) {
    try {
      if (!uid.equals(firebase.auth().getUserByEmail(email).getUid()))
        throw new IdentityException(IdentityException.Kind.EMAIL_TAKEN, "Ese correo ya está en uso");
    } catch (FirebaseAuthException e) {
      if (e.getAuthErrorCode() != AuthErrorCode.USER_NOT_FOUND) throw new DependencyUnavailableException(e);
    }
  }
}
