# Bugs seen so far

Every case so far where the extractor did not return the correct purchase date, what caused
it and how it was fixed. Most recent last. Real receipts are described only in general terms;
the examples use made-up values.

| # | Found | How it was found | Symptom | Fixed in |
|---|---|---|---|---|
| 1 | 2026-11-27 | Real receipts (OCI) | No date on an upside-down or sideways photo | `37ef704` |
| 2 | 2026-11-27 | Real receipts (OCI) | A date with a stray OCR space was not read | `37ef704` |
| 3 | 2026-11-27 | Generated receipts (offline) | An older unrelated date was returned | `a63ac9f` |
| 4 | 2026-11-27 | Generated receipts (offline and OCI) | `MON DD 'YY` dates were not read | `a63ac9f` |
| 5 | 2026-11-27 | Generated receipts (OCI) | OCI's `TransactionDate` was a date not printed on the receipt | `a63ac9f` |
| 6 | 2026-11-27 | Generated receipts (OCI) | OCI's `TransactionDate` was the later of two purchase dates | `a63ac9f` |
| 7 | 2026-11-28 | Extractor paths model (offline) | An OCI error ended the run with no date | `9e3af30` |
| 8 | 2026-11-28 | Metamorphic checks (offline) | The seconds of a time were read as the day | `3a60ef7` |
| 9 | 2026-11-28 | Metamorphic checks (offline) | ISO dates with OCR spaces were not read | `3a60ef7` |
| 10 | 2026-11-28 | Metamorphic checks (offline), new generator cases | A number before a `Mon DD, YYYY` date was read as the day | not committed yet |

---

## 1. No date on an upside-down or sideways photo

**Seen on:** one of the real restaurant receipts, in all four orientations, in the first OCI run.
The other real receipt in that run was read in every orientation.

**Cause:** OCI's OCR could not read this photo upside-down or sideways. The model's
`TransactionDate` was empty or garbled, and the OCR lines held no readable date, so the regex
fallback found nothing either. It was made worse by the test file itself: the PDF viewer had
saved a 180 degree page rotation into the "upright" copy, so even that copy was sent upside-down.

**Fix:** when no date is found, the extractor sends the PDF again rotated 180, then 90, then
270 degrees, and stops at the first orientation that gives a date (`PdfRotation`,
`extractWithRotationRetry`). 180 comes first because upside-down photos are the most common
problem. The sample files were also re-saved with the rotation their name says. Today 2 of the
12 real sample PDFs need the second call.

## 2. A date with a stray OCR space was not read

**Seen on:** the same real receipt once it was read upright. OCR returned the date with a
space next to a separator, like `10 /09/ 2026`.

**Cause:** the numeric date pattern allowed no spaces.

**Fix:** `DateFinder` allows one optional space around each `/`, `-` or `.`. Unit test:
`toleratesOcrSpacesAroundSeparators`.

## 3. An older unrelated date was returned

**Seen on:** 45 of 380 generated receipts in the offline tier, for example a "Member since
03/12/2019" or "Last visit" line.

**Cause:** the rule is "the oldest purchase date", but the fallback took the oldest date on
any line, so an older date that has nothing to do with the purchase won.

**Fix:** `DateFinder.isUnrelated` skips lines about unrelated dates (`member`, `since`,
`last visit`, `valid`, `thru`, `until`, `expires`, `returns`, `offer`, `rx`).

## 4. `MON DD 'YY` dates were not read

**Seen on:** 35 of 380 generated receipts in the offline tier, and one generated receipt on
OCI (`case-013`). That receipt also had a later card-slip date in another format, and OCI
returned no `TransactionDate`, so the extractor returned the later slip date.

**Cause:** the month-name pattern did not accept a year written as an apostrophe and two
digits, like `MAR 04 '26`.

**Fix:** `'YY` years are read, with a straight or curly apostrophe.

## 5. OCI's `TransactionDate` was a date not printed on the receipt

**Seen on:** one generated receipt on OCI (`case-001`). OCI returned the text `05'11` as the
date, which appears nowhere on the receipt, and the extractor trusted it.

**Cause:** the extractor used the model's `TransactionDate` first and the OCR text only as a
fallback.

**Fix:** the OCR text is now the source of truth (`ReceiptDateExtractor.choose`). The
`TransactionDate` is only cross-checked against it, and used alone only when no date is
printed. The result's `source` says when the model's date was ignored.

## 6. OCI's `TransactionDate` was the later of two purchase dates

**Seen on:** one generated receipt on OCI (`case-006`): a check opened before midnight, with a
card slip printed after midnight. OCI picked the slip's date, the day after the purchase.

**Cause:** same as 5, the model's field was trusted.

**Fix:** same as 5: the oldest purchase date printed in the OCR text wins.

On the 19 generated receipts run through OCI, its `TransactionDate` was wrong or missing on 4.

## 7. An OCI error ended the run with no date

**Found by:** the extractor paths model in step 3, before it happened on a real run. Any OCI
exception, such as throttling (HTTP 429) or a network timeout, ended the extraction at once,
even when a retry or another orientation could have found the date.

**Fix:** temporary errors (HTTP 429, 5xx, no HTTP status) are retried twice, after 1 s and
then 3 s. Other errors, or a third failure, count as "no date" for that orientation and the
next one is tried. The result lists every error and counts every request. All 766 paths are
tested in `ExtractorPathsTest`.

## 8. The seconds of a time were read as the day

**Seen on:** generated receipt text reprinted in another format by the metamorphic checks
(MR1). `15:51:23  Jul 25, 2026` was read as 2025-07-23.

**Cause:** the day-month-year pattern (for `25 Jul 2026`) matched `23 Jul 25`: the seconds as
the day, and the day as a two-digit year.

**Fix:** a day can't follow a colon or a digit. Unit test: `timeBeforeMonthNameDateIsNotADay`.

## 9. ISO dates with OCR spaces were not read

**Seen on:** generated receipt text with OCR-style spacing from the metamorphic checks (MR6).
`2026 -03 -27` was not read, and on a receipt with two dates the later card-slip date was
returned.

**Cause:** the ISO pattern allowed no spaces, unlike the numeric one after bug 2.

**Fix:** one optional space around each hyphen. Unit test: `isoToleratesOcrSpaces`.

## 10. A number before a month-name date was read as the day

**Seen on:** generated store receipts whose header reads `Store 245  Reg 1   Sep 20, 2026`.
These cases appeared when the item variables were added to the generator, which changed the
pairwise list. `Sep 20, 2026` was also read as `1 Sep 20`, which gave 2020-09-01, the older
date, so it won.

**Cause:** the day-month-year pattern (for `20 Sep 2026`) matched `1 Sep 20`: the register
number as the day, and the day as a two-digit year.

**Fix:** a day-month-year match is skipped when its month starts a month-day-year date.
Unit test: `numberBeforeAMonthDayDateIsNotADay`.

---

## Still open

These can still give a wrong date. They are known, documented, and not fixed yet:

- **A plausible but wrong date stops the rotations.** If garbled text on the first orientation
  happens to parse as a valid date, the extractor returns it and never rotates. Fixing it needs
  a confidence signal, such as OCI's line confidence or agreement with `TransactionDate`.
  Documented by `aWrongButPlausibleDateStopsTheRotations`.
- **An OCR misread can win.** Since the OCR text is the source of truth, a digit misread into an
  older date beats a correct `TransactionDate`.
