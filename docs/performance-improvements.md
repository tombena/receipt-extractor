# Performance improvements

What was done to make a run over the real receipts faster, in order, and what each step
gained. All times come from `mvn verify` on the person's Mac against OCI Document
Understanding (us-ashburn-1). The receipts themselves are private and not in this repository.

## Summary

| # | Action | Run | Before | After | Speedup |
|---|---|---|---|---|---|
| 0 | Baseline: one receipt at a time | 12 receipts | – | 137.5 s | 1x |
| 1 | Run receipts in parallel, 4 at once | 12 receipts | 137.5 s | 42.8 s | 3.2x |
| 2 | Print live progress per receipt | – | – | – | none (operator view) |
| 3 | Time each step of a run | – | – | – | none (measurement) |
| 4 | Raise the default from 4 to 8 at once | 28 receipts | 89.1 s | 56.6 s | 1.6x |

Estimated total against the baseline: one receipt at a time took about 11.5 s per receipt
(137.5 s / 12), so 28 receipts would take about 320 s. At 8 at once they took 56.6 s, about
5.7x faster. This is an estimate: the 28-receipt set was never run one at a time.

## 0. Baseline

`ReceiptDateExtractorIT` sent the receipts to OCI one after another: one synchronous
`analyzeDocument` call per orientation tried, about 5 to 15 s each. 12 receipts took 137.5 s
in the test (2 min 20 s for the whole build).

## 1. Run receipts in parallel (`BatchExtractor`)

- **What:** a fixed pool of workers shares one OCI client, so several receipts are in flight
  at once. Each receipt still tries its orientations one after another. The cap is
  `-Dreceipts.concurrency=N`. Results stay in input order, and retry waits get random jitter
  so throttled workers don't retry together.
- **Result:** 12 receipts in 42.8 s (43.0 s on another run), against 137.5 s: **3.2x**.
- **Note:** a later run of the same 12 took 52.7 s with no code change. OCI's own speed varies
  from run to run, so compare runs made close together.

## 2. Live progress output

- **What:** each receipt prints a line as soon as it finishes, with an `[n/total]` counter
  and the time since the start, instead of printing everything at the end.
- **Result:** no change in speed. A run no longer looks hung while it works.

## 3. Time each step (`Timings`)

- **What:** each receipt measures its OCI calls (each one, with orientation and try), PDF
  rotation, retry waits, parsing, file reading and time waiting for a free worker. The live
  lines and a summary table show the breakdown.
- **Result:** no change in speed. It showed that OCI calls take about 100% of the time:
  parsing, rotation and reading take a few milliseconds per receipt, and there were no
  retry waits. So the only lever left is how OCI is called, not the local code.

## 4. Raise the default to 8 at once

- **What:** a 28-receipt run at 8 compared with 4, then the default changed to 8.

| Cap | Wall time | Average OCI call | Failed calls |
|---|---|---|---|
| 4 | 89.1 s | 11.2 s | 0 |
| 8 | 56.6 s | 13.8 s | 0 |

- **Result:** **1.6x** faster (37% less time). Each OCI call got about 23% slower at 8, so
  OCI slows down under load and doubling the workers does not halve the time. There was no
  throttling (HTTP 429). Going higher should gain less each step; measure again before
  raising it, and lower it if 429 errors appear.

## Not done, and why

| Idea | Why not |
|---|---|
| Object Storage plus the asynchronous batch API | Built for large volumes. With this few receipts, the upload and job polling would add setup and likely no gain, so the POC keeps the synchronous inline call (the person's decision). |
| Detecting orientation locally before calling OCI | Would only save the extra rotation calls: 2 of 30 calls in the measured run. Not worth the code. |
| Sending lower-quality PDFs (downscaled or more compressed photos) | Never built or measured. The real PDFs are 2 to 4 MB each and go inline in every call, so a smaller file could shorten the upload and OCI's processing, but there is no timing data to show how much. The accuracy risk looks low: the `DOWNSCALE_50` image check (half the resolution, see `docs/metamorphic-checks.md`) still read the date, though only on one receipt and only for the date, not the items. Worth trying next: downscale a copy of the 28 receipts, run both sets close together, and compare OCI call times and results. |
| Speeding up parsing, rotation or file reading | Together a few milliseconds per receipt, next to seconds for each OCI call. |
