# Bugs seen so far

Every case so far where the extractor did not return the correct purchase date, or (from bug 11)
the correct items, what caused it and how it was fixed. Most recent last. Real receipts are described only in general terms;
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
| 11 | 2026-11-29 | Real receipts (OCI) | Modifier prices such as `($1.00)` were added as discounts | not committed yet |
| 12 | 2026-11-29 | Real receipts (OCI) | A tax-rate line was added as an item | not committed yet |
| 13 | 2026-11-29 | Real receipts (OCI) | With no Subtotal label, summary lines and a service charge were added as items | not committed yet |
| 14 | 2026-11-29 | Real receipts (OCI) | A price column half a row off its labels, and a price read upside down, lost an item | not committed yet |
| 15 | 2026-11-29 | Real receipts (OCI) | A date OCR split into two overlapping pieces was not read, and a yearless `TransactionDate` won | not committed yet |
| 16 | 2026-11-30 | Generated demo receipts (OCI) | No items found when OCI listed items without amounts, or none | not committed yet |
| 17 | 2026-11-30 | Generated demo receipts (OCI) | A price column a whole row off its labels paired prices with the wrong labels | not committed yet |
| 18 | 2026-11-30 | Generated demo receipts (OCI) | A date with its year cut off by OCR became 2002 | not committed yet |
| 19 | 2026-11-30 | Generated demo receipts (OCI) | OCI's misread line total was kept although `2 @ 6.49` was readable | not committed yet |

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

## 11. Modifier prices were added as discounts

**Seen on:** a real bakery receipt. Each item is followed by an informational topping line such
as `Walnut Crumble ($0.75)` whose price is already inside the item's price.

**Cause:** the step that adds priced rows OCI missed read `($0.75)` as a negative amount and
added it as an item, so the sum fell short of the subtotal.

**Fix:** nothing is added when OCI's items already equal a printed subtotal, and a negative
amount is added only when its label reads like a discount. Unit tests:
`modifierPricesInParenthesesAreNotDiscounts`, `negativeModifierIsNotAddedEvenWhenItemsDoNotBalance`.

---

## 12. A tax-rate line was added as an item

**Seen on:** a real store receipt with no subtotal, whose tax line prints its base and rate as
`$2.45 @ 2.0%   0.05` (made-up values), with the word Tax in another column.

**Cause:** the label holds no summary word, so the row looked like an item OCI missed.

**Fix:** a row whose label holds a rate (`@ 2.0%`) or another amount (other than a `2 @ 3.25`
quantity line) is not added. Unit test: `taxRateLineIsNotAnItem`.

---

## 13. With no Subtotal label, summary lines were added as items

**Seen on:** two real hotel room-service checks. They print no `Subtotal`; below the items come
`*#Food $26.50`, `*#Delivery Charge $4.00` (repeating the delivery charge item) and
`20% Room Service Charge` (made-up values).

**Cause:** the added-items step stops at the first subtotal, tax or total row, which here comes
after all three summary lines.

**Fix:** a row starting with two or more `*`/`#` marks ends the items, a marked row repeating an
item is skipped, and `service charge` ends the items. A row equal to the sum of the items above
was tried as a running-total signal and dropped: generated receipts showed that item prices add
up to each other too often (`2.99 + 3.00 = 5.99`). Unit tests: `runningTotalEndsTheItemList`,
`missedItemEqualToTheItemsAboveIsStillAnItem`.

---

## 14. A shifted price column and an upside-down price lost an item

**Seen on:** a real, slightly tilted bakery receipt. Every price sits about half a row above its
label, and OCI read one price on a curled spot upside down: `S9'h$` for `$4.65` (made-up value).

**Cause:** with the offset, each label and each price formed a row of its own, so the price
OCI missed had no label next to it; and `S9'h$` is not an amount. The sum fell short.

**Fix:** rows that strictly alternate label, price, label, price (two pairs or more) are
paired, each price joining the label on the side with the smaller gaps. A line whose box runs
against the page's reading direction is turned back (`E`→`3`, `'`→`.`, `6`↔`9` and so on)
when that gives an amount. Unit tests: `priceColumnHalfARowAboveItsLabelsIsStillPaired`,
`amountReadUpsideDownIsTurnedBack`.

---

## 15. A date split into two overlapping pieces was not read

**Seen on:** a real, creased café receipt printing a `M/D/YY` date (made-up example:
`4/2/27`). OCI's OCR returned `4/2` and `2/27` as two lines whose boxes overlap, and its
`TransactionDate` was `2/27`, with no year.

**Cause:** neither piece is a full date, so no date was found in the OCR text and the
extractor fell back to OCI's `TransactionDate`, a wrong date.

**Fix:** two lines on the same row whose boxes overlap are joined, keeping the shared
characters once (`4/2` + `2/27` = `4/2/27`), and the joined text is searched for dates too.
Unit test: `textSplitIntoTwoOverlappingLinesIsJoined`.

---

## 16. No items found when OCI gave none with an amount

**Seen on:** 3 of 20 generated demo receipts. OCI listed one item name with no amount, or a
nameless item with no amount, or no `Items` at all. The receipts print every item clearly.

**Cause:** items OCI missed were searched for only below OCI's first item found on the page.
With no OCI item that has an amount, there was no starting row, so nothing was searched. This was
the known limit "missed items are found only after OCI's first item".

**Fix:** when OCI gives no item with an amount, the search starts at the top of the page and
still stops at the first subtotal, tax or total row. Unit tests: `itemsAreFoundWhenOciGivesNoAmounts`,
`itemsAreFoundWhenOciListsNone`; saved response: `itemsComeFromThePrintedRowsWhenOciGivesNoAmounts`;
and a fourth simulated OCI answer in `GeneratedTextItemsTest` that names one item with no amount.

---

## 17. A price column a whole row off its labels

**Seen on:** a generated demo receipt photographed sideways at an angle. Every price sits one row
above its label, and the line boxes are taller than the distance between rows, so neighbouring
rows ran together. `Instant Savings` and `Sales Tax` became one row, and the tax was read as the
discount.

**Cause:** rows are lines within half a line height of each other. With a whole-row offset, each
price is nearest the wrong label; with tall boxes, half a line height spans two rows.

**Fix:** when the prices are clearly off their labels (a shift lines up more of them and halves
the total distance), the price lines are shifted by that amount before rows are formed; and the
row tolerance is never more than half the usual distance between text rows. Saved response:
`priceColumnOneRowOffIsPairedWithTheRightLabels`.

**Still failing on that receipt:** OCI's OCR left out a whole item line (`Spicy Miso Ramen 16.00`)
and the minus of `0.50-`, so the items there can't add up. The result is `INCOMPLETE`, since no
subtotal is printed.

---

## 18. A date with its year cut off became 2002

**Seen on:** a crumpled, sideways generated store receipt printing `Date: 10-17-2026`. OCR read
`10-17-2`, so no full date was in the text; OCI's `TransactionDate` text was also `10-17-2`, and
its date value 2002-10-17, which was returned.

**Cause:** the model's date value was trusted even though its text has no year.

**Fix:** the model's date counts only when its text shows the year (four digits or the last
two). As a last resort, a numeric date whose year is cut short (`10-17-2`, `10/17/202`) is
completed with the latest year that starts with those digits and keeps the date within the past
year. Unit tests: `showsYearNeedsTheYearDigits`, `cutOffYearIsCompletedWithinThePastYear`;
saved response: `cutOffYearAndMisreadLineTotal`.

---

## 19. OCI's misread line total was kept

**Seen on:** the same receipt. It prints `TRAIL MIX DLX` / `2 @ 6.49   12.98`; OCR read the total as
`12`, and OCI gave quantity 2, unit price 6.49 and line total 12.00. The sum fell 0.98 short.

**Cause:** an OCI total that is not printed was kept as it is.

**Fix:** when OCI's total isn't printed but quantity × unit price is, or the `2 @ 6.49` line is,
the product is used, with a note. Unit tests:
`misreadOciTotalIsReplacedByQuantityTimesUnitPriceWhenThatIsPrinted`,
`misreadOciTotalIsReplacedWhenTheQuantityLineIsPrinted`.

---

## Still open

These can still give a wrong date. They are known, documented, and not fixed yet:

- **A plausible but wrong date stops the rotations.** If garbled text on the first orientation
  happens to parse as a valid date, the extractor returns it and never rotates. Fixing it needs
  a confidence signal, such as OCI's line confidence or agreement with `TransactionDate`.
  Documented by `aWrongButPlausibleDateStopsTheRotations`.
- **An OCR misread can win.** Since the OCR text is the source of truth, a digit misread into an
  older date beats a correct `TransactionDate`.
