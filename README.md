# receipt-extractor

Take restaurant receipts (phone photo PDF) and extract their contents (date, items, subtotal) using OCI Document Understanding API.

Here's the approach using model-based testing:

- Generator: Generate receipts based on a model. Receipt is a phone photo PDF, contains merchant, items with price, subtotal and a date (multiple possible formats). It can be rotated and contain noise (crumpled, color change, decoy dates).
    - PDF receipt
    - (PNG preview)
    - JSON listing all the fields
- Metamorpher: Alter existing real receipts (blur, dark, skew, noise, move dates).
- Extractor: Extract text from receipts (date, items, subtotal)
    - call OCI Document Understanding API to extract text
    - look for date in all the extracted text
        - skip unrelated lines (‘member since’, ‘expires’…)
        - look for given US date shapes (ISO (2026-03-04), numbers (03/04/2026, 3-4-26, 03.04.26), month first (Mar 4, 2026 or MAR 04 '26), and day first (4 Mar 2026 or 04-Mar-2026)
        - ignore dates before 2000
        - if 2 dates found, use the oldest
    - use date guessed by OCI otherwise
    - if it doesn’t work, rotate the document (180, 90, 270 degrees) and keep trying
    - extract items from the successful call. Price is on the same row as item or on the following line.
    - check if subtotal is equal to the sum of items (balanced, unbalanced or incomplete)
- Testing
    - compare extractor output with the answers (JSON files)
    - offline tests with scripted answers (API errors, no date, date found vs OCI date)

## Code

- `src/main/java/receipts/ReceiptDateExtractor.java`: the entry point. Run it on one receipt.
  - `main` loads `~/.oci/config`, creates the client, and prints the model's raw date, the parsed date and where the date came from.
  - `analyze` sends the PDF inline in one `analyzeDocument` call, using document type RECEIPT with key-value and text extraction.
  - `extract` reads the `TransactionDate` field and the OCR lines; `choose` returns the oldest purchase date in the OCR text and uses the model's date only when the text has none. The model's date can be a date that isn't printed, or the later of two purchase dates.
  - `extractWithRotationRetry` resends the PDF rotated 180, 90 and 270 degrees when no date is found. OCI can miss text on upside-down or sideways photos, and each retry costs one more transaction.
    A failed OCI call is retried twice (after 1 s, then 3 s) when the error can be temporary: throttling (429), server errors (5xx) or network errors. Other errors, or a third failure, count as "no date" and the next rotation is tried. The OCI call sits behind the `Analyzer` interface so tests can script its answers.
- `src/main/java/receipts/ItemFinder.java`: items, discounts and subtotal from OCI's `Items` and `Subtotal` fields, cross-checked against the OCR text, and the items-to-subtotal check. Discounts are negative items; when several subtotals are printed, the one equal to the items wins.
- `src/main/java/receipts/Rows.java`: joins OCR lines into printed rows by their position on the page, so each label is paired with the price beside it at any photo rotation.
- `src/main/java/receipts/Amounts.java`: dollar amounts in text as exact `BigDecimal`s, including negative styles `-1.00`, `(1.00)` and `1.00-`.
- `src/main/java/receipts/DumpOciResult.java`: debug tool that saves OCI's raw response for receipts (JSON, plus a readable field tree and OCR lines), so parsing can be tested offline. Write its output into a git-ignored folder.
- `src/main/java/receipts/PdfRotation.java`: rotates a PDF's pages in memory with PDFBox, for the retries.
- `src/main/java/receipts/DateFinder.java`: date parsing with no OCI dependency.
  - `find` returns the earliest plausible date across all OCR lines, skipping lines about unrelated dates (`member since`, `valid thru`, `return by` and similar).
  - `parse` reads a single value, such as the model's `TransactionDate` text.
  - `findAll` returns every date in one line. It covers `11/26/26`, `11-26-2026`, `2026-11-26`, `Nov 26, 2026`, `NOV 26 '26` and `26 Nov 2026`.
  - Dates are read month first, US style. Dates in the future or before 2000 are rejected.
- `src/test/java/receipts/DateFinderTest.java`: unit tests for `DateFinder`. They need no OCI access.
- `src/test/java/receipts/ExtractorPathsTest.java`: every path through the rotation and retry logic, offline. OCI is replaced by scripted answers, and the test generates all 766 combinations of per-rotation outcomes (date found in several ways, nothing found, throttled, server errors, bad request) and checks the date, the call count, the rotation order and the waits.
- `src/test/java/receipts/ReceiptDateExtractorChooseTest.java`: how the OCR dates and OCI's `TransactionDate` are combined on one call.
- `src/test/java/receipts/AmountsTest.java`, `ItemFinderTest.java`: unit tests for amounts and the items-to-subtotal logic, offline.
- `src/test/java/receipts/GeneratedTextItemsTest.java`: generated receipt text through `ItemFinder` with three simulated OCI answers, offline.
- `src/test/java/receipts/RowsTest.java`, `SavedOciResponseTest.java`: rows by position at each rotation, and a saved OCI response for a generated receipt (`src/test/resources/oci/`), offline.
- `src/test/java/receipts/RealCapturesTest.java`: saved OCI responses for the real receipts (`real-samples/oci-raw/`), checked against `real-samples/expected-items.csv`, offline. Skipped when those files are missing.
- `src/test/java/receipts/ReceiptDateExtractorIT.java`: end-to-end tests on real receipts in `real-samples/`, including rotated and upside-down copies: dates, and items and subtotal when `expected-items.csv` exists. They call OCI, once per PDF.
- `src/main/java/receipts/gen/`: the synthetic receipt generator for model-based testing (see `docs/receipt-generator.md`).
  - `ReceiptCase` holds one value per model variable; `Pairwise` picks a small set of cases that still covers every pair of values.
  - `ContentGenerator` writes the receipt text with invented merchants and numbers, and its ground truth (expected date, every printed date and its role, items, amounts).
  - `ThermalRenderer` prints it like a thermal printer; `PhotoEffects` adds basic phone-photo effects (crumples, skew, light, blur, black-and-white filter, rotation).
  - `GenerateReceipts` writes image-only PDFs, JSON ground truth, PNG previews and an `expected-dates.csv`.
- `src/test/java/receipts/gen/`: `GeneratedTextDateTest` feeds generated text straight to `DateFinder` (offline, no OCI); `PairwiseTest` checks the case selection.
- `src/test/java/receipts/MetamorphicTextTest.java`: metamorphic checks on generated receipt text (reformat, noise, reorder, extra dates, date shift, OCR spacing), offline.
- `src/main/java/receipts/meta/`: `ImageMorph` and `MorphReceipts` write changed copies of a receipt PDF (downscaled, blurred, dark, JPEG, skewed and more) with their expected dates, for OCI runs.
- `pom.xml`: the OCI SDK dependencies and the `exec:java` main class.



## Prerequisites

- Java 17+ and Maven: `brew install openjdk maven`
- A working `~/.oci/config` (check with `oci os ns get`)
- A compartment OCID (or your tenancy OCID)

## Test

Unit tests (offline):

```bash
mvn test
```

Real receipts (calls OCI, one transaction per page). Put the PDFs in `real-samples/`, which is git-ignored:

```bash
export OCI_COMPARTMENT_ID=ocid1.compartment.oc1..xxxx
mvn verify
```

The expected dates live next to the PDFs in `real-samples/expected-dates.csv`, also git-ignored, one `<file name>,<yyyy-MM-dd>` per line:

```csv
# lines starting with # are ignored
receipt1.pdf,2026-01-15
receipt1-upside-down.pdf,2026-01-15
```

Each line becomes one test. Rotated copies of the same receipt expect the same date.

Before the tests, every PDF is sent to OCI in parallel, up to 8 at once by default. Change it with `-Dreceipts.concurrency=N` (1 runs them one at a time). A progress line such as `[ 3/12]   12.4 s  receipt1.pdf  date=... calls=1 check=BALANCED  time 6.4 s = oci 6.2 s (1 call) + rotate 0 ms + ...` prints as each receipt finishes, then a table of where the time went (OCI calls, retry waits, PDF rotation, parsing, queue wait); the tests' own output then follows in file order. See `docs/extractor-behavior-model.md` section 5, and `docs/performance-improvements.md` for what each speed-up gained.

Expected items go in `real-samples/expected-items.csv`: file name, item count (discounts included), items sum, and the printed subtotal (empty when none is printed):

```csv
receipt1.pdf,2,24.50,24.50
```

To save OCI's raw responses for offline tests (one transaction per receipt):

```bash
mvn -q compile exec:java -Dexec.mainClass=receipts.DumpOciResult \
    -Dexec.args="$OCI_COMPARTMENT_ID real-samples/oci-raw real-samples/receipt1.pdf real-samples/receipt2.pdf"
```

Without `OCI_COMPARTMENT_ID` these tests are skipped, and a missing PDF or a missing `expected-dates.csv` is skipped rather than failed.
Use `-Dreceipts.dir=/other/folder` to read the PDFs from another folder.

## Generated receipts

Generate synthetic receipts with known answers into `generated/` (git-ignored). Cases come from a fixed pairwise list for the seed; `--start` walks through it run by run:

```bash
mvn -q compile exec:java -Dexec.mainClass=receipts.gen.GenerateReceipts \
    -Dexec.args="--out=generated --count=5 --start=0 --seed=42"
```

Run them through OCI with the same real-receipt test, pointed at that folder. `-DskipUTs` skips the unit tests, so a failing offline test can't stop the OCI run:

```bash
mvn verify -DskipUTs -Dreceipts.dir=generated
```

`GeneratedTextDateTest` runs in `mvn test` over every pairwise case. When it fails, its message lists the failures by variable value, which points at the cause.

## Image checks

Write 5 changed copies of a real receipt into `real-samples/morphs/` (git-ignored), with their expected dates, then run them through OCI:

```bash
mvn -q compile exec:java -Dexec.mainClass=receipts.meta.MorphReceipts \
    -Dexec.args="--source=real-samples/receipt1.pdf --out=real-samples/morphs"
mvn verify -DskipUTs -Dreceipts.dir=real-samples/morphs
```

## Run

```bash
mvn -q compile exec:java -Dexec.args="receipt.pdf <compartment-ocid>"
```

Several PDFs, or a folder of them, run in parallel (up to 8 at once, or `-Dreceipts.concurrency=N`). A progress line prints as each receipt finishes, then the full details in the order given (a folder's PDFs sorted by name) and a summary:

```bash
mvn -q compile exec:java -Dexec.args="real-samples/ <compartment-ocid>"
```
