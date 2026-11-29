package receipts.gen;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import receipts.gen.ReceiptContent.GroundTruth;
import receipts.gen.ReceiptContent.Item;
import receipts.gen.ReceiptContent.PrintedDate;

/** Writes a {@link GroundTruth} as pretty JSON, with no extra library. */
final class GroundTruthJson {

    private GroundTruthJson() {
    }

    static String write(GroundTruth t, String pdfName, List<String> printedLines) {
        StringBuilder b = new StringBuilder("{\n");
        field(b, "pdf", str(pdfName));
        field(b, "seed", Long.toString(t.seed()));
        field(b, "expectedDate", str(t.expectedDate().toString()));
        field(b, "merchantName", str(t.merchantName()));
        b.append("  \"variables\": {");
        Iterator<Map.Entry<String, String>> it = t.variables().entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, String> e = it.next();
            b.append("\n    ").append(str(e.getKey())).append(": ").append(str(e.getValue()));
            b.append(it.hasNext() ? "," : "\n  ");
        }
        b.append("},\n");
        b.append("  \"dates\": [");
        for (int i = 0; i < t.dates().size(); i++) {
            PrintedDate d = t.dates().get(i);
            b.append("\n    {\"text\": ").append(str(d.text()))
                    .append(", \"date\": ").append(str(d.date().toString()))
                    .append(", \"role\": ").append(str(d.role()))
                    .append(", \"where\": ").append(str(d.where())).append("}")
                    .append(i < t.dates().size() - 1 ? "," : "\n  ");
        }
        b.append("],\n");
        b.append("  \"items\": [");
        for (int i = 0; i < t.items().size(); i++) {
            Item it2 = t.items().get(i);
            b.append("\n    {\"name\": ").append(str(it2.name()))
                    .append(", \"quantity\": ").append(it2.quantity())
                    .append(", \"price\": ").append(num(it2.price())).append("}")
                    .append(i < t.items().size() - 1 ? "," : "\n  ");
        }
        b.append("],\n");
        field(b, "subtotal", num(t.subtotal()));
        field(b, "expectedSubtotal", t.expectedSubtotal() == null ? "null" : num(t.expectedSubtotal()));
        field(b, "taxRate", num(t.taxRate()));
        field(b, "tax", num(t.tax()));
        field(b, "surcharge", num(t.surcharge()));
        field(b, "tip", num(t.tip()));
        field(b, "total", num(t.total()));
        b.append("  \"printedText\": [");
        for (int i = 0; i < printedLines.size(); i++) {
            b.append("\n    ").append(str(printedLines.get(i))).append(i < printedLines.size() - 1 ? "," : "\n  ");
        }
        b.append("]\n}\n");
        return b.toString();
    }

    private static void field(StringBuilder b, String name, String jsonValue) {
        b.append("  ").append(str(name)).append(": ").append(jsonValue).append(",\n");
    }

    private static String num(BigDecimal v) {
        return v.toPlainString();
    }

    private static String str(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> {
                    if (ch < 0x20) {
                        b.append(String.format("\\u%04x", (int) ch));
                    } else {
                        b.append(ch);
                    }
                }
            }
        }
        return b.append('"').toString();
    }
}
