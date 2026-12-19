package com.example.api.infrastructure.adapter.out.persistence;

import com.example.api.application.port.out.AccountData;
import com.example.api.domain.entity.*;
import com.example.api.domain.exception.*;
import com.example.api.infrastructure.config.FirebaseProvider;
import com.google.api.core.ApiFuture;
import com.google.cloud.firestore.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.util.*;
import java.util.concurrent.TimeUnit;

@ApplicationScoped
public class FirestoreAccountData implements AccountData {
  @Inject FirebaseProvider firebase;
  @Inject FirestoreProfiles profiles;
  @Inject com.example.api.infrastructure.config.AccountDeletionWorker deletionWorker;
  public void checkEmail(String uid, String email) {
    var matches = await(firebase.firestore().collection("users").whereEqualTo("email", email).limit(2).get());
    if (matches.getDocuments().stream().anyMatch(doc -> !uid.equals(doc.getId())))
      throw new IdentityException(IdentityException.Kind.EMAIL_TAKEN, "Ese correo ya está en uso");
  }

  public UserProfile update(AuthenticatedUser user, ProfileDraft draft) {
    await(firebase.firestore().runTransaction(tx -> {
      var db = firebase.firestore();
      var ref = db.collection("users").document(user.uid());
      var old = tx.get(ref).get();
      complete(old);
      String previous = old.getString("usernameNormalized");
      var target = db.collection("usernames").document(draft.usernameNormalized());
      var oldRef = db.collection("usernames").document(previous);
      var reserved = tx.get(target).get();
      var oldReservation = tx.get(oldRef).get();
      if (reserved.exists() && !user.uid().equals(reserved.getString("uid")))
        throw new IdentityException(IdentityException.Kind.USERNAME_TAKEN, "El username ya está ocupado");
      if (!reserved.exists()) tx.create(target, Map.of("uid", user.uid(), "createdAt", FieldValue.serverTimestamp()));
      if (!previous.equals(draft.usernameNormalized()) && oldReservation.exists()
          && user.uid().equals(oldReservation.getString("uid"))) tx.delete(oldRef);
      tx.update(ref, Map.of("firstName", draft.firstName(), "lastName", draft.lastName(),
          "username", draft.username(), "usernameNormalized", draft.usernameNormalized(),
          "avatar", draft.avatar(), "updatedAt", FieldValue.serverTimestamp()));
      return true;
    }));
    return profiles.find(user.uid()).orElseThrow(DependencyUnavailableException::new);
  }

  public UserProfile synchronizeEmail(String uid, String email) {
    await(firebase.firestore().runTransaction(tx -> {
      var ref = firebase.firestore().collection("users").document(uid);
      var doc = tx.get(ref).get();
      complete(doc);
      if (!email.equals(doc.getString("email")))
        tx.update(ref, Map.of("email", email, "updatedAt", FieldValue.serverTimestamp()));
      return true;
    }));
    return profiles.find(uid).orElseThrow(DependencyUnavailableException::new);
  }

  public void requestDeletion(String uid) {
    await(firebase.firestore().runTransaction(tx -> {
      var db = firebase.firestore();
      var ref = db.collection("users").document(uid);
      var job = db.collection("accountDeletionJobs").document(uid);
      var doc = tx.get(ref).get();
      var existing = tx.get(job).get();
      if (existing.exists()) return true;
      complete(doc);
      tx.update(ref, Map.of("status", "DELETION_PENDING", "updatedAt", FieldValue.serverTimestamp()));
      tx.create(job, Map.of("status", "PENDING", "stage", "SCAN", "cursor", "",
          "username", doc.getString("usernameNormalized"), "createdAt", FieldValue.serverTimestamp()));
      return true;
    }));
    deletionWorker.wake();
  }

  private void complete(DocumentSnapshot doc) {
    if (!doc.exists() || !"COMPLETE".equals(doc.getString("status")))
      throw new IdentityException(IdentityException.Kind.ACCOUNT_UNAVAILABLE, "Cuenta no disponible");
  }
  private <T> T await(ApiFuture<T> future) {
    try { return future.get(15, TimeUnit.SECONDS); }
    catch (Exception e) {
      if (e instanceof InterruptedException) Thread.currentThread().interrupt();
      for (Throwable c = e; c != null; c = c.getCause()) if (c instanceof IdentityException i) throw i;
      org.jboss.logging.Logger.getLogger(getClass()).error("Account persistence failed", e);
      throw new DependencyUnavailableException(e);
    } finally { if (!future.isDone()) future.cancel(true); }
  }
}
