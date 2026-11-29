package receipts;

import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import com.oracle.bmc.aidocument.model.AnalyzeDocumentResult;
import com.oracle.bmc.aidocument.model.DocumentField;
import com.oracle.bmc.aidocument.model.FieldValue;
import com.oracle.bmc.aidocument.model.Line;
import com.oracle.bmc.aidocument.model.Page;
import com.oracle.bmc.aidocument.model.ValueArray;
import com.oracle.bmc.auth.ConfigFileAuthenticationDetailsProvider;
import com.oracle.bmc.ConfigFileReader;
import com.oracle.bmc.http.client.Serializer;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Debug tool: sends each receipt PDF to OCI once (no rotation retry) and saves what comes back,
 * so the extraction code can be designed and tested against real responses without calling OCI
 * again. For each {@code <name>.pdf} it writes, into the output folder:
 * <ul>
 *   <li>{@code <name>.json}: the full AnalyzeDocumentResult, readable back with
 *       {@link #readResult(Path)};</li>
 *   <li>{@code <name>.txt}: the model's fields as an indented tree, then the OCR lines.</li>
 * </ul>
 * Receipts hold personal data: point the output folder at a git-ignored place such as real-samples/.
 *
 * <p>Usage: {@code DumpOciResult <compartment-ocid> <output-dir> <receipt.pdf>...}
 */
public final class DumpOciResult {

    public static void main(String[] args) throws Exception {
        if (args.length < 3) {
            System.err.println("Usage: DumpOciResult <compartment-ocid> <output-dir> <receipt.pdf>...");
            System.exit(2);
        }
        String compartmentId = args[0];
        Path outDir = Path.of(args[1]);
        Files.createDirectories(outDir);

        ConfigFileReader.ConfigFile config = ConfigFileReader.parseDefault("DEFAULT");
        ConfigFileAuthenticationDetailsProvider auth = new ConfigFileAuthenticationDetailsProvider(config);
        try (AIServiceDocumentClient client = AIServiceDocumentClient.builder().build(auth)) {
            for (int i = 2; i < args.length; i++) {
                Path pdf = Path.of(args[i]);
                String name = pdf.getFileName().toString().replaceFirst("(?i)\\.pdf$", "");
                AnalyzeDocumentResult result = ReceiptDateExtractor.analyze(client, pdf, compartmentId);
                Files.writeString(outDir.resolve(name + ".json"),
                        Serializer.getDefault().writeValueAsString(result), StandardCharsets.UTF_8);
                Files.writeString(outDir.resolve(name + ".txt"), describe(result), StandardCharsets.UTF_8);
                System.out.println("Saved " + name + ".json and " + name + ".txt");
            }
        }
    }

    /** Reads back a result saved by {@link #main}, for offline tests. */
    static AnalyzeDocumentResult readResult(Path json) throws java.io.IOException {
        return Serializer.getDefault().readValue(Files.readString(json), AnalyzeDocumentResult.class);
    }

    /** The model's fields as an indented tree, then every OCR line. */
    static String describe(AnalyzeDocumentResult result) {
        StringBuilder out = new StringBuilder();
        List<Page> pages = result.getPages() == null ? List.of() : result.getPages();
        for (Page page : pages) {
            out.append("== Page ").append(page.getPageNumber()).append(" fields ==\n");
            if (page.getDocumentFields() != null) {
                for (DocumentField field : page.getDocumentFields()) {
                    appendField(out, field, 0);
                }
            }
            out.append("\n== Page ").append(page.getPageNumber()).append(" OCR lines ==\n");
            if (page.getLines() != null) {
                for (Line line : page.getLines()) {
                    out.append(line.getText()).append('\n');
                }
            }
            out.append('\n');
        }
        return out.toString();
    }

    private static void appendField(StringBuilder out, DocumentField field, int depth) {
        out.append("  ".repeat(depth));
        String label = field.getFieldLabel() == null ? null : field.getFieldLabel().getName();
        String key = field.getFieldName() == null ? null : field.getFieldName().getName();
        out.append(label != null ? label : key != null ? "(key) " + key : "(no label)");
        if (field.getFieldLabel() != null && field.getFieldLabel().getConfidence() != null) {
            out.append(String.format(" [%.2f]", field.getFieldLabel().getConfidence()));
        }
        FieldValue value = field.getFieldValue();
        if (value == null) {
            out.append(" = (no value)\n");
            return;
        }
        out.append(" <").append(value.getClass().getSimpleName()).append(">");
        if (value instanceof ValueArray array) {
            out.append('\n');
            if (array.getItems() != null) {
                for (DocumentField item : array.getItems()) {
                    appendField(out, item, depth + 1);
                }
            }
            return;
        }
        out.append(" = \"").append(value.getText()).append('"');
        if (value.getNormalizedValue() != null && !value.getNormalizedValue().equals(value.getText())) {
            out.append(" normalized=\"").append(value.getNormalizedValue()).append('"');
        }
        out.append('\n');
    }
}
