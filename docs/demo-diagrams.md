# Demo diagrams

Four diagrams for presenting the POC. The Mermaid source below renders on GitHub; the same
diagrams are in `docs/diagrams/` as SVG (for slides or a browser) and PNG.

1. How the parts fit together
2. How the tests use them
3. The extraction algorithm for one receipt
4. Running many receipts at once

---

## 1. How the parts fit together

The generator makes fake receipts with known answers, the metamorpher makes changed copies of
real ones, and the extractor reads any of them through OCI. The tests compare what the
extractor returns with the answer files.

![How the parts fit together](diagrams/1-parts.svg)

```mermaid
flowchart LR
    model["Input model<br/>15 variables:<br/>date format, label, position,<br/>decoys, rotation, crumple,<br/>items, discounts..."]
    real["Real receipts<br/>phone photo PDFs<br/>(private, git-ignored)"]

    subgraph GEN["Generator"]
        direction TB
        g1["Pairwise cases<br/>85 cases cover every pair"] --> g2["Content<br/>invented merchant, items,<br/>dates, decoys"]
        g2 --> g3["Thermal print"] --> g4["Phone photo effects<br/>crumple, skew, blur,<br/>light, noise, rotation"]
    end

    subgraph META["Metamorpher"]
        direction TB
        m1["Change the image<br/>downscale, blur, dark,<br/>JPEG, skew, crop..."]
    end

    gout["Fake receipt PDFs<br/>+ JSON ground truth<br/>+ expected-dates.csv<br/>+ expected-items.csv"]
    mout["Changed PDFs<br/>+ expected-dates.csv<br/>(same date as original)"]

    subgraph EXT["Extractor"]
        direction TB
        e1["OCI Document Understanding<br/>receipt model + OCR"] --> e2["Date, items,<br/>subtotal, check flag"]
    end

    subgraph TEST["Testing"]
        t1["Compare result<br/>with expected answers"]
    end

    model --> GEN --> gout
    real --> META --> mout
    gout --> EXT
    mout --> EXT
    real --> EXT
    EXT --> TEST
    gout -. answers .-> TEST
    mout -. answers .-> TEST
    real -. "answers by hand" .-> TEST
```

## 2. How the tests use them

Two tiers. `mvn test` is free and offline: OCI is replaced by scripted answers, saved OCI
responses or the generator's perfect OCR text. `mvn verify` sends real PDFs to OCI.

![How the tests use them](diagrams/2-testing.svg)

```mermaid
flowchart TB
    subgraph OFF["mvn test: offline, free"]
        direction LR
        o1["Date rules<br/>DateFinder unit tests"]
        o2["Every path through<br/>rotations and retries<br/>766 scripted OCI paths"]
        o3["Generated receipt text<br/>425 receipts, as if<br/>OCR were perfect"]
        o4["Metamorphic text checks<br/>reformat, add noise,<br/>shuffle lines, shift dates"]
        o5["Saved OCI responses<br/>items, rows, subtotal"]
    end

    subgraph LIVE["mvn verify: calls OCI"]
        direction LR
        l1["Real receipts<br/>real-samples/"]
        l2["Generated PDFs<br/>-Dreceipts.dir=generated"]
        l3["Changed copies<br/>-Dreceipts.dir=real-samples/morphs"]
    end

    OFF -->|"948 tests, seconds:<br/>logic is right"| R["Extractor is trusted"]
    LIVE -->|"about a minute:<br/>works on real OCI answers"| R
```

## 3. The extraction algorithm for one receipt

One OCI call returns OCR lines and, sometimes, the receipt model's `TransactionDate`. The
printed text is the source of truth. If no date comes back, the PDF is rotated and sent again.
Items and subtotal come from the same call that found the date.

![The extraction algorithm](diagrams/3-algorithm.svg)

```mermaid
flowchart TB
    start(["Receipt PDF"]) --> ocicall["Call OCI<br/>(starts at orientation 0)"]

    ocicall -->|answered| ocr{"Purchase date<br/>printed in OCR text?<br/>(2000 to today, skip<br/>member since, valid thru,<br/>return by...)"}
    ocicall -->|"429, 5xx, network"| retry{"Retries left?<br/>(2 per orientation)"}
    ocicall -->|"other error (400...)"| nodate
    retry -->|"yes: wait 1 s, then 3 s<br/>(+ random jitter)"| ocicall
    retry -->|no| nodate

    ocr -->|yes| oldest["Oldest printed<br/>purchase date wins"]
    ocr -->|no| td{"OCI TransactionDate?"}
    td -->|yes| usetd["Use TransactionDate"]
    td -->|no| nodate["No date<br/>on this orientation"]

    nodate --> more{"Orientation left?<br/>order 0, 180, 90, 270"}
    more -->|"yes: rotate PDF"| ocicall
    more -->|no| notfound(["No date found"])

    oldest --> items
    usetd --> items
    items["Items from OCI Items field,<br/>cross-checked with printed rows;<br/>add missed rows, discounts negative"] --> sub["Subtotal: printed candidate<br/>equal to items sum wins"]
    sub --> check{"Items sum vs subtotal"}
    check -->|equal| bal(["BALANCED"])
    check -->|different| unb(["UNBALANCED + gap"])
    check -->|"no items or no subtotal"| inc(["INCOMPLETE"])
```

At most 12 OCI calls per receipt (4 orientations x 3 tries); 1 in the usual case.

## 4. Running many receipts at once

`BatchExtractor` runs the algorithm above on up to 8 receipts at the same time, sharing one OCI
client. Each receipt still tries its orientations one after another.

![Running many receipts at once](diagrams/4-batch.svg)

```mermaid
flowchart LR
    in["Folder of PDFs<br/>sorted by name"] --> q["Queue"]
    subgraph W["Up to 8 workers at once"]
        direction TB
        w1["Worker 1: one receipt,<br/>orientations in turn"]
        w2["Worker 2"]
        wd["..."]
        w8["Worker 8"]
    end
    q --> W
    W <--> oci[("One shared OCI client<br/>at most 8 calls in flight")]
    W --> prog["Live progress line<br/>as each receipt finishes<br/>[ 3/12] 12.4 s receipt.pdf<br/>date=... check=..."]
    prog --> out["Results in input order<br/>+ time per step:<br/>oci, rotate, wait, parse,<br/>read, queued"]
```

| Run | One at a time | 4 at once | 8 at once |
|---|---|---|---|
| 12 real receipts | 137.5 s | 42.8 s | |
| 28 real receipts | about 320 s (estimate) | 89.1 s | 56.6 s |

OCI calls take nearly all the time, so more workers is the lever; each call gets slower under
load, so 8 does not halve the time of 4.
