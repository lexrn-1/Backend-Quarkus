package com.example.realtime.infrastructure.config;

import com.google.cloud.firestore.DocumentSnapshot;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** One server listener per document path, shared across sessions, access checks and rooms. */
@ApplicationScoped
public class DocumentSubscriptions {
  @Inject FirebaseProvider firebase;
  private final SharedSubscriptions<String,DocumentSnapshot> streams=new SharedSubscriptions<>((path,callback)->{
    var listener=firebase.firestore().document(path).addSnapshotListener((doc,error)->callback.accept(doc,error));
    return listener::remove;
  });
  public SharedSubscriptions<String,DocumentSnapshot>.Lease acquire(String path) { return streams.acquire(path); }
  public SharedSubscriptions<String,DocumentSnapshot>.Lease acquire(String path,
      java.util.function.BiConsumer<DocumentSnapshot,Throwable> callback) { return streams.acquire(path,callback); }
  @PreDestroy void close() { streams.close(); }
}
