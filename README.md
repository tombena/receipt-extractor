# receipt-extractor

Extracts the transaction date from US restaurant receipt PDFs with OCI Document Understanding.
It reads the receipt model's `TransactionDate` field and falls back to scanning the OCR text for dates.

## Code

- `src/main/java/receipts/ReceiptDateExtractor.java`: the entry point. Run it on one receipt.
  - `main` loads `~/.oci/config`, creates the client, and prints the model's raw date, the parsed date and where the date came from.
  - `analyze` sends the PDF inline in one `analyzeDocument` call, using document type RECEIPT with key-value and text extraction.
  - `extract` reads the `TransactionDate` field and falls back to `DateFinder` over the OCR lines.
  - `extractWithRotationRetry` resends the PDF rotated 180, 90 and 270 degrees when no date is found. OCI can miss text on upside-down or sideways photos, and each retry costs one more transaction.
- `src/main/java/receipts/PdfRotation.java`: rotates a PDF's pages in memory with PDFBox, for the retries.
- `src/main/java/receipts/DateFinder.java`: date parsing with no OCI dependency.
  - `find` returns the earliest plausible date across all OCR lines.
  - `parse` reads a single value, such as the model's `TransactionDate` text.
  - `findAll` returns every date in one line. It covers `11/26/26`, `11-26-2026`, `2026-11-26`, `Nov 26, 2026` and `26 Nov 2026`.
  - Dates are read month first, US style. Dates in the future or before 2000 are rejected.
- `src/test/java/receipts/DateFinderTest.java`: unit tests for `DateFinder`. They need no OCI access.
- `src/test/java/receipts/ReceiptDateExtractorIT.java`: end-to-end tests on real receipts in `samples/`, including rotated and upside-down copies. They call OCI.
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

Real receipts (calls OCI, one transaction per page). Put the PDFs in `samples/`, which is git-ignored:

```bash
export OCI_COMPARTMENT_ID=ocid1.compartment.oc1..xxxx
mvn verify
```

| File | Expected date |
|---|---|
| `receipt1.pdf`, `receipt1-rotated-left.pdf`, `receipt1-rotated-right.pdf`, `receipt1-upside-down.pdf` | 2026-11-11 |
| `receipt2.pdf`, `receipt2-rotated-left.pdf`, `receipt2-rotated-right.pdf`, `receipt2-upside-down.pdf` | 2026-11-12 |
| `receipt3.pdf`, `receipt3-rotated-left.pdf`, `receipt3-rotated-right.pdf`, `receipt3-upside-down.pdf` | 2026-11-12 |

Without `OCI_COMPARTMENT_ID` these tests are skipped, and a missing PDF is skipped rather than failed.
Use `-Dreceipts.dir=/other/folder` to read the PDFs from another folder.

## Run

```bash
mvn -q compile exec:java -Dexec.args="receipt.pdf <compartment-ocid>"
```
