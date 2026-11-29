# Metamorphic checks

Step 4 of model-based testing. A metamorphic check needs no new answer key: it changes a
receipt in a way whose effect on the answer is known (usually none), and checks that the
extractor's answer changes the same way. That lets the tests use receipts whose true date is
known only for the original, such as the real samples.

Code: `src/test/java/receipts/MetamorphicTextTest.java` (text), `src/main/java/receipts/meta/`
(images).

---

## 1. Text checks (offline, free)

`MetamorphicTextTest` starts from the generated receipts of step 2 (85 pairwise cases x 2
seeds, `today` = 2026-11-27). Each source receipt's `printedText` is transformed, and the
follow-up goes through `DateFinder` and `ReceiptDateExtractor.choose` with no model date, as if
OCI had read the changed text perfectly.

| Relation | Change | Expected answer |
|---|---|---|
| MR1 | Rewrite every purchase date in each of 9 US formats | same date |
| MR2 | Insert noise lines: phone numbers, check numbers, references, card expiry, older and later unrelated dates | same date |
| MR3 | Reverse, rotate or shuffle the lines | same date |
| MR4a | Add a card slip after the purchase (same day, or after midnight) | same date |
| MR4b | Add an earlier purchase date (check opened before midnight) | that earlier date |
| MR5 | Generate the same cases 40 days earlier and one year later | date moves with `today` |
| MR6 | OCR-style spaces around separators, upper and lower case, blank lines | same date |

### What they found (2026-11-28)

Two `DateFinder` bugs that the generator alone had not shown, both now fixed with a unit test
each in `DateFinderTest`:

| Relation | Failing input | Wrong answer | Cause | Fix |
|---|---|---|---|---|
| MR1 | `15:51:23  Jul 25, 2026` | 2025-07-23 | The day-month-year pattern read the seconds as a day and the day as a two-digit year | A day can't follow a colon or a digit |
| MR6 | `2026 -03 -27` | not read; a later slip date won | The ISO pattern allowed no spaces | Optional space around each hyphen |

## 2. Image checks (OCI, real samples)

`MorphReceipts` takes one PDF and writes one changed copy per transformation, plus an
`expected-dates.csv` that gives every copy the original's expected date. Copies of real
receipts stay in the git-ignored `real-samples/`.

| `ImageMorph` | Change |
|---|---|
| `DOWNSCALE_50` | half the resolution |
| `BLUR` | 5x5 box blur |
| `DARK_LOW_CONTRAST` | darker, flatter (x0.65 + 10) |
| `BRIGHT_WASHED_OUT` | brighter, flatter (x0.6 + 100) |
| `JPEG_Q15` | heavy JPEG compression |
| `SKEW_3` | 3 degree tilt |
| `CROP_TIGHT` | 2% cut from every side |
| `GRAYSCALE` | gray instead of color |
| `PAGE_2X` | same pixels on a page twice as large |

The default run uses `DOWNSCALE_50`, `BLUR`, `DARK_LOW_CONTRAST`, `JPEG_Q15` and `SKEW_3`: 5 PDFs, about 5
OCI transactions (more if a copy needs rotation retries).

```bash
mvn -q compile exec:java -Dexec.mainClass=receipts.meta.MorphReceipts \
    -Dexec.args="--source=real-samples/receipt1.pdf --out=real-samples/morphs"
mvn verify -DskipUTs -Dreceipts.dir=real-samples/morphs
```

Options: `--morphs=BLUR,PAGE_2X,...` picks transformations; `--expected=yyyy-MM-dd` gives the
date when the source folder has no `expected-dates.csv`.

A failing copy means OCI or the extractor depends on something that should not matter. The
result's `calls` also shows how close a copy came to failing: a copy that needs a rotation
retry is weaker than the original.

## 3. Known limits

- The text checks assume a perfect OCR of the changed text; they test the date logic, not OCI.
- The image checks run only on the real samples (3 receipts), so they show robustness on
  those photos, not in general.
- Nothing yet checks the model's `TransactionDate` under these changes.
