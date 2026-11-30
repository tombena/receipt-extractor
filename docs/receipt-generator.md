# Receipt generator (receipts with known answers)

Step 2 of model-based testing. It turns the input model (`docs/receipt-input-model.md`)
into synthetic receipt PDFs. Each PDF comes with its known answer, so the extractor can be
tested on many more receipts than real samples allow, and on combinations that are rare
in real life.

Everything the generator prints is invented: merchant names, addresses, phone numbers
(555 numbers), staff names, card digits and amounts. No real receipt is used as input.

Code: `src/main/java/receipts/gen/`. Tests: `src/test/java/receipts/gen/`.

---

## 1. Pipeline

One seed per receipt, so every file can be regenerated exactly.

| Stage | Class | What it does |
|---|---|---|
| 1. Pick cases | `Pairwise`, `GenerateReceipts.cases` | Greedy all-pairs selection over the model variables: every value of every variable appears with every value of every other variable at least once |
| 2. Build content | `ContentGenerator` | Writes the receipt's lines (header, items, totals, card slip, footer) and its ground truth |
| 3. Print | `ThermalRenderer` | Draws the lines like a thermal printer: monospace font, 32 or 42 characters per line, double-width totals, slightly uneven ink |
| 4. Photograph | `PhotoEffects` | Basic phone-photo simulation (section 5) |
| 5. Save | `GenerateReceipts` | Writes an image-only PDF at 72 dpi like a phone scan, a JSON ground-truth file, a PNG preview, and `expected-dates.csv` |

## 2. Case selection

`ReceiptCase` has one enum per model variable. All 15 variables together have about 279
million combinations; the pairwise list for seed 42 has **81 cases** (76 before the three item
variables were added on 2026-11-28, 85 until `subtotalStyle` lost its "none printed" value on
2026-11-30). The order is fixed for
a seed, so `--start` walks through the list run by run.

| Variable | Values | Model section |
|---|---|---|
| `dateFormat` | `MM/DD/YYYY`, `MM/DD/YY`, `M/D/YYYY`, `MM-DD-YYYY`, `Mon DD, YYYY`, `Dow Mon D, YYYY`, `DD-Mon-YYYY`, `MON DD 'YY`, ISO | 2.3 |
| `dateLabel` | none, `Date`, `Date:`, column header row above the values | 2.3 |
| `datePosition` | header right, header left, payment block, footer | 2.3 |
| `timeFormat` | `7:15 PM`, `07:15 PM`, `7:15:42 PM`, `19:15:42`, `19:15`, `7:15PM`, `7:15p` | 2.3 |
| `timeRelation` | same line after, same line before, next line, labelled `Time:` line | 2.3 |
| `dateCount` | one date; two on the same day (card slip); two across midnight | 2.3 |
| `decoy` | none, slash check number, hyphenated reference, card expiry (merchant copy), future promo date, return-by date, older unrelated date (member since / last visit), fraction in an item name | 2.4 |
| `merchantType` | restaurant, store | 2.2 |
| `paperWidth` | 32 or 42 characters | 2.2 |
| `rotation` | 0, 90, 180, 270 | 2.1 |
| `paperCondition` | flat, crumpled | 2.1 |
| `colorMode` | black-and-white filter, grayscale | 2.1 |
| `itemLayout` | name and amount; quantity column `1  Item`; `2 @ 2.99` line under the name | 2.5 |
| `discountStyle` | none; one discount line printed `-1.00`, `(1.00)` or `1.00-`; `-1.00` plus a `TOTAL SAVINGS` / `You saved` line below the total | 2.5 |
| `subtotalStyle` | one subtotal; `Food Sub-Total` (before discounts) then `Sub-Total`; `Food Sub-Total` then a misprinted `Sub-Total 0.00`. A subtotal is always printed, so every generated receipt can be balanced; receipts without one are covered by offline unit tests | 2.6 |

## 3. Content rules

- **Purchase date:** random day in the year before `--today`. Times are 7 AM to 10 PM, or
  11:30 to 11:59 PM when the second date falls after midnight.
- **Two dates:** the receipt's date is printed where the case says. A card slip adds its
  own labelled `Date` / `Time` lines in 24-hour time, 1 to 3 minutes later, or 10 to 30 minutes
  later across midnight. The expected date is the oldest purchase date.
- **Unrelated dates:** promo and return-by dates fall after the purchase. "Member since" and
  "last visit" dates fall before it. They are never the expected date.
- **Card slip:** printed when the date sits in the payment block, when there are two dates,
  or when the decoy needs one (card expiry, reference number). The card expiry only appears
  on a merchant copy, as US law requires.
- **Items and amounts:** 1 to 4 items, sometimes quantity 2. Restaurants sometimes add
  modifiers; stores add a 7-digit SKU line under each item. Tax rate is one of 0%, 4%, 6%,
  7.25%, 8.875%, 10% or 10.25%. Restaurants sometimes add a 3% card surcharge and a
  suggested-gratuity block. `Total = Subtotal + Tax + Surcharge + Tip`, always.

## 4. Ground truth

`case-NNN.json`, next to each PDF:

| Field | Meaning |
|---|---|
| `expectedDate` | The answer: the oldest purchase-related date |
| `dates` | Every printed date: its text, its value, `purchase` or `unrelated`, and where it is printed |
| `variables` | The case's value for each model variable |
| `seed` | Regenerates this exact receipt |
| `items`, `subtotal`, `taxRate`, `tax`, `surcharge`, `tip`, `total` | Known answers for later steps (items and amounts) |
| `printedText` | The exact printed lines, as a perfect OCR would return them |

`expected-dates.csv` lists `<pdf>,<expected date>` for the latest run, in the format
`ReceiptDateExtractorIT` reads.

## 5. Photo effects (deliberately basic)

| Effect | Range |
|---|---|
| Crumple | 8 to 17 crease lines (thin dark band with a highlight) plus 5 to 9 broad shading blobs |
| Background | dark (35 to 75) or mid gray (110 to 170), with a stroke texture |
| Crop | each side either tight to the paper or with a 2 to 7% margin |
| Skew | ±2 degrees |
| Light | linear gradient, 6 to 20% darker on one side |
| Blur | one 3x3 box blur |
| Noise | Gaussian, sigma 4 |
| Filter | B&W: strong contrast stretch; grayscale: mild stretch |
| Rotation | quarter turns baked into the pixels |

## 6. Test tiers

| Tier | What runs | Cost | Command |
|---|---|---|---|
| Offline | `GeneratedTextDateTest` sends `printedText` of all 81 cases x 5 seeds (405 receipts) straight to `DateFinder`; `GeneratedTextItemsTest` sends the same text to `ItemFinder` (see `docs/items-and-subtotal.md`). `PairwiseTest` checks pair coverage and determinism | Free, under a second | `mvn test` |
| OCI | Generated PDFs go through the real extractor via `ReceiptDateExtractorIT` | One OCI transaction per page, more with rotation retries | see below |

```bash
mvn -q compile exec:java -Dexec.mainClass=receipts.gen.GenerateReceipts \
    -Dexec.args="--out=generated --count=5 --start=0 --seed=42"
mvn verify -DskipUTs -Dreceipts.dir=generated
```

Each run writes `expected-dates.csv` and `expected-items.csv` (item count including discounts,
items sum, and the printed subtotal), so the OCI tier checks both.

When the offline test fails, its message counts failures by variable value; a value that
shows up in every failure is the likely cause.

## 7. Results so far (2026-11-27)

**Offline tier, before the extractor fix:** 80 of 380 generated receipts failed, from exactly
two causes. Older unrelated dates were returned (45), and the `MON DD 'YY` format could not be
read (35). Both are fixed, and all 380 now pass.

**OCI tier:** 19 generated receipts in two runs. 16 passed and 3 failed:

| Case shape | Why it failed | Fixed by |
|---|---|---|
| Two purchase dates; OCI's `TransactionDate` was a date not printed anywhere | Extractor trusted OCI's field | OCR text is now the source of truth |
| Two purchase dates across midnight; OCI picked the later card-slip date | Extractor trusted OCI's field | Oldest OCR purchase date wins |
| `MON DD 'YY` date plus a later card-slip date; OCI returned no field | Fallback could not read `'YY` | `'YY` years are read |

OCI's own `TransactionDate` was wrong or missing on 4 of the 19 generated receipts. A visual
check confirmed the ground truth of all three failed cases.

## 8. Known limits

- **Too clean.** Every generated receipt was read on the first OCI call, including rotated
  ones. Some real rotated photos need a second call. The generated receipts test the date
  logic well, but not OCR robustness. Heavier damage (fading, stronger blur, uneven
  contrast) would close the gap.
- **Two unrealistic layouts.** With a date in the payment block and two dates, both
  date blocks are stacked in the same card slip. With a footer date and two dates, the
  earlier date is printed below the later one. The answers are still correct.
- **Fonts differ by OS.** The logical `Monospaced` font maps to a different typeface on macOS
  and Linux, so the same seed renders slightly differently on each.
- **Only dates are checked so far.** Items and amounts are in the ground truth but no test
  reads them yet.
