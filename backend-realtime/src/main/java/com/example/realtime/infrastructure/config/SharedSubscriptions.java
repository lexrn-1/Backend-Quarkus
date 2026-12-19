package com.example.realtime.infrastructure.config;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;

/** Reference-counted subscriptions; failed/closed/uninitialized streams never authorize. */
public final class SharedSubscriptions<K,V> implements AutoCloseable {
  @FunctionalInterface public interface Source<K,V> {
    AutoCloseable listen(K key, BiConsumer<V,Throwable> callback);
  }
  private final Source<K,V> source;
  private final Map<K,Entry> entries = new HashMap<>();
  private boolean closed;
  private final class Entry {
    final CompletableFuture<Void> ready = new CompletableFuture<>();
    final Map<Object,BiConsumer<V,Throwable>> consumers = new HashMap<>();
    V value; Throwable failure; boolean closed;
    AutoCloseable registration;
  }
  public SharedSubscriptions(Source<K,V> source) { this.source = source; }
  public final class Lease implements AutoCloseable {
    private final K key; private final Entry entry; private final Object id = new Object();
    private boolean released;
    private Lease(K key, Entry entry) { this.key=key; this.entry=entry; }
    public V current() {
      try { entry.ready.get(5,TimeUnit.SECONDS); }
      catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IllegalStateException("Subscription interrupted",e); }
      catch (Exception e) { throw new IllegalStateException("Subscription unavailable",e); }
      synchronized (SharedSubscriptions.this) {
        if (released || entry.closed || entry.failure != null || entry.value == null)
          throw new IllegalStateException("Subscription unavailable",entry.failure);
        return entry.value;
      }
    }
    public void close() {
      AutoCloseable registration = null;
      synchronized (SharedSubscriptions.this) {
        if (released) return;
        released=true; entry.consumers.remove(id);
        if (entry.consumers.isEmpty() && !entry.closed) {
          entry.closed=true; entries.remove(key,entry); registration=entry.registration;
          entry.ready.completeExceptionally(new IllegalStateException("Subscription closed"));
        }
      }
      dispose(registration);
    }
  }
  public Lease acquire(K key) { return acquire(key,(value,error)->{}); }
  public Lease acquire(K key, BiConsumer<V,Throwable> consumer) {
    Lease lease; Entry entry; boolean first;
    synchronized (this) {
      if (closed) throw new IllegalStateException("Subscriptions closed");
      first=!entries.containsKey(key);
      entry=entries.computeIfAbsent(key,k->new Entry());
      lease=new Lease(key,entry); entry.consumers.put(lease.id,consumer);
    }
    if (first) {
      try {
        var registration=source.listen(key,(value,error)->update(key,entry,value,error));
        boolean discard;
        synchronized (this) { entry.registration=registration; discard=entry.closed; }
        if (discard) dispose(registration);
      } catch (Exception e) { update(key,entry,null,e); }
    } else {
      V value; Throwable error;
      synchronized (this) { value=entry.value; error=entry.failure; }
      if (value != null || error != null) {
        try { consumer.accept(value,error); } catch (RuntimeException ignored) { /* isolate observers */ }
      }
    }
    return lease;
  }
  private void update(K key, Entry entry, V value, Throwable error) {
    List<BiConsumer<V,Throwable>> listeners;
    synchronized (this) {
      if (entry.closed || entries.get(key)!=entry || entry.failure!=null) return;
      entry.value=value; entry.failure=error;
      if (error!=null) entry.ready.completeExceptionally(error);
      else entry.ready.complete(null);
      listeners=List.copyOf(entry.consumers.values());
    }
    for (var listener:listeners) {
      try { listener.accept(value,error); } catch (RuntimeException ignored) { /* isolate observers */ }
    }
  }
  public synchronized int size() { return entries.size(); }
  public void close() {
    List<AutoCloseable> registrations=new ArrayList<>();
    synchronized (this) {
      closed=true;
      for (var entry:entries.values()) {
        entry.closed=true; entry.ready.completeExceptionally(new IllegalStateException("Subscriptions closed"));
        if (entry.registration!=null) registrations.add(entry.registration);
      }
      entries.clear();
    }
    registrations.forEach(SharedSubscriptions::dispose);
  }
  private static void dispose(AutoCloseable registration) {
    if (registration!=null) try { registration.close(); } catch (Exception ignored) {}
  }
}
