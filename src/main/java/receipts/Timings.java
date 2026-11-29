package receipts;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.LongSupplier;

/**
 * Where one receipt's time went. Measured around each step that can take long:
 * <ul>
 *   <li>{@code queued}: waiting for a free worker before the receipt starts (batch runs only)</li>
 *   <li>{@code read}: reading the PDF file</li>
 *   <li>{@code oci}: every analyzeDocument call, failed ones included; each call is also kept in {@link #calls}.
 *       A call's time covers the SDK building the request, the network and OCI's own work</li>
 *   <li>{@code rotate}: re-writing the PDF rotated (PDFBox), for orientations after the first</li>
 *   <li>{@code wait}: retry waits after temporary errors</li>
 *   <li>{@code parse}: reading the date, items and subtotal out of OCI's answer</li>
 *   <li>{@code total}: the receipt from start to end, not counting {@code queued}; {@link #other()} is what
 *       the steps above don't cover</li>
 * </ul>
 * All times are in milliseconds.
 */
final class Timings {

    /** One OCI request: which orientation, which try, how long, and whether it answered. */
    record Call(int degrees, int attempt, long ms, boolean ok) {
    }

    long queuedMs;
    long readMs;
    long rotateMs;
    long ociMs;
    long waitMs;
    long parseMs;
    long totalMs;
    final List<Call> calls = new ArrayList<>();

    /** The real clock, in milliseconds. Tests pass a fake one. */
    static final LongSupplier SYSTEM_CLOCK = () -> System.nanoTime() / 1_000_000;

    long other() {
        return Math.max(0, totalMs - readMs - rotateMs - ociMs - waitMs - parseMs);
    }

    /** One line, for the live progress output: {@code 6.4 s = oci 6.2 s (1 call) + rotate 0 ms + ...}. */
    String line() {
        return "time " + fmt(totalMs) + " = oci " + fmt(ociMs) + " (" + calls.size()
                + (calls.size() == 1 ? " call" : " calls") + ") + rotate " + fmt(rotateMs) + " + wait " + fmt(waitMs)
                + " + parse " + fmt(parseMs) + " + read " + fmt(readMs) + " + other " + fmt(other())
                + "; queued " + fmt(queuedMs);
    }

    /** Several lines, for a receipt's full details: the totals, then each OCI call. */
    List<String> details() {
        List<String> out = new ArrayList<>();
        out.add(line());
        for (Call c : calls) {
            out.add(String.format(Locale.ROOT, "  OCI call: rotation %3d, try %d, %s%s",
                    c.degrees(), c.attempt(), fmt(c.ms()), c.ok() ? "" : " (failed)"));
        }
        return out;
    }

    /** Milliseconds below one second, seconds with one decimal above. */
    static String fmt(long ms) {
        return ms < 1000 ? ms + " ms" : String.format(Locale.ROOT, "%.1f s", ms / 1000.0);
    }

    /**
     * The batch summary: each step's time added up over all receipts and its share of their summed
     * time, then OCI call statistics. {@code wallMs} is how long the whole batch took.
     */
    static List<String> summary(List<Timings> all, long wallMs) {
        long queued = 0, read = 0, rotate = 0, oci = 0, wait = 0, parse = 0, total = 0, other = 0;
        List<Long> okCalls = new ArrayList<>();
        int calls = 0;
        int failedCalls = 0;
        for (Timings t : all) {
            queued += t.queuedMs;
            read += t.readMs;
            rotate += t.rotateMs;
            oci += t.ociMs;
            wait += t.waitMs;
            parse += t.parseMs;
            total += t.totalMs;
            other += t.other();
            for (Call c : t.calls) {
                calls++;
                if (c.ok()) {
                    okCalls.add(c.ms());
                } else {
                    failedCalls++;
                }
            }
        }
        List<String> out = new ArrayList<>();
        out.add("Time per step, added up over " + all.size() + " receipts (" + fmt(total)
                + " of receipt time in " + fmt(wallMs) + " of wall time):");
        out.add(row("OCI calls", oci, total));
        out.add(row("Retry waits", wait, total));
        out.add(row("PDF rotation", rotate, total));
        out.add(row("Parsing", parse, total));
        out.add(row("Reading PDFs", read, total));
        out.add(row("Other", other, total));
        out.add(String.format(Locale.ROOT, "  %-14s %9s  (waiting for a free worker, not in receipt time)",
                "Queued", fmt(queued)));
        if (calls > 0) {
            String stats = okCalls.isEmpty() ? "" : String.format(Locale.ROOT, ", answered in %s average, %s fastest, %s slowest",
                    fmt(okCalls.stream().mapToLong(Long::longValue).sum() / okCalls.size()),
                    fmt(okCalls.stream().mapToLong(Long::longValue).min().orElse(0)),
                    fmt(okCalls.stream().mapToLong(Long::longValue).max().orElse(0)));
            out.add("OCI: " + calls + (calls == 1 ? " call" : " calls") + ", " + failedCalls + " failed" + stats);
        }
        return out;
    }

    private static String row(String name, long ms, long total) {
        return String.format(Locale.ROOT, "  %-14s %9s  %3d%%", name, fmt(ms), total == 0 ? 0 : Math.round(100.0 * ms / total));
    }
}
