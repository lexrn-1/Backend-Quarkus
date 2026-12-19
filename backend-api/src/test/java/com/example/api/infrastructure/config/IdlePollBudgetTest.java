package com.example.api.infrastructure.config;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.TimeUnit;
class IdlePollBudgetTest {
  @Test void anEmptyQueueDoesNotQueryEverySchedulerTick() {
    var budget = new IdlePollBudget(300);
    int reads = 0;
    for (long second = 0; second < 86400; second++) {
      long now = TimeUnit.SECONDS.toNanos(second);
      var ticket = budget.begin(now);
      if (ticket.isPresent()) { reads++; budget.completed(ticket.getAsLong(), false, now); }
    }
    assertTrue(reads < 310, "An empty queue should use roughly 288 reads/day, including bounded warmup");
  }
  @Test void committedJobWakesWithoutWaitingForIdleTimeoutAndCannotBeLostDuringAnEmptyRead() {
    var budget = new IdlePollBudget(300);
    var running = budget.begin(0).orElseThrow();
    budget.completed(running, false, 0);
    assertTrue(budget.begin(1).isEmpty());
    budget.wake();
    var next = budget.begin(1).orElseThrow();
    budget.wake(); // creation raced with the empty Firestore query
    budget.completed(next, false, 1);
    assertTrue(budget.begin(2).isPresent());
    budget.completed(budget.begin(2).orElseThrow(), true, 2);
    assertTrue(budget.begin(3).isPresent());
  }
}
