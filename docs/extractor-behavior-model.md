# Extractor behavior model

Step 3 of model-based testing. It models how `ReceiptDateExtractor` behaves for one receipt
PDF, as a small state machine, and tests every path through it offline, with OCI replaced
by scripted answers. Section 5 covers running many receipts at once with `BatchExtractor`.

Code: `ReceiptDateExtractor.extractWithRotationRetry`, `ReceiptDateExtractor.choose` and `BatchExtractor.run`.
Tests: `src/test/java/receipts/ExtractorPathsTest.java`, `ReceiptDateExtractorChooseTest.java` and `BatchExtractorTest.java`.

---

## 1. One OCI call: choosing the date

Every OCI call returns the OCR lines and, sometimes, the receipt model's `TransactionDate`.
`choose` decides the date for that call. The OCR text is the source of truth, because the
model's field can be a date that is not printed, or the later of two purchase dates.

| OCR text has a purchase date? | `TransactionDate`? | Result | `source` |
|---|---|---|---|
| yes | none | oldest OCR purchase date | `OCR text (no TransactionDate)` |
| yes | same as the oldest | oldest OCR purchase date | `OCR text, TransactionDate agrees` |
| yes | a later printed date | oldest OCR purchase date | `OCR text, older than TransactionDate <date>` |
| yes | not printed | oldest OCR purchase date | `OCR text, TransactionDate <date> not printed, ignored` |
| no | present | `TransactionDate` | `TransactionDate field (no date in OCR text)` |
| no, but a date with its year cut off (`10-17-2`) | none | that date, year completed within the past year | `OCR text with the year cut off, completed as <year>` |
| no | none | no date | `none` |

The model's `TransactionDate` counts only when its text shows the year (four digits, or the last
two): OCI turns a cut-off `10-17-2` into 2002-10-17, which is ignored.

"Purchase date" means a plausible date (2000 to today) on a line that is not about an
unrelated date. `DateFinder.isUnrelated` skips lines with words such as `member`, `since`,
`last visit`, `valid`, `thru`, `until`, `expires`, `returns`, `offer` or `rx`.

## 2. Rotations and retries

```mermaid
stateDiagram-v2
    [*] --> Call: orientation 0
    Call --> Choose: OCI answered
    Call --> Wait: temporary error, retries left
    Wait --> Call: same orientation
    Call --> NoDate: other error, or retries used up
    Choose --> Found: date
    Choose --> NoDate: no date
    NoDate --> Call: next orientation (180, 90, 270)
    NoDate --> NotFound: no orientation left
    Wait --> NotFound: interrupted
    Found --> [*]
    NotFound --> [*]
```

| Rule | Value |
|---|---|
| Orientation order | 0, 180, 90, 270 degrees (upside-down photos are the most common problem) |
| Temporary errors | HTTP 429, 5xx, and errors with no HTTP status (network, timeout) |
| Retries per orientation | 2, after waiting 1 s and then 3 s |
| Jitter | real runs add up to half of each wait at random (1 to 1.5 s, then 3 to 4.5 s), so receipts running in parallel that get throttled together don't retry at the same instant; the offline tests record the exact 1 s and 3 s |
| Other errors (e.g. HTTP 400) | not retried; the orientation counts as "no date" |
| Stop condition | the first orientation that yields a date |
| `calls` | every OCI request, retries included: 1 at best, 12 at worst (4 orientations x 3 tries) |
| `errors` | one line per failed request: orientation, attempt, HTTP status or exception |
| Not found | the result describes the original orientation (its OCR lines; `source` is `none` or `OCI error`) |

## 3. Per-orientation outcomes (the test alphabet)

Each orientation ends in one of 10 outcomes. Each outcome fixes the scripted OCI answers,
the number of requests, the errors and the waits.

| Outcome | Finds a date | Requests | Errors | Waits |
|---|---|---|---|---|
| OCR and model agree | yes | 1 | 0 | – |
| OCR older than model | yes | 1 | 0 | – |
| Model date not printed | yes | 1 | 0 | – |
| OCR only | yes | 1 | 0 | – |
| Model only | yes | 1 | 0 | – |
| Throttled once, then OCR | yes | 2 | 1 | 1 s |
| Nothing | no | 1 | 0 | – |
| Only unrelated dates | no | 1 | 0 | – |
| Server error three times | no | 3 | 3 | 1 s, 3 s |
| Bad request | no | 1 | 1 | – |

## 4. Paths

A path is a run of "no date" outcomes, then either one "date" outcome or the end of the
orientations. `ExtractorPathsTest.everyPath` generates all of them:

```
6 date outcomes x (1 + 4 + 16 + 64) no-date prefixes   = 510 paths that find a date
4 no-date outcomes ^ 4 orientations                    = 256 paths that find nothing
                                                         766 paths
```

For every path, the oracle checks:

1. **Date:** the purchase date if the last outcome finds one, otherwise none.
2. **Calls:** the sum of the outcomes' requests.
3. **Orientations sent, in order:** one entry per request, from an order written into the
   test (0, 180, 90, 270), not read from the code under test.
4. **Waits:** the outcomes' waits, in order.
5. **Errors:** the sum of the outcomes' errors.
6. **Source:** ends with `(after rotating N degrees)` exactly when the date came from a
   later orientation. When nothing is found, it is `OCI error` if the first orientation
   failed, otherwise `none`.
7. **No extra calls:** every scripted answer is used, and an unscripted call fails the test.

Named tests cover the readable cases: an upright receipt, an upside-down one found on the
second call, throttling, a bad request, a network error, nothing found, the 12-request
worst case, an interrupted wait, and the known limit below.

## 5. Many receipts at once

`BatchExtractor.run` takes a list of PDFs and runs the single-receipt machine above on each,
several at the same time. The CLI uses it for several PDFs or a folder, and
`ReceiptDateExtractorIT` uses it to send every PDF to OCI before its tests check the results.

| Rule | Value |
|---|---|
| Concurrency cap | `-Dreceipts.concurrency=N`, default 8 (measured below); must be 1 or more (1 runs one receipt at a time) |
| Workers | a fixed pool of N threads (fewer when there are fewer receipts); each runs one receipt at a time |
| OCI calls in flight | at most N, retries included, because each receipt still tries its orientations and retries one after another |
| OCI client | one `AIServiceDocumentClient` shared by all workers (OCI SDK clients are thread-safe); one shared `DateFinder` (immutable) |
| Order | results come back in input order, however the calls finish; a folder gives its `*.pdf` files sorted by name, not subfolders |
| Failures | a receipt that throws (an unreadable file, say) gets a result carrying the error; the other receipts are not affected. The CLI exits with code 1 when any receipt failed |
| Live progress | as each receipt finishes, success or failure, one line prints at once: `[ 3/12]   12.4 s  receipt1.pdf  date=2026-01-15 calls=1 check=BALANCED`, or `FAILED: <error>`. The counter and the time since the start come from `BatchExtractor.Progress` |
| Progress order | completion order, so the counter always goes 1, 2, ... total while file names come in whatever order OCI answers |
| No interleaving | progress reports run one at a time under a lock, so two workers finishing together never mix their lines |
| A broken report | if the progress listener throws, the receipt's result is kept anyway |
| Output | the CLI prints a start line, the live progress lines, then each receipt's full details in input order and one summary line (a single PDF prints only its details). The IT prints a start line, the progress lines and the total time, then its tests' own lines in file order |

### Choosing the cap (2026-11-29)

The default was 4 until a real run of 28 receipts (`mvn verify`) compared it with 8:

| Cap | Wall time | Average OCI call | Failed calls |
|---|---|---|---|
| 4 | 89.1 s | 11.2 s | 0 |
| 8 | 56.6 s | 13.8 s | 0 |

At 8, the whole run took 37% less time, but each OCI call got about 23% slower, so OCI slows
down under load and doubling the workers does not halve the time. There was no throttling
(HTTP 429) at either cap, so the default is now 8. Going higher should give less each step;
measure again before raising it, and lower it if 429 errors appear.

`BatchExtractorTest` checks this offline with stubbed work (13 tests):

| Test | Checks |
|---|---|
| `neverRunsMoreThanTheCapAtOnceAndDoesReachIt` | 20 receipts at cap 4: exactly 4 in flight at the peak; the first 4 wait for each other, so the test proves they overlap |
| `capOfOneRunsOneAtATime` | cap 1 never has 2 in flight |
| `resultsComeBackInInputOrderWhateverFinishesFirst` | later receipts finish first, yet results keep input order |
| `oneFailingReceiptDoesNotAffectTheOthers` | receipt 4 of 8 throws; it carries that error and the other 7 succeed |
| `realExtractorRunsInParallelWithAStubbedAnalyzer` | the real `extractWithRotationRetry` on 10 receipts at cap 3 with one shared stub `Analyzer`: never more than 3 OCI calls in flight |
| `concurrencyComesFromThePropertyOrDefaultsToEight` | default 8; 0 and non-numbers are rejected |
| `progressReportsEachReceiptOnceAsItFinishesWithoutOverlap` | 12 receipts finishing in reverse order, one failing: each is reported once (the failed one too), the counter goes 1 to 12, reports follow completion order, never two at once, and all happen before `run` returns; results still keep input order |
| `aBrokenProgressReportDoesNotLoseResults` | a listener that throws on every report still leaves all 3 results |
| `progressLineShowsCounterTimeFileAndOutcome` | the exact progress line for a found date and for a failure, counter padded to the total's width |
| `queueTimeIsMeasuredWhenReceiptsWaitForAWorker` | at cap 1, the first receipt starts at once and the third waits for the two before it |
| `timingSummaryCountsFailedReceiptsByTheirRunTime` | a failed receipt has no step times, so its run time shows up as "other" in the totals |
| `emptyListGivesNoResults` | no receipts, no results |
| `folderGivesItsPdfsSortedByName` | a folder gives its PDFs (any case of `.pdf`) sorted by name, skips other files and subfolders, and a file argument is kept as is |

### Where the time goes

Before tuning anything, each receipt measures its time-intensive steps (`Timings`). All
times are in milliseconds, shown as `ms` below one second and `s` above.

| Step | What is timed |
|---|---|
| `queued` | waiting for a free worker before the receipt starts; only in batch runs, and not part of the receipt's own time |
| `read` | reading the PDF file |
| `oci` | every `analyzeDocument` call, failed ones too, each also listed with its orientation, try number and time. A call covers the SDK building the request (the PDF goes inline, base64), the network and OCI's own work |
| `rotate` | PDFBox re-writing the PDF rotated, for orientations after the first |
| `wait` | retry waits after temporary errors, jitter included |
| `parse` | reading the date, items and subtotal out of OCI's answer (`extract`) |
| `other` | the receipt's total time minus the steps above |

Where it is printed:

- **Live line:** each progress line ends with `time 6.4 s = oci 6.2 s (1 call) + rotate 0 ms + wait 0 ms + parse 31 ms + read 1 ms + other 168 ms; queued 0 ms`. A failed receipt shows only its run time and queue time.
- **Details:** the CLI adds a `Time:` line and one line per OCI call to each receipt's details.
- **Summary:** the CLI and the IT end with each step added up over all receipts, with its share of the summed receipt time, the queue time, and the OCI call count, failures and average, fastest and slowest answer. Summed receipt time is more than the wall time when receipts run in parallel.

`TimingsTest` checks this with a fake clock that moves only when a stub OCI call or stub
wait says so, so the times are exact:

| Test | Checks |
|---|---|
| `eachStepAndEachOciCallIsTimed` | a throttled call (4 s), a 1 s wait, a no-date answer (3 s) and a rotated call with a date (5 s) give oci 12 s, wait 1 s, total 13 s and the three calls in order |
| `nothingFoundStillReportsTheTimeSpent` | four orientations and no date still report 4 calls and their time |
| `realClockMeasuresSomethingForRotationAndParsing` | with the real clock, the total covers the measured steps |
| `lineAndDetailsFormat` | the exact live line and per-call lines |
| `summaryAddsUpStepsAndGivesCallStatistics` | the exact summary for two receipts |
| `formatSwitchesFromMillisecondsToSecondsAtOneSecond` | `999 ms`, then `1.0 s` |

Object Storage and the asynchronous batch API are out of scope: with this few receipts, the
person chose to keep the synchronous inline call.

## 6. Do the tests catch bugs?

The code was broken on purpose and the path tests rerun:

| Deliberate bug | Path tests failing |
|---|---|
| Retry every error, including HTTP 400 | 446 of 775 |
| Try orientations in the order 0, 90, 180, 270 | 763 of 775 |

## 7. Evidence from real receipts (2026-11-28)

All 12 real sample PDFs (3 receipts x 4 orientations) pass with the current extractor. The
model's `TransactionDate` agreed with the OCR text on every one. 2 of the 12 needed a second
call after rotating 180 degrees, and none needed a third. The real samples are private and
are not in this repository.

On 2026-11-29, running the same 12 PDFs 4 at a time took 42.8 s, against 137.5 s one at a
time, and all of them still passed.

## 8. Known limits

- **A plausible but wrong date stops the rotations.** If the first orientation's garbled text
  happens to parse as a date, the extractor returns it and never rotates.
  `aWrongButPlausibleDateStopsTheRotations` documents this. A fix would need a confidence
  signal, such as OCI's line confidence or agreement with `TransactionDate`.
- **An OCR misread can win.** Since the OCR text is the source of truth, a digit misread
  into an older date beats a correct `TransactionDate`.
- **The SDK may retry too.** The OCI Java SDK can retry some errors itself, so the
  extractor's retries likely start after the SDK gives up. The scripted tests do not cover
  the SDK's own retries.
- **One slow receipt sets the floor.** Parallelism is across receipts, not across one
  receipt's orientations, so a receipt that needs all four orientations (or long retry waits)
  takes as long as before, and a batch can't finish sooner than its slowest receipt.
