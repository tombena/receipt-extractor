package receipts;

import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import java.io.IOException;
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
 * The cap comes from {@code -Dreceipts.concurrency=N} (default {@value #DEFAULT_CONCURRENCY}).
 */
final class BatchExtractor {

    static final int DEFAULT_CONCURRENCY = 4;

    private BatchExtractor() {
    }

    /** The work done for one receipt. Production calls OCI; tests pass a stub. */
    @FunctionalInterface
    interface Work {
        ReceiptDateExtractor.Extraction run(Path pdf) throws Exception;
    }

    /** One receipt's outcome: an extraction, or the error that stopped it (a missing file, say). */
    record Result(Path pdf, ReceiptDateExtractor.Extraction extraction, Exception error) {
        boolean ok() {
            return error == null;
        }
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
        if (concurrency < 1) {
            throw new IllegalArgumentException("concurrency must be 1 or more, got: " + concurrency);
        }
        if (pdfs.isEmpty()) {
            return List.of();
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(concurrency, pdfs.size()), workerThreads());
        try {
            List<Future<ReceiptDateExtractor.Extraction>> futures = new ArrayList<>();
            for (Path pdf : pdfs) {
                futures.add(pool.submit(() -> work.run(pdf)));
            }
            List<Result> results = new ArrayList<>();
            for (int i = 0; i < pdfs.size(); i++) {
                try {
                    results.add(new Result(pdfs.get(i), futures.get(i).get(), null));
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
