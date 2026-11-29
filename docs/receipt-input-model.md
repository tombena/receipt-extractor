# Receipt input model (US receipts)

Step 1 of model-based testing: the variables and value ranges that describe a realistic
US receipt PDF as it reaches `ReceiptDateExtractor`. The date is tested first; items and
amounts are modelled now so the generator does not need a redesign later.

No generator code yet. Every value carries an evidence tag:

| Tag | Meaning |
|---|---|
| **V** | Seen in the owner's private sample receipts (phone photos, 4 rotations each; not in this repo) |
| **S** | Backed by a public source (listed at the end) |
| **A** | Assumed from general knowledge of US receipts; needs confirming with more samples |
| **Q** | Open question for the owner of the real inputs |
| **C** | Confirmed by the owner of the real inputs (2026-11-27) |

## 0. Scope (confirmed, **C**)

- **Source:** the owner's own receipts. Merchants are restaurants or stores.
- **Capture:** every PDF is a phone photo of **one** receipt. Emailed e-receipts,
  flatbed scans and multi-receipt PDFs are out of scope. A single printed strip that
  carries both the sale and its card slip counts as one receipt.
- **Which date:** the expected date is the **purchase date**. When a receipt shows several
  purchase-related dates (sale header, card slip, check opened vs paid), the **oldest** of
  them wins. Unrelated dates (loyalty "member since", last visit, prescription fill date,
  return-by, offer validity) never count, even when older.
- **Handwriting:** none. No handwritten tip, total or notes on the photographed copy.
- **Geography:** anywhere in the US. Month-first dates and USD only.

---

## 2. Model variables

### 2.1 Document and capture

| Variable | Values | Tag |
|---|---|---|
| `source` | `photo_scan` (phone photo saved/converted to PDF) only | **V**, **C** |
| `pages` | 1 | **V**, **C** |
| `receipts_per_pdf` | 1 | **C** |
| `sections_per_receipt` | 1 (sale only); 2 (sale + card slip printed on the same strip) | 2 **V** |
| `image_px_long_side` | 2000 to 4000 observed; model 1000 to 5000 | **V** / **A** |
| `aspect_ratio` (h/w) | 1.6 to 3.6 observed; long receipts up to ~6 | **V** / **A** |
| `color_mode` | high-contrast B&W filter; grayscale; full colour | B&W **V**; others **A** |
| `rotation` | 0, 90, 180, 270 | **V** |
| `skew_deg` | 0 to ±10 (hand-held photo) | **A** |
| `perspective` | none; mild keystone | **A** |
| `crop` | tight to paper; background visible on 1 to 2 edges; full background | tight + partial **V** |
| `background` | none; fabric; dark table | **V** |
| `paper_condition` | flat; folded; crumpled; torn corner | crumpled, torn **V** |
| `print_fade` | none; light; heavy (old thermal paper, heat exposure) | **A** |
| `lighting` | even; shadow band; glare/hot spot | shadow band **V**; glare **A** |
| `blur` | none; slight motion/focus blur | **A** |
| `handwriting` | none | **C** |

### 2.2 Merchant and POS layout

| Variable | Values | Tag |
|---|---|---|
| `merchant_type` | restaurants: full service; fast casual / counter; coffee; bar; airport concession; food truck; hotel restaurant. Stores: convenience / airport news; grocery; pharmacy; gas station; big-box and general retail | restaurants and stores in scope **C**; full service, fast casual, concession, convenience retail **V**; the rest **A** |
| `pos_family` | Restaurants: Clover ~20%, Toast ~17%, Square ~13%, Global Payments ~11%, NCR Aloha, Oracle MICROS/Simphony, SpotOn, others. Stores: chain-specific retail POS (long receipts with SKU lines, loyalty and return-policy blocks) | restaurant shares **S** (restaurants below the top 250); store POS and layouts per family **A** |
| `paper_width` | 80 mm (about 42 to 48 chars/line); 58 mm (about 32 chars/line) | 42-char header rows on Toast **S**; widths **A** |
| `font` | monospace; condensed sans; double-width or double-height for totals/order numbers | **V**; Toast large order number "about 32 point" **S** |
| `header` | merchant name, address, phone, URL, optional logo, location code (e.g. an airport code) | **V**; Toast logo 360 px square **S** |
| `receipt_type` | guest check (open, before payment); closed/paid check; credit card slip customer copy; merchant copy; itemized receipt; reprint | guest check, closed, customer slip, reprint **V**; Toast prints merchant and/or customer copy **S** |
| `footer` | thank-you text, URL, review/survey prompt, QR code, barcode, 15-digit survey code | **V**; survey code and barcode **S** |

### 2.3 Transaction date (tested first)

| Variable | Values | Tag |
|---|---|---|
| `date_format` | `MM/DD/YYYY` | **V** (every sample) |
| | `MM/DD/YY`, `M/D/YYYY` (no leading zeros), `MM-DD-YYYY` | **A** (common on US POS) |
| | `Mon DD, YYYY`, `Wed Mar 4, 2026`, `04-Mar-2026`, `MAR 04 '26` | **A** (less common; e-receipts more often) |
| | `YYYY-MM-DD` | **A** (rare, some kiosk/terminal software) |
| | `DD/MM/YYYY` | out of scope: US only **C** |
| `date_label` | none; `Date`; `Date:`; column header on the line above | none, `Date`, header row **V** |
| `date_position` | header block right-aligned; header block left; under column header row; payment/slip block; footer | first three and slip **V**; footer **A** |
| `time_format` | `7:15 PM`, `07:15 PM`, `7:15:42 PM`, `19:15:42`; also `7:15PM`, `7:15p`, `19:15` | first four **V**; rest **A** |
| `time_relation` | same line after date; same line before date; next line; separate labelled line | **V** |
| `date_count` | 1; 2+ (receipt + slip, opened/closed, printed vs paid) | 1 and 2 **V** |
| `date_agreement` | all equal; differ by one day (check opened before midnight, paid after; slip from a later reprint) | equal **V**; differ **A**; oldest purchase-related date wins **C** |
| `other_dates` | none; unrelated past dates (`Member since 03/12/2019`, previous visit, points earned on an earlier date); unrelated future dates (`Return by`, `Offer valid thru`) | presence **A**; never the expected date **C**, see 2.4 |
| `date_value` | 2000-01-01 .. today; realistic window: last 0 to 365 days | rule from current `DateFinder`; window **A** |
| `ambiguity` | day ≤ 12 (MM/DD vs DD/MM ambiguous); day > 12 | both occur naturally; US reads month first **A** |
| `ocr_damage` | clean; one digit misread (`1`↔`7`, `0`↔`8`, `/`↔`1`); separator lost; split across a crease | **A** (crease through text **V**) |

### 2.4 Decoys (numbers that look like dates or could be parsed as one)

| Decoy | Example shape | Tag |
|---|---|---|
| Check / table numbers with a slash | `A12/1`, `40517/1`, `Table 12/4` | **V** |
| Hyphenated reference / transaction IDs | `1234-567890-12345-6789...` | **V** |
| Phone numbers | `(555) 123-4567`, `555-123-4567` | **V** |
| ZIP codes, store/till/terminal IDs, auth codes | 5 to 15 digits | **V** |
| Time with seconds | `19:15:42` | **V** |
| Card expiry `MM/YY` | allowed on the merchant copy only; FACTA forbids it on the customer copy | **S**; presence on real inputs **A** |
| Promotions and validity dates | `Valid thru 12/31/26`, `Expires 01/15/2027` (future) | **A** |
| Return-policy dates on store receipts | `Return by 12/27/2026` (future, so rejected) | **A** |
| Older unrelated dates | `Member since 03/12/2019`, `Last visit 10/02/2026`, `Rx filled 11/01/2026` | presence **A**; must not be returned **C**. Today's fallback (`DateFinder.find`, earliest date on any line) would return it, see section 6 |
| Survey / loyalty codes that embed date digits | Toast 15-digit code encodes month, day and hour | **S** |
| Fractions and ratios in item names | `1/2 Chicken`, `1/2 lb Burger`, `12/16 oz` | **A** |
| Business hours | `Mon-Fri 11-10` | **A** |

### 2.5 Items

| Variable | Values | Tag |
|---|---|---|
| `item_count` | 1 to 3 typical; up to ~30 for groups | 2 **V**; range **A** |
| `qty_style` | none; quantity column `1  Item`; `2 x Item`; `2 @ 8.99`; combined `2 Crab Cakes 17.98` vs repeated lines | column **V**; combined vs repeated **S** (Toast option) |
| `name_style` | mixed case; ALL CAPS abbreviations (`CHKN SNDWCH LG`); dotted abbreviations (`B. L. T.`) | **V** |
| `modifiers` | indented lines, priced or $0; `Add`, `No`, `Sub` | indented priced line **V**; rest **A** |
| `sku_line` | 7-digit SKU under each item (retail) | **V** |
| `zero_price_items` | shown or hidden | **S** (Square toggle) |
| `discounts / voids / comps` | none; line discount; `Discounts Sub-Total 0.00` | **V** |
| `currency_marker` | none; `$` on totals only; `USD` column header and `Total USD` | **V** |

The extractor returns items with discounts as negative items, and checks them against the
subtotal. See `docs/items-and-subtotal.md`.

### 2.6 Amounts

| Variable | Values | Tag |
|---|---|---|
| `subtotal_label` | `Subtotal`, `Sub-Total`, `Food Sub-Total`, `Subtotal:` | **V** |
| `tax_label` | `Tax`, `Sales Tax`, `Taxes:`; sometimes split (state + meals) | single lines **V**; split **A** |
| `tax_rate` | 0% (states with no sales tax, e.g. OR, NH, DE, MT) to ~12% (some city restaurant rates); combined restaurant rate around 10% where a local meals tax applies; reduced grocery rates around 1% | nationwide **C**; examples **V**; range **A** |
| `surcharge` | none; card surcharge / `Merchant Fee` ~3% on subtotal; `Service Charge` / auto-gratuity 18 to 20% for large parties | merchant fee **V**; others **A** |
| `tip` | absent (counter service); blank tip line on customer slip; printed tip (paid at terminal) | absent **V**; Toast tip line on guest copy of card slip only, labelled `Tip` / `Additional Tip`, then `= Total` **S**; no handwritten tips **C** |
| `suggested_tip` | none; 3 to 4 percentages with amounts, usually on pre-tax subtotal | 18/20/22% on subtotal **V**; Toast "Suggested Tip" heading **S** |
| `total_label` | `Total`, `TOTAL`, `Total USD`, `Balance Due`, `Amount Due`, `= Total` | **V** / **S** |
| `total_count` | 1 to 3 total-like lines (Total, Balance Due, tender line, slip TOTAL) | **V** |
| `arithmetic` | consistent; printed subtotal wrong or zero; rounding difference of ±0.01 | wrong subtotal **V**; rounding **A** |
| `payment` | none (guest check); card slip with last 4 (FACTA: at most last 5 digits, no expiry on customer copy), entry mode, AID, auth code, `APPROVED`; cash with change | slip **V**, rules **S**; cash **A** |

## 3. Invariants the oracle can rely on

1. The expected date is the oldest purchase-related date on the receipt (**C**). Unrelated
   dates (2.4), older or newer, are never expected; returning one is an extractor bug.
2. All dates on one receipt are within one calendar day of each other (**A**).
3. The date is not in the future and not before 2000 (current `DateFinder` rule).
4. `Total = Subtotal + Tax + Surcharge + Tip` holds for generated receipts by default, with
   a separate `arithmetic = broken` value, because real receipts sometimes print a wrong subtotal.
5. Rotation and capture variables never change the expected output.

## 4. Suggested first test space for dates

Pairwise combinations rather than the full product:

- `date_format` (6 values) x `date_label` (4) x `date_position` (4) x `time_relation` (4)
- x `date_count` (1, 2) x decoy set (none, slash check number, hyphenated reference,
  expiry on merchant copy, future promo or return-by date, older unrelated date,
  fraction in item name)
- x `merchant_type` (restaurant, store)
- x `rotation` (4) x `paper_condition` (flat, crumpled) x `color_mode` (B&W, grayscale)

Each generated case costs one OCI transaction per page (more with rotation retries), so the
pairwise set should stay in the low hundreds per run.

## 5. Questions

All answered 2026-11-27 (see section 0): source and merchant types, capture method,
which date wins (purchase date; oldest among purchase dates), geography, no handwriting.

## 6. Gaps in the extractor (fixed after the generated tests showed them)

Generated receipts confirmed all three gaps on OCI (a `TransactionDate` that was not printed,
the later of two purchase dates, and an unreadable `'26` year). The extractor now returns the
oldest date on purchase-related OCR lines, skips unrelated-date lines, reads `'26`, and uses
the model's date only when the OCR text has none. The original analysis:

1. **Fallback picks the earliest date on any line.** `DateFinder.find` would return
   `Member since 03/12/2019`. Proposed fix: ignore dates on lines with unrelated-date
   keywords (`member since`, `since`, `last visit`, `exp`, `expires`, `valid`, `thru`,
   `return by`, `filled`, `birthday`), and prefer dates on a line with a time or a `Date`
   label, or in the header and card-slip blocks.
2. **The model path takes the first `TransactionDate` field and stops.** On a receipt with
   two purchase dates, OCI may pick the later one, which breaks "oldest wins". Proposed
   fix: also run the filtered fallback over the OCR lines and return the older of the
   two, provided the OCR date passes the keyword filter.
3. **The model path has no keyword filter either.** If OCI ever labels a loyalty date as
   `TransactionDate`, nothing catches it. Fix 2 partly covers this only if the purchase
   date is older. Generated decoy cases will show whether this happens in practice.

## Sources

- Toast, Customize Receipts: Advanced Configuration: https://support.toasttab.com/en/article/Customizing-Receipts-Advanced-Configuration
- Toast, Configuring customer printed receipts: https://doc.toasttab.com/doc/platformguide/adminReceiptSetup.html
- Square, Customize receipts and invoices: https://squareup.com/help/us/en/article/5424-customize-receipts-and-invoices
- National Law Review, FACTA truncation of card numbers and expiration dates: https://natlawreview.com/node/8673/printable/print
- Restaurant Dive (Baird Equity Research, Jan 2026), Toast and Clover battle for small eateries: https://www.restaurantdive.com/news/toast-clover-battle-for-small-eateries/809137/
- The owner's private sample receipts (not in this repo), examined 2026-11-27.
