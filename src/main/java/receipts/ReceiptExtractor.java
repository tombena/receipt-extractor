package receipts;

import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import java.io.IOException;
import java.util.Objects;

/**
 * The extractor's public entry point: one receipt PDF in, its date, items and subtotal out.
 * Plain Java with no Spring in it; the REST API ({@code receipts.api}) and the command line both
 * call it. It holds no state between calls, so one instance can serve many receipts at once.
 */
public class ReceiptExtractor {

    private final ReceiptDateExtractor.Analyzer analyzer;
    private final ReceiptDateExtractor.Sleeper sleeper;
    private final DateFinder finder = new DateFinder(); // immutable, safe to share

    /** Reads receipts with OCI Document Understanding, through {@code client}, billed to {@code compartmentId}. */
    public ReceiptExtractor(AIServiceDocumentClient client, String compartmentId) {
        this(pdf -> ReceiptDateExtractor.analyze(client, pdf, compartmentId), ReceiptDateExtractor.JITTERED_SLEEP);
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(compartmentId, "compartmentId");
    }

    /** For tests: canned OCI results and no real waits. */
    ReceiptExtractor(ReceiptDateExtractor.Analyzer analyzer, ReceiptDateExtractor.Sleeper sleeper) {
        this.analyzer = analyzer;
        this.sleeper = sleeper;
    }

    /**
     * Reads one receipt: OCI calls with rotation and temporary-error retries, then the oldest
     * printed purchase date, the items and the subtotal (see {@link ReceiptDateExtractor}).
     * OCI errors do not throw: they are listed in the result, and {@link ReceiptResult#ociFailed()}
     * says when OCI never answered at all.
     *
     * @throws IOException when {@code pdf} is not a PDF that can be rotated for a retry
     */
    public ReceiptResult extract(byte[] pdf) throws IOException {
        return ReceiptResult.from(
                ReceiptDateExtractor.extractWithRotationRetry(analyzer, pdf, finder, sleeper, Timings.SYSTEM_CLOCK));
    }
}
