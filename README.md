# receipt-extractor

Extracts the transaction date from US restaurant receipt PDFs with OCI Document Understanding.
It returns the oldest purchase date printed in the OCR text, cross-checked against the receipt model's `TransactionDate` field, which is used alone only when the OCR text has no date.

## Code

- `src/main/java/receipts/ReceiptDateExtractor.java`: the entry point. Run it on one receipt.
  - `main` loads `~/.oci/config`, creates the client, and prints the model's raw date, the parsed date and where the date came from.
  - `analyze` sends the PDF inline in one `analyzeDocument` call, using document type RECEIPT with key-value and text extraction.
  - `extract` reads the `TransactionDate` field and the OCR lines; `choose` returns the oldest purchase date in the OCR text and uses the model's date only when the text has none. The model's date can be a date that isn't printed, or the later of two purchase dates.
  - `extractWithRotationRetry` resends the PDF rotated 180, 90 and 270 degrees when no date is found. OCI can miss text on upside-down or sideways photos, and each retry costs one more transaction.
    A failed OCI call is retried twice (after 1 s, then 3 s) when the error can be temporary: throttling (429), server errors (5xx) or network errors. Other errors, or a third failure, count as "no date" and the next rotation is tried. The OCI call sits behind the `Analyzer` interface so tests can script its answers.
- `src/main/java/receipts/PdfRotation.java`: rotates a PDF's pages in memory with PDFBox, for the retries.
- `src/main/java/receipts/DateFinder.java`: date parsing with no OCI dependency.
  - `find` returns the earliest plausible date across all OCR lines, skipping lines about unrelated dates (`member since`, `valid thru`, `return by` and similar).
  - `parse` reads a single value, such as the model's `TransactionDate` text.
  - `findAll` returns every date in one line. It covers `11/26/26`, `11-26-2026`, `2026-11-26`, `Nov 26, 2026`, `NOV 26 '26` and `26 Nov 2026`.
  - Dates are read month first, US style. Dates in the future or before 2000 are rejected.
- `src/test/java/receipts/DateFinderTest.java`: unit tests for `DateFinder`. They need no OCI access.
- `src/test/java/receipts/ExtractorPathsTest.java`: every path through the rotation and retry logic, offline. OCI is replaced by scripted answers, and the test generates all 766 combinations of per-rotation outcomes (date found in several ways, nothing found, throttled, server errors, bad request) and checks the date, the call count, the rotation order and the waits.
- `src/test/java/receipts/ReceiptDateExtractorChooseTest.java`: how the OCR dates and OCI's `TransactionDate` are combined on one call.
- `src/test/java/receipts/ReceiptDateExtractorIT.java`: end-to-end tests on real receipts in `samples/`, including rotated and upside-down copies. They call OCI.
- `src/main/java/receipts/gen/`: the synthetic receipt generator for model-based testing (see `docs/receipt-generator.md`).
  - `ReceiptCase` holds one value per model variable; `Pairwise` picks a small set of cases that still covers every pair of values.
  - `ContentGenerator` writes the receipt text with invented merchants and numbers, and its ground truth (expected date, every printed date and its role, items, amounts).
  - `ThermalRenderer` prints it like a thermal printer; `PhotoEffects` adds basic phone-photo effects (crumples, skew, light, blur, black-and-white filter, rotation).
  - `GenerateReceipts` writes image-only PDFs, JSON ground truth, PNG previews and an `expected-dates.csv`.
- `src/test/java/receipts/gen/`: `GeneratedTextDateTest` feeds generated text straight to `DateFinder` (offline, no OCI); `PairwiseTest` checks the case selection.
- `src/test/java/receipts/MetamorphicTextTest.java`: metamorphic checks on generated receipt text (reformat, noise, reorder, extra dates, date shift, OCR spacing), offline.
- `src/main/java/receipts/meta/`: `ImageMorph` and `MorphReceipts` write changed copies of a receipt PDF (downscaled, blurred, dark, JPEG, skewed and more) with their expected dates, for OCI runs.
- `pom.xml`: the OCI SDK dependencies and the `exec:java` main class.

## Model-based testing

- `docs/receipt-input-model.md`: step 1, the variables and value ranges that describe realistic US receipts.
- `docs/receipt-generator.md`: step 2, synthetic receipt PDFs with known answers, and what they found.
- `docs/extractor-behavior-model.md`: step 3, the extractor's rotation and retry paths and how every one is tested.
- `docs/metamorphic-checks.md`: step 4, changes whose effect on the date is known, on text (offline) and on real receipt images (OCI).

## Prerequisites

- Java 17+ and Maven: `brew install openjdk maven`
- A working `~/.oci/config` (check with `oci os ns get`)
- A compartment OCID (or your tenancy OCID)

## Test

Unit tests (offline):

```bash
mvn test
```

Real receipts (calls OCI, one transaction per page). Put the PDFs in `samples/`, which is git-ignored:

```bash
export OCI_COMPARTMENT_ID=ocid1.compartment.oc1..xxxx
mvn verify
```

The expected dates live next to the PDFs in `samples/expected-dates.csv`, also git-ignored, one `<file name>,<yyyy-MM-dd>` per line:

```csv
# lines starting with # are ignored
receipt1.pdf,2026-01-15
receipt1-upside-down.pdf,2026-01-15
```

Each line becomes one test. Rotated copies of the same receipt expect the same date.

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

Write 5 changed copies of a real receipt into `samples/morphs/` (git-ignored), with their expected dates, then run them through OCI:

```bash
mvn -q compile exec:java -Dexec.mainClass=receipts.meta.MorphReceipts \
    -Dexec.args="--source=samples/receipt1.pdf --out=samples/morphs"
mvn verify -DskipUTs -Dreceipts.dir=samples/morphs
```

## Run

```bash
mvn -q compile exec:java -Dexec.args="receipt.pdf <compartment-ocid>"
```
