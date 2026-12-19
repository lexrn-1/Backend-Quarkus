package com.example.realtime.infrastructure.config;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.health.*;
import java.util.concurrent.TimeUnit;

@Readiness
@ApplicationScoped
public class FirestoreReadiness implements io.smallrye.health.api.AsyncHealthCheck {
    @Inject FirebaseProvider firebase;
    @org.eclipse.microprofile.config.inject.ConfigProperty(name="app.firebase.readiness-cache-seconds", defaultValue="60")
    long cacheSeconds = 60;
    java.util.function.LongSupplier nanoClock = System::nanoTime;
    private HealthCheckResponse cached;
    private long checkedAt;
    private boolean lastUp;
    public io.smallrye.mutiny.Uni<HealthCheckResponse> call() {
        return io.smallrye.mutiny.Uni.createFrom().item(this::check)
            .runSubscriptionOn(io.smallrye.mutiny.infrastructure.Infrastructure.getDefaultWorkerPool());
    }
    synchronized HealthCheckResponse check() {
        long now = nanoClock.getAsLong();
        long ttl = TimeUnit.SECONDS.toNanos(lastUp ? Math.max(0, cacheSeconds) : 5);
        if (cached != null && now - checkedAt < ttl) return cached;
        try {
            // Un documento inexistente también prueba acceso; no se publica su contenido.
            probe();
            lastUp = true;
            cached = HealthCheckResponse.up("firestore");
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            lastUp = false;
            cached = HealthCheckResponse.down("firestore");
        }
        checkedAt = nanoClock.getAsLong();
        return cached;
    }
    void probe() throws Exception {
        var future = firebase.firestore().document("demo/sprint0").get();
        try { future.get(3, TimeUnit.SECONDS); }
        finally { if (!future.isDone()) future.cancel(true); }
    }
}
