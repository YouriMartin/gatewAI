package io.github.yourimartin.gatewai.replay;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/**
 * Runs every item of a dataset, at most {@code concurrency} at a time, each one
 * after the item its {@code after} names — so a paraphrase is only sent once the
 * answer it should hit is stored, whatever the concurrency.
 *
 * <p>An item waits for its dependency <b>before</b> taking a slot, so a waiting
 * item never holds one; dependencies always point backwards in the file, so there
 * is no cycle to deadlock on.
 */
final class Replay {

  private final ItemPlayer player;
  private final Target target;
  private final int concurrency;

  Replay(ItemPlayer player, Target target, int concurrency) {
    this.player = player;
    this.target = target;
    this.concurrency = concurrency;
  }

  /** Plays every item; the records come back in dataset order, then step order. */
  List<RequestRecord> run(Dataset dataset) throws InterruptedException {
    Semaphore slots = new Semaphore(concurrency);
    Map<String, CompletableFuture<Void>> done = new HashMap<>();
    ConcurrentLinkedQueue<RequestRecord> records = new ConcurrentLinkedQueue<>();
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      for (DatasetItem item : dataset.items()) {
        CompletableFuture<Void> dependency = item.after() == null
            ? CompletableFuture.completedFuture(null) : done.get(item.after());
        CompletableFuture<Void> future = CompletableFuture.runAsync(() -> {
          dependency.exceptionally(failure -> null).join();
          try {
            slots.acquire();
            try {
              records.addAll(player.play(item));
            } finally {
              slots.release();
            }
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
          }
        }, executor);
        done.put(item.id(), future);
      }
      try {
        CompletableFuture.allOf(done.values().toArray(CompletableFuture[]::new)).join();
      } catch (CompletionException e) {
        if (e.getCause() instanceof InterruptedException interrupted) {
          throw interrupted;
        }
        throw e;
      }
    }
    List<RequestRecord> ordered = new ArrayList<>(records);
    ordered.sort(Comparator.comparingInt(RequestRecord::itemIndex)
        .thenComparingInt(RequestRecord::sequence));
    return ordered;
  }

  /**
   * Pulls each request's recorded decision by id, after the run so that the
   * gateway has written every row; {@code concurrency} calls at a time.
   */
  List<RequestRecord> withDecisions(List<RequestRecord> records) throws InterruptedException {
    List<CompletableFuture<RequestRecord>> futures = new ArrayList<>();
    Semaphore slots = new Semaphore(concurrency);
    try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
      for (RequestRecord record : records) {
        futures.add(CompletableFuture.supplyAsync(() -> {
          try {
            slots.acquire();
            try {
              return pull(record);
            } finally {
              slots.release();
            }
          } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CompletionException(e);
          }
        }, executor));
      }
    }
    List<RequestRecord> pulled = new ArrayList<>(records.size());
    for (CompletableFuture<RequestRecord> future : futures) {
      try {
        pulled.add(future.join());
      } catch (CompletionException e) {
        if (e.getCause() instanceof InterruptedException interrupted) {
          throw interrupted;
        }
        throw e;
      }
    }
    return pulled;
  }

  private RequestRecord pull(RequestRecord record) throws InterruptedException {
    if (record.exchange().status() == 0) {
      return record.withDecision(null, "no request reached the gateway");
    }
    Target.Fetched fetched = target.decision(record.requestId());
    if (fetched.ok()) {
      return record.withDecision(Decision.from(fetched.body()), null);
    }
    return record.withDecision(null, fetched.status() == 404
        ? "not recorded (404)" : fetched.problem());
  }
}
