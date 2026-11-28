package com.example.api.infrastructure.config;

import com.google.cloud.Timestamp;
import com.google.cloud.firestore.*;
import com.google.firebase.auth.*;
import io.quarkus.runtime.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;

/** Durable, leased cleanup. Each pass handles at most one room and 200 documents per account. */
@ApplicationScoped
public class AccountDeletionWorker {
  @Inject FirebaseProvider firebase;
  private ScheduledExecutorService executor;
  void start(@Observes StartupEvent event) {
    executor = Executors.newSingleThreadScheduledExecutor(r -> {
      var t = new Thread(r, "account-deletion-worker"); t.setDaemon(true); return t;
    });
    executor.scheduleWithFixedDelay(this::run, 2, 1, TimeUnit.SECONDS);
  }
  void stop(@Observes ShutdownEvent event) {
    if (executor != null) {
      executor.shutdownNow();
      try { executor.awaitTermination(5, TimeUnit.SECONDS); }
      catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
  }
  private void run() {
    try {
      var db = firebase.firestore();
      for (var job : db.collection("accountDeletionJobs")
          .whereIn("status", List.of("PENDING", "RUNNING")).limit(10).get().get(5, TimeUnit.SECONDS).getDocuments()) {
        var ref = job.getReference();
        boolean claimed = db.runTransaction(tx -> {
          var current = tx.get(ref).get();
          if (!current.exists()) return false;
          var lease = current.getTimestamp("leaseUntil");
          if ("RUNNING".equals(current.getString("status")) && lease != null && lease.compareTo(Timestamp.now()) > 0)
            return false;
          tx.update(ref, Map.of("status", "RUNNING", "leaseUntil",
              Timestamp.ofTimeSecondsAndNanos(Instant.now().plusSeconds(120).getEpochSecond(), 0)));
          return true;
        }).get(5, TimeUnit.SECONDS);
        if (!claimed) continue;
        try { step(ref); }
        catch (Exception e) {
          org.jboss.logging.Logger.getLogger(getClass()).error("Account deletion step failed; durable job retained", e);
        } finally {
          // A failed process leaves its lease to expire; failures in a live process retry next cycle.
          if (ref.get().get(5, TimeUnit.SECONDS).exists()) ref.update("status", "PENDING").get(5, TimeUnit.SECONDS);
        }
      }
    } catch (Exception e) { if (e instanceof InterruptedException) Thread.currentThread().interrupt(); }
  }
  private void step(DocumentReference ref) throws Exception {
    var db = firebase.firestore();
    var job = ref.get().get(5, TimeUnit.SECONDS);
    String uid = ref.getId();
    if ("SCAN".equals(job.getString("stage"))) {
      Query query = db.collection("rooms").orderBy(FieldPath.documentId()).limit(1);
      String cursor = job.getString("cursor");
      if (cursor != null && !cursor.isEmpty()) query = query.startAfter(db.collection("rooms").document(cursor));
      var rooms = query.get().get(5, TimeUnit.SECONDS).getDocuments();
      if (rooms.isEmpty()) { ref.update("stage", "AUTH").get(5, TimeUnit.SECONDS); return; }
      var room = rooms.getFirst();
      var roomRef = room.getReference();
      if (uid.equals(room.getString("ownerUid"))) {
        roomRef.update("status", "DELETING").get(5, TimeUnit.SECONDS);
        if (erase(roomRef.collection("messages")) || erase(roomRef.collection("members"))) return;
        roomRef.delete().get(5, TimeUnit.SECONDS);
      } else {
        if (erase(roomRef.collection("messages").whereEqualTo("sender.uid", uid))) return;
        roomRef.collection("members").document(uid).delete().get(5, TimeUnit.SECONDS);
      }
      ref.update("cursor", room.getId()).get(5, TimeUnit.SECONDS);
      return;
    }
    // Auth is removed before releasing the username. Retrying USER_NOT_FOUND is safe.
    try { firebase.auth().deleteUser(uid); }
    catch (FirebaseAuthException e) { if (e.getAuthErrorCode() != AuthErrorCode.USER_NOT_FOUND) throw e; }
    db.runTransaction(tx -> {
      var current = tx.get(ref).get();
      if (!current.exists()) return true;
      var username = db.collection("usernames").document(current.getString("username"));
      var reservation = tx.get(username).get();
      if (reservation.exists() && uid.equals(reservation.getString("uid"))) tx.delete(username);
      tx.delete(db.collection("users").document(uid));
      tx.delete(ref);
      return true;
    }).get(10, TimeUnit.SECONDS);
  }
  private boolean erase(Query query) throws Exception {
    var docs = query.limit(200).get().get(5, TimeUnit.SECONDS).getDocuments();
    if (docs.isEmpty()) return false;
    var batch = firebase.firestore().batch();
    for (var doc : docs) batch.delete(doc.getReference());
    batch.commit().get(10, TimeUnit.SECONDS);
    return true;
  }
}
