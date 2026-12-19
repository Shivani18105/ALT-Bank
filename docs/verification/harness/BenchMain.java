import com.altbank.metrics.TransactionMetrics;
import com.altbank.performance.PerformanceRunner;
import com.altbank.repository.*;
import com.altbank.transaction.*;
import com.zaxxer.hikari.*;
import io.micrometer.core.instrument.*;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import java.lang.reflect.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public class BenchMain {
    static void set(Object o, String f, Object v) throws Exception { Field x = PerformanceRunner.class.getDeclaredField(f); x.setAccessible(true); x.set(o, v); }
    public static void main(String[] a) throws Exception {
        String workers = a[0]; int txns = Integer.parseInt(a[1]); String out = a[2]; int pool = Integer.parseInt(a[3]);
        String url = "jdbc:postgresql://localhost:5432/altbank_perf_s";
        HikariConfig c = new HikariConfig(); c.setJdbcUrl(url); c.setUsername("altbank"); c.setPassword("x"); c.setMaximumPoolSize(pool); c.setMinimumIdle(pool);
        HikariDataSource ds = new HikariDataSource(c); JdbcTemplate jdbc = new JdbcTemplate(ds);
        Map<String, AtomicLong> cnt = new ConcurrentHashMap<>();
        MeterRegistry reg = new MeterRegistry() { public Counter counter(String n, String... t) { return cnt.computeIfAbsent(n, k -> new AtomicLong())::incrementAndGet; } };
        TransactionProcessor p = new TransactionProcessor(new DataSourceTransactionManager(ds), new TransactionRepository(jdbc), new AccountRepository(jdbc),
                new TransactionValidator(new BigDecimal("10000000")), new NoOpProcessingHooks(), new TransactionMetrics(reg));
        ConfigurableApplicationContext ctx = (ConfigurableApplicationContext) Proxy.newProxyInstance(BenchMain.class.getClassLoader(), new Class[]{ConfigurableApplicationContext.class}, (pr, m, ar) -> null);
        PerformanceRunner r = new PerformanceRunner(jdbc, ds, p, ctx);
        List<Integer> w = new ArrayList<>(); for (String s : workers.split(",")) w.add(Integer.parseInt(s));
        set(r, "workerCounts", w); set(r, "transactions", txns); set(r, "accountCount", 1000); set(r, "hotAccounts", 10); set(r, "seed", 42L);
        set(r, "initialBalance", new BigDecimal("20000.00")); set(r, "outputDir", out); set(r, "confirmReset", true);
        set(r, "datasourceUrl", url); set(r, "datasourceUser", "altbank"); set(r, "datasourcePassword", "x"); set(r, "monitorUrl", ""); set(r, "statsSettleMillis", Long.parseLong(a.length > 4 ? a[4] : "11000"));
        r.run(null);
    }
}
