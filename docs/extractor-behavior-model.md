# Extractor behavior model

Step 3 of model-based testing. It models how `ReceiptDateExtractor` behaves for one receipt
PDF, as a small state machine, and tests every path through it offline, with OCI replaced
by scripted answers.

Code: `ReceiptDateExtractor.extractWithRotationRetry` and `ReceiptDateExtractor.choose`.
Tests: `src/test/java/receipts/ExtractorPathsTest.java` and `ReceiptDateExtractorChooseTest.java`.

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
| no | none | no date | `none` |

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

## 5. Do the tests catch bugs?

The code was broken on purpose and the path tests rerun:

| Deliberate bug | Path tests failing |
|---|---|
| Retry every error, including HTTP 400 | 446 of 775 |
| Try orientations in the order 0, 90, 180, 270 | 763 of 775 |

## 6. Evidence from real receipts (2026-11-28)

All 12 real sample PDFs (3 receipts x 4 orientations) pass with the current extractor. The
model's `TransactionDate` agreed with the OCR text on every one. 2 of the 12 needed a second
call after rotating 180 degrees, and none needed a third. The real samples are private and
are not in this repository.

## 7. Known limits

- **A plausible but wrong date stops the rotations.** If the first orientation's garbled text
  happens to parse as a date, the extractor returns it and never rotates.
  `aWrongButPlausibleDateStopsTheRotations` documents this. A fix would need a confidence
  signal, such as OCI's line confidence or agreement with `TransactionDate`.
- **An OCR misread can win.** Since the OCR text is the source of truth, a digit misread
  into an older date beats a correct `TransactionDate`.
- **The SDK may retry too.** The OCI Java SDK can retry some errors itself, so the
  extractor's retries likely start after the SDK gives up. The scripted tests do not cover
  the SDK's own retries.
