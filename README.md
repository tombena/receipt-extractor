# receipt-extractor

Extracts the transaction date from US restaurant receipt PDFs with OCI Document Understanding.
It reads the receipt model's `TransactionDate` field and falls back to scanning the OCR text for dates.

## Code

- `src/main/java/receipts/ReceiptDateExtractor.java`: the entry point. Run it on one receipt.
  - `main` loads `~/.oci/config`, creates the client, and prints the model's raw date, the parsed date and where the date came from.
  - `analyze` sends the PDF inline in one `analyzeDocument` call, using document type RECEIPT with key-value and text extraction.
  - `extract` reads the `TransactionDate` field and falls back to `DateFinder` over the OCR lines.
- `src/main/java/receipts/DateFinder.java`: date parsing with no OCI dependency.
  - `find` returns the earliest plausible date across all OCR lines.
  - `parse` reads a single value, such as the model's `TransactionDate` text.
  - `findAll` returns every date in one line. It covers `11/26/26`, `11-26-2026`, `2026-11-26`, `Nov 26, 2026` and `26 Nov 2026`.
  - Dates are read month first, US style. Dates in the future or before 2000 are rejected.
- `src/test/java/receipts/DateFinderTest.java`: unit tests for `DateFinder`. They need no OCI access.
- `pom.xml`: the OCI SDK dependencies and the `exec:java` main class.

## Prerequisites

- Java 17+ and Maven: `brew install openjdk maven`
- A working `~/.oci/config` (check with `oci os ns get`)
- A compartment OCID (or your tenancy OCID)

## Test

```bash
mvn test
```

## Run

```bash
mvn -q compile exec:java -Dexec.args="receipt.pdf <compartment-ocid>"
```
