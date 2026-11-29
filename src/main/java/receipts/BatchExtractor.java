package receipts;

import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * Runs several receipts at the same time. A fixed pool of workers shares one OCI client (OCI SDK
 * clients are thread-safe); each worker runs one receipt at a time, and each receipt still tries
 * its orientations one after another. So at most {@code concurrency} OCI requests are in flight,
 * retries included. Results come back in input order, however the calls finish.
 *
 * So an operator sees the run moving, each receipt can also be reported the moment it finishes,
 * through a {@link Progress} listener: one call at a time (never two at once, so printed lines
 * don't interleave), in completion order, with an [n/total] counter and the time since the start.
 *
 * The cap comes from {@code -Dreceipts.concurrency=N} (default {@value #DEFAULT_CONCURRENCY}).
 */
final class BatchExtractor {

    /** 8 measured faster than 4 on 28 real receipts (56.6 s vs 89.1 s), with no throttling; see docs/extractor-behavior-model.md. */
    static final int DEFAULT_CONCURRENCY = 8;

    private BatchExtractor() {
    }

    /** The work done for one receipt. Production calls OCI; tests pass a stub. */
    @FunctionalInterface
    interface Work {
        ReceiptDateExtractor.Extraction run(Path pdf) throws Exception;
    }

    /** One receipt's outcome: an extraction, or the error that stopped it (a missing file, say). */
    record Result(Path pdf, ReceiptDateExtractor.Extraction extraction, Exception error, long queuedMs, long workMs) {
        Result(Path pdf, ReceiptDateExtractor.Extraction extraction, Exception error) {
            this(pdf, extraction, error, 0, 0);
        }

        boolean ok() {
            return error == null;
        }
    }

    /** Each receipt's {@link Timings} (a failed receipt gives only its queue and run time), then the batch totals. */
    static List<String> timingSummary(List<Result> results, long wallMs) {
        List<Timings> all = new ArrayList<>();
        for (Result r : results) {
            if (r.ok()) {
                all.add(r.extraction().timings);
            } else {
                Timings t = new Timings();
                t.queuedMs = r.queuedMs();
                t.totalMs = r.workMs();
                all.add(t);
            }
        }
        return Timings.summary(all, wallMs);
    }

    /**
     * Told about each receipt as soon as it finishes, success or failure. Calls never overlap,
     * and {@code done} counts 1, 2, ... {@code total} in completion order.
     */
    @FunctionalInterface
    interface Progress {
        void finished(int done, int total, Result result, long elapsedMillis);
    }

    /** No progress reports. */
    static final Progress SILENT = (done, total, result, elapsedMillis) -> { };

    /** Prints one {@link #progressLine} per finished receipt. */
    static Progress printTo(PrintStream out) {
        return (done, total, result, elapsedMillis) -> {
            out.println(progressLine(done, total, result, elapsedMillis));
            out.flush();
        };
    }

    /**
     * One line per finished receipt, for example
     * {@code [ 3/12]   12.4 s  receipt1.pdf  date=2026-01-15 calls=1 check=BALANCED}.
     */
    static String progressLine(int done, int total, Result r, long elapsedMillis) {
        int width = String.valueOf(total).length();
        String head = String.format(java.util.Locale.ROOT, "[%" + width + "d/%d] %6.1f s  %s  ",
                done, total, elapsedMillis / 1000.0, r.pdf().getFileName());
        if (!r.ok()) {
            return head + "FAILED: " + r.error() + "  time " + Timings.fmt(r.workMs()) + "; queued " + Timings.fmt(r.queuedMs());
        }
        ReceiptDateExtractor.Extraction ex = r.extraction();
        return head + "date=" + ex.date.map(Object::toString).orElse("(not found)")
                + " calls=" + ex.calls + " check=" + ex.items.check + "  " + ex.timings.line();
    }

    /** The cap from {@code receipts.concurrency}, or the default. */
    static int concurrency() {
        return parseConcurrency(System.getProperty("receipts.concurrency"));
    }

    static int parseConcurrency(String value) {
        if (value == null || value.isBlank()) {
            return DEFAULT_CONCURRENCY;
        }
        int n;
        try {
            n = Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("receipts.concurrency must be a whole number, got: " + value);
        }
        if (n < 1) {
            throw new IllegalArgumentException("receipts.concurrency must be 1 or more, got: " + n);
        }
        return n;
    }

    /** The OCI work for one receipt: rotation retries, temporary-error retries with jittered waits. */
    static Work oci(AIServiceDocumentClient client, String compartmentId) {
        DateFinder finder = new DateFinder(); // immutable, safe to share
        return pdf -> ReceiptDateExtractor.extractWithRotationRetry(client, pdf, compartmentId, finder);
    }

    /**
     * Runs {@code work} on every PDF with at most {@code concurrency} running at once. One receipt
     * failing does not stop the others: its {@link Result} carries the error.
     */
    static List<Result> run(List<Path> pdfs, int concurrency, Work work) throws InterruptedException {
        return run(pdfs, concurrency, work, SILENT);
    }

    /** Same as {@link #run(List, int, Work)}, reporting each receipt to {@code progress} as it finishes. */
    static List<Result> run(List<Path> pdfs, int concurrency, Work work, Progress progress)
            throws InterruptedException {
        if (concurrency < 1) {
            throw new IllegalArgumentException("concurrency must be 1 or more, got: " + concurrency);
        }
        if (pdfs.isEmpty()) {
            return List.of();
        }
        long start = System.nanoTime();
        int total = pdfs.size();
        Object reportLock = new Object();
        int[] done = {0}; // guarded by reportLock
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(concurrency, total), workerThreads());
        try {
            List<Future<Result>> futures = new ArrayList<>();
            for (Path pdf : pdfs) {
                long submitted = System.nanoTime();
                futures.add(pool.submit(() -> {
                    long began = System.nanoTime();
                    long queuedMs = (began - submitted) / 1_000_000;
                    Result r;
                    try {
                        ReceiptDateExtractor.Extraction ex = work.run(pdf);
                        long workMs = (System.nanoTime() - began) / 1_000_000;
                        if (ex != null) {
                            ex.timings.queuedMs = queuedMs;
                        }
                        r = new Result(pdf, ex, null, queuedMs, workMs);
                    } catch (Exception e) {
                        r = new Result(pdf, null, e, queuedMs, (System.nanoTime() - began) / 1_000_000);
                    }
                    synchronized (reportLock) {
                        done[0]++;
                        try {
                            progress.finished(done[0], total, r, (System.nanoTime() - start) / 1_000_000);
                        } catch (RuntimeException e) {
                            // a broken report must not lose the receipt's result
                        }
                    }
                    return r;
                }));
            }
            List<Result> results = new ArrayList<>();
            for (int i = 0; i < total; i++) {
                try {
                    results.add(futures.get(i).get());
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    Exception error = cause instanceof Exception ex ? ex : new RuntimeException(cause);
                    results.add(new Result(pdfs.get(i), null, error));
                }
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * The PDFs named on the command line: a file is taken as is, a folder gives its *.pdf files
     * (not subfolders), sorted by name so the order is the same on every run.
     */
    static List<Path> pdfsIn(Collection<Path> filesOrFolders) throws IOException {
        List<Path> pdfs = new ArrayList<>();
        for (Path p : filesOrFolders) {
            if (Files.isDirectory(p)) {
                try (Stream<Path> s = Files.list(p)) {
                    s.filter(f -> Files.isRegularFile(f) && f.getFileName().toString().toLowerCase().endsWith(".pdf"))
                            .sorted()
                            .forEach(pdfs::add);
                }
            } else {
                pdfs.add(p);
            }
        }
        return pdfs;
    }

    private static ThreadFactory workerThreads() {
        AtomicInteger n = new AtomicInteger();
        return r -> {
            Thread t = new Thread(r, "receipt-worker-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
    }
}
