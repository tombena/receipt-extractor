# Items and subtotal

The extractor returns every item on the receipt with its amount, the subtotal, and a flag that
says whether the items add up to the subtotal. Tax, tip, fees and the grand total are out of
scope for now.

## 1. What is returned

| Field | Meaning |
|---|---|
| `items` | One entry per item line: name, quantity, unit price, line total. A discount or coupon is an item with a **negative** line total. Quantity and unit price are empty when the receipt doesn't print them and they can't be worked out. |
| `itemsSum` | Sum of the line totals, discounts included, in exact cents (`BigDecimal`, never floating point). |
| `subtotal` | The printed subtotal, or empty. |
| `check` | `BALANCED`: items sum equals the subtotal to the cent. `UNBALANCED`: both known and different; `gap` = subtotal − items sum. `INCOMPLETE`: no items, or no usable subtotal. |
| `notes` | Anything ignored or worked out, one line each. |

The check is a flag only: it never throws and never hides the other results.

## 2. How the values are chosen (`ItemFinder`)

OCI's receipt model is the main source, and the OCR text is the cross-check, the same way as for
the date.

- **Printed rows** (`Rows`). OCI returns a label and its price as separate OCR lines. On an
  upside-down photo it lists them bottom-up, with each price before its label. So labels and prices
  are paired by their position on the page, not by line order. Each line's polygon gives its
  reading direction, and their average gives the page's text direction, so this works at any
  rotation. Lines on the same row (within half a line height) are joined. Without positions, as
  in the offline text tests, a price on its own line joins the label line above it. On a tilted
  photo the price column can sit half a row off its labels; rows that alternate label, price,
  label, price are then paired, each price taking the label on the side with the smaller gaps.
  When the whole price column sits a row off (a skewed photo), the price lines are shifted back
  first, and rows never span more than half the usual distance between text rows. A
  price OCI read upside down (`S9'h$`) is turned back into `$4.65`.

- **Items** come from OCI's `Items` field (`ItemName`, `ItemQuantity`, `ItemPrice`,
  `ItemTotalPrice`). With no line total, it is unit price × quantity. With a quantity and no
  unit price, the unit price is line total ÷ quantity when that divides evenly to the cent. An
  item with no amount is skipped. When OCI's line total isn't printed but its quantity × unit price
  is (or a `2 @ 6.49` line is), the product is used. Otherwise an item whose amount isn't in the
  OCR text is kept, with a note.
  An item OCI gives no name takes the printed label on its row, or the row above when its row is
  a quantity line such as `2 @ 11.50`.
- **Items OCI missed.** A priced row below OCI's first item (or anywhere from the top of the page,
  when OCI gives no item with an amount) and above the first subtotal, tax,
  fee, service charge or total row is added as an item, with a note, unless it is already an
  item or a discount. Its quantity and unit price come from `2 @ 11.50` or a quantity column.
  Nothing is added when OCI's items already equal a printed subtotal. Rows that are not added:
  a rate line (`$2.45 @ 2.0%`), a label holding another amount, a negative amount without a
  discount word (a modifier such as `($0.75)`), and a symbol-marked row repeating an item.
  A row marked `*#` (`*#Food $26.50`) ends the items, for checks that print no Subtotal label.
- **Discounts.** An OCI item named like a discount (`Coupon`, `Discount`, `Promo`, `Savings`,
  `Markdown`, `% off`) is made negative. A printed discount line that OCI did not list is added
  as a negative item, if it comes above the last printed subtotal and isn't a summary
  (`TOTAL SAVINGS`, `You saved`, `Discounts Sub-Total`). Amounts printed `-1.00`, `(1.00)` and
  `1.00-` are all read as negative.
- **Subtotal candidates.** These are every printed line labelled `Subtotal`, `Sub-Total` or
  `Sub Total` (but not tax, discount or savings subtotals), plus OCI's `Subtotal` fields. An OCI
  value that isn't printed anywhere is ignored.
- **Choosing the subtotal.** A candidate equal to the items sum wins (`BALANCED`). If none
  matches, a printed `0.00` is ignored when there are items, because tills misprint it (seen on a
  real receipt: a `Food Sub-Total` equal to the items, then `Sub-Total 0.00`). Otherwise the last nonzero
  subtotal printed is used (`UNBALANCED`). If no subtotal is printed, the result is `INCOMPLETE`.

## 3. How it is tested

| Test | What it covers | Cost |
|---|---|---|
| `RowsTest` | Pairing labels and prices by position on a page photographed at 0, 90, 180 and 270 degrees | `mvn test` |
| `SavedOciResponseTest` | Real OCI responses for 3 generated receipts (`src/test/resources/oci/`): upside down with an item OCI missed and an item without a name; items with no amounts; a price column a row off its labels | `mvn test` |
| `AmountsTest` | Reading amounts: `$`, thousands separators, the three negative styles, and things that are not amounts (times, dates, phone numbers, SKUs, reference numbers) | `mvn test` |
| `ItemFinderTest` | One test per layout: balanced, unbalanced, misprinted 0.00, only 0.00, subtotal not printed, OCI subtotal not printed, discounts from OCI and from OCR, savings summary, quantity and unit price | `mvn test` |
| `GeneratedTextItemsTest` | All 81 pairwise generated cases × 5 seeds (405 receipts), with four simulated OCI answers. One reads everything. One misses the discount and the subtotal. One leaves out an item and the first item's name. One names a single item with no amount. In the last three, the OCR text has to supply what is missing. Item names are checked too. | `mvn test` |
| `RealCapturesTest` | OCI responses saved from the real receipts by `DumpOciResult`, checked against `real-samples/expected-items.csv` and `expected-dates.csv`. Offline, skipped on a fresh clone. | `mvn test` |
| `ReceiptDateExtractorIT` | Real or generated PDFs through OCI, checked against `expected-items.csv` in the same folder. Each PDF is sent once per run, shared with the date test. | OCI |

The generator has three new model variables for this (see `docs/receipt-generator.md`):
`itemLayout` (name + amount, quantity column, `2 @ 2.99` line), `discountStyle` (none, `-1.00`,
`(1.00)`, `1.00-`, plus a `TOTAL SAVINGS` line below the total) and `subtotalStyle` (one
subtotal; `Food Sub-Total` then `Sub-Total`; a misprinted `Sub-Total 0.00`). Since 2026-11-30 a
generated receipt always prints a subtotal, so every demo receipt can be checked to the cent; the
`INCOMPLETE` path (no subtotal printed) is covered by `ItemFinderTest` and real receipts instead.

A quick mutation check showed these tests catch real mistakes. Turning off the OCR discount
lines failed 365 of 425 generated receipts, and turning off "the subtotal that matches the
items wins" failed 300.

## 4. Results so far (2026-11-28)

- **Real receipts (3, OCI):** OCI read every item and subtotal correctly. All three are
  `BALANCED` and match the values read by eye. On the receipt with the misprinted `Sub-Total
  0.00`, OCI returned both subtotals (the real one and 0.00), and the one that matches the items
  was chosen. OCI gave `ItemQuantity` only where a quantity column is printed, and never
  `ItemPrice`.
- **Generated text (offline):** all 425 receipts pass with all three simulated OCI answers.
- **Generated receipts (5, OCI, cases 0 to 4 of seed 42):** all 5 dates were right, and 4 of 5
  item checks passed. Case 3 failed. It is an upside-down photo, and OCI listed its lines
  bottom-up with each price first, left out one item and the discount, and gave one item no name.
  Pairing by line order matched the discount label with the missing item's price, so the result
  had 4 items, one of them a -8.00 discount. The fixes were rows by position, names from the
  printed row, and adding items OCI missed. The saved response is now an offline test.
- **Side effect:** the new generator cases exposed a date bug (bug 10 in `bugs-seen-so-far.md`).
- **Real receipts 4 to 19 (2026-11-29, OCI):** 16 more restaurant, café and store receipts. The
  first run failed 6: one date and 5 item counts. Four item failures came from the added-items
  step being too eager (modifier prices, a tax-rate line, summary lines on checks with no
  Subtotal label); one from a price column half a row off its labels with a price read upside
  down; the date from a date split into two overlapping OCR pieces (bugs 11 to 15). After the
  fixes, all 19 saved responses give the expected items and dates offline. Two hotel checks
  print no subtotal, so they are `INCOMPLETE` by design; a printed `Delivery Charge` line counts
  as an item (owner's choice).

## 5. Known limits

- **A line OCI's OCR leaves out can't be found.** On one skewed generated photo the OCR text has
  no trace of one item line; with no printed subtotal, the result is `INCOMPLETE` and the missing
  item goes unnoticed.
- **OCI discount behavior is untested.** None of the 19 real receipts has a discount, so it is
  still unknown whether OCI lists discounts as items, with what sign, or not at all. Both cases
  are handled, but only simulated so far.
- **Modifiers.** A priced modifier line (`Add Bacon 2.00`) counts as an item only if OCI lists
  it. If OCI folds it into the parent item's amount, the sum still balances.
- **Generated discounts are always one line.** Several discounts, per-item member savings, and
  voids or comps are not generated yet.
