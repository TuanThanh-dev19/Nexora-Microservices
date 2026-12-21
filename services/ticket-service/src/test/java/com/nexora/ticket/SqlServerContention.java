package com.nexora.ticket;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.awaitility.Awaitility.await;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** Only use against the isolated test container, whose login can inspect both SQL sessions. */
record SqlServerContention(JdbcTemplate db, TransactionTemplate transactions) {
    // The first operation calls the supplied callback while holding the lock we want to test.
    // Do not commit until SQL Server confirms that the second session is actually waiting on it.
    void run(BiConsumer<TransactionStatus, Runnable> first, Runnable second) throws Exception {
        var start = new CompletableFuture<Void>();
        var session = new CompletableFuture<Integer>();
        var worker = Executors.newSingleThreadExecutor();
        try {
            var result = worker.submit(() -> {
                start.get(30, SECONDS);
                transactions.executeWithoutResult(status -> {
                    session.complete(db.queryForObject("SELECT @@SPID", Integer.class));
                    second.run();
                });
                return null;
            });
            transactions.executeWithoutResult(status -> first.accept(status, () -> {
                start.complete(null);
                await().pollInSameThread().atMost(15, SECONDS)
                        .failFast("Second operation finished without waiting for the first", result::isDone)
                        .until(() -> session.isDone() && db.queryForObject("""
                                SELECT COUNT(*) FROM sys.dm_exec_requests
                                WHERE session_id = ? AND blocking_session_id = @@SPID AND wait_type LIKE 'LCK_M_%'
                                """, Integer.class, session.join()) == 1);
            }));
            try {
                result.get(20, SECONDS);
            } catch (ExecutionException failure) {
                if (failure.getCause() instanceof RuntimeException cause) throw cause;
                throw failure;
            }
        } finally {
            worker.shutdownNow();
            if (!worker.awaitTermination(10, SECONDS)) throw new AssertionError("SQL worker did not stop");
        }
    }
}
