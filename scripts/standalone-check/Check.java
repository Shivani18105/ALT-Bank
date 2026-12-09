import com.altbank.domain.*;
import com.altbank.exception.*;
import com.altbank.logging.AccountMasker;
import com.altbank.performance.WorkloadGenerator;
import com.altbank.security.FixedWindowRateLimiter;
import com.altbank.transaction.BoundedWorkerPool;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class Check {
  static int fails = 0;
  static void ok(boolean c, String m) { System.out.println((c ? "PASS " : "FAIL ") + m); if (!c) fails++; }
  public static void main(String[] a) throws Exception {
    BigDecimal max = new BigDecimal("10000000.00");
    ok(Money.requireValid(new BigDecimal("12500"), max).equals(new BigDecimal("12500.00")), "amount scale normalised");
    for (String bad : new String[]{"0", "-5", "1.001", "10000000.01"}) {
      try { Money.requireValid(new BigDecimal(bad), max); ok(false, "reject " + bad); } catch (InvalidTransactionException e) { ok(true, "reject " + bad + " -> " + e.getMessage()); }
    }
    try { Money.requireValid(null, max); ok(false, "null"); } catch (InvalidTransactionException e) { ok(true, "reject null"); }
    ok(Money.storable(new BigDecimal("1E+30")) == null, "absurd amount not storable");
    ok(Money.display(new BigDecimal("250.0000")).toPlainString().equals("250.00"), "display 250.0000 -> 250.00");
    ok(Money.display(new BigDecimal("-5")).toPlainString().equals("-5.00"), "display -5 -> -5.00");
    ok(Money.display(new BigDecimal("5.25")).toPlainString().equals("5.25"), "display 5.25");

    TransactionLifecycle l = new TransactionLifecycle();
    l.moveTo(TransactionStatus.PROCESSING, "x"); l.moveTo(TransactionStatus.SUCCESS, null);
    ok(l.changes().size() == 2, "lifecycle records 2 transitions");
    try { l.moveTo(TransactionStatus.FAILED, "late"); ok(false, "terminal"); } catch (IllegalStateException e) { ok(true, "terminal state immutable"); }
    ok(!TransactionStatus.RECEIVED.canTransitionTo(TransactionStatus.SUCCESS), "RECEIVED cannot jump to SUCCESS");

    ok(AccountMasker.mask("ALT1000000001").equals("ALT******0001"), "mask " + AccountMasker.mask("ALT1000000001"));

    AtomicLong clock = new AtomicLong();
    FixedWindowRateLimiter rl = new FixedWindowRateLimiter(clock::get);
    boolean r1 = rl.tryAcquire("k", 2), r2 = rl.tryAcquire("k", 2), r3 = rl.tryAcquire("k", 2);
    clock.set(61000);
    ok(r1 && r2 && !r3 && rl.tryAcquire("k", 2), "rate limiter window");

    var w1 = new WorkloadGenerator(1000, 10, 42).generate(50000);
    var w2 = new WorkloadGenerator(1000, 10, 42).generate(50000);
    long distinct = w1.stream().map(TransactionCommand::transactionId).distinct().count();
    Map<TransactionType, Long> mix = new TreeMap<>();
    w1.forEach(c -> mix.merge(c.type(), 1L, Long::sum));
    long bad = w1.stream().filter(c -> c.amount().signum() <= 0).count();
    long same = w1.stream().filter(c -> c.type() == TransactionType.TRANSFER && c.sourceAccount().equals(c.destinationAccount())).count();
    System.out.println("   workload: size=" + w1.size() + " distinct=" + distinct + " mix=" + mix + " invalidAmounts=" + bad + " sameAcct=" + same);
    ok(w1.equals(w2) && w1.size() == 50000, "workload deterministic, 50,000 requests");

    try (BoundedWorkerPool p = new BoundedWorkerPool("t", 1, 1, false)) {
      CountDownLatch block = new CountDownLatch(1);
      p.submit(() -> { try { block.await(); } catch (InterruptedException e) {} return 1; });
      Thread.sleep(100);
      p.submit(() -> 2);
      try { p.submit(() -> 3); ok(false, "queue full"); } catch (ServiceBusyException e) { ok(true, "bounded pool rejects when full"); }
      block.countDown();
    }
    try (BoundedWorkerPool p = new BoundedWorkerPool("b", 4, 8, true)) {
      Set<String> threads = ConcurrentHashMap.newKeySet(); AtomicInteger n = new AtomicInteger();
      List<CompletableFuture<Integer>> fs = new ArrayList<>();
      for (int i = 0; i < 1000; i++) fs.add(p.submit(() -> { threads.add(Thread.currentThread().getName()); return n.incrementAndGet(); }));
      for (var f : fs) f.get();
      ok(n.get() == 1000 && threads.size() <= 4, "blocking pool ran 1000 tasks on <=4 threads: " + threads.size());
    }
    System.out.println(fails == 0 ? "ALL CHECKS PASSED" : fails + " FAILED");
    System.exit(fails);
  }
}
