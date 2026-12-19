package com.example.api.infrastructure.config;

import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;

/** Skip empty queue queries with bounded backoff; a committed local job wakes the poller. */
final class IdlePollBudget {
  private final long maxSeconds;
  private long generation, nextAt, delay;
  IdlePollBudget(long maxSeconds) { this.maxSeconds = Math.max(1, maxSeconds); }
  synchronized OptionalLong begin(long now) {
    return nextAt != 0 && now - nextAt < 0 ? OptionalLong.empty() : OptionalLong.of(generation);
  }
  synchronized void completed(long started, boolean busy, long now) {
    if (generation != started || busy) { delay = 0; nextAt = 0; return; }
    delay = Math.min(maxSeconds, delay == 0 ? 2 : delay * 2);
    nextAt = now + TimeUnit.SECONDS.toNanos(delay);
  }
  synchronized void wake() { generation++; delay = 0; nextAt = 0; }
}
