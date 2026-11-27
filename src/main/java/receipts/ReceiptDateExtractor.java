package receipts;

import com.oracle.bmc.ConfigFileReader;
import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import com.oracle.bmc.aidocument.model.AnalyzeDocumentDetails;
import com.oracle.bmc.aidocument.model.AnalyzeDocumentResult;
import com.oracle.bmc.aidocument.model.DocumentField;
import com.oracle.bmc.aidocument.model.DocumentKeyValueExtractionFeature;
import com.oracle.bmc.aidocument.model.DocumentTextExtractionFeature;
import com.oracle.bmc.aidocument.model.DocumentType;
import com.oracle.bmc.aidocument.model.FieldValue;
import com.oracle.bmc.aidocument.model.InlineDocumentDetails;
import com.oracle.bmc.aidocument.model.Line;
import com.oracle.bmc.aidocument.model.Page;
import com.oracle.bmc.aidocument.model.ValueDate;
import com.oracle.bmc.aidocument.requests.AnalyzeDocumentRequest;
import com.oracle.bmc.aidocument.responses.AnalyzeDocumentResponse;
import com.oracle.bmc.auth.ConfigFileAuthenticationDetailsProvider;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Usage: ReceiptDateExtractor <receipt.pdf> <compartment-ocid> [profile]
 *
 * Sends the PDF inline to OCI Document Understanding (document type RECEIPT,
 * key-value + text extraction) in one analyzeDocument call. Reads the model's
 * TransactionDate first and falls back to regex over the OCR lines.
 * Auth and region come from ~/.oci/config.
 */
public final class ReceiptDateExtractor {

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.err.println("Usage: ReceiptDateExtractor <receipt.pdf> <compartment-ocid> [profile]");
            System.exit(2);
        }
        Path pdf = Path.of(args[0]);
        String compartmentId = args[1];
        String profile = args.length > 2 ? args[2] : "DEFAULT";

        ConfigFileReader.ConfigFile config = ConfigFileReader.parseDefault(profile);
        ConfigFileAuthenticationDetailsProvider auth = new ConfigFileAuthenticationDetailsProvider(config);

        try (AIServiceDocumentClient client = AIServiceDocumentClient.builder().build(auth)) {
            AnalyzeDocumentResult result = analyze(client, pdf, compartmentId);
            Extraction ex = extract(result, new DateFinder());

            System.out.println("File:                  " + pdf.getFileName());
            System.out.println("Model TransactionDate: " + (ex.rawModelDate == null ? "(none)" : ex.rawModelDate));
            System.out.println("Parsed date:           " + ex.date.map(LocalDate::toString).orElse("(not found)"));
            System.out.println("Source:                " + ex.source);
        }
    }

    static AnalyzeDocumentResult analyze(AIServiceDocumentClient client, Path pdf, String compartmentId)
            throws Exception {
        byte[] bytes = Files.readAllBytes(pdf);

        AnalyzeDocumentDetails details = AnalyzeDocumentDetails.builder()
                .compartmentId(compartmentId)
                .documentType(DocumentType.Receipt)
                .features(List.of(
                        DocumentKeyValueExtractionFeature.builder().build(),
                        DocumentTextExtractionFeature.builder().build()))
                .document(InlineDocumentDetails.builder().data(bytes).build())
                .build();

        AnalyzeDocumentResponse response = client.analyzeDocument(
                AnalyzeDocumentRequest.builder().analyzeDocumentDetails(details).build());
        return response.getAnalyzeDocumentResult();
    }

    /** What we found and where it came from. Log both for every receipt during the POC. */
    static final class Extraction {
        String rawModelDate;
        Optional<LocalDate> date = Optional.empty();
        String source = "none";
    }

    static Extraction extract(AnalyzeDocumentResult result, DateFinder finder) {
        Extraction ex = new Extraction();
        List<String> lines = new ArrayList<>();

        if (result.getPages() != null) {
            for (Page page : result.getPages()) {
                if (page.getDocumentFields() != null) {
                    for (DocumentField field : page.getDocumentFields()) {
                        if (field.getFieldLabel() != null
                                && "TransactionDate".equalsIgnoreCase(field.getFieldLabel().getName())
                                && ex.rawModelDate == null) {
                            ex.rawModelDate = field.getFieldValue() == null ? null : field.getFieldValue().getText();
                            Optional<LocalDate> parsed = fromFieldValue(field.getFieldValue(), finder);
                            if (parsed.isPresent()) {
                                ex.date = parsed;
                                ex.source = "TransactionDate field";
                            }
                        }
                    }
                }
                if (page.getLines() != null) {
                    for (Line line : page.getLines()) {
                        lines.add(line.getText());
                    }
                }
            }
        }

        if (ex.date.isEmpty()) {
            ex.date = finder.find(lines);
            if (ex.date.isPresent()) {
                ex.source = "regex fallback over OCR lines";
            }
        }
        return ex;
    }

    private static Optional<LocalDate> fromFieldValue(FieldValue value, DateFinder finder) {
        if (value == null) {
            return Optional.empty();
        }
        // The model's own text is in US order, so run it through DateFinder (applies the same sanity checks).
        Optional<LocalDate> fromText = finder.parse(value.getText());
        if (fromText.isPresent()) {
            return fromText;
        }
        if (value instanceof ValueDate vd && vd.getValue() != null) {
            LocalDate d = vd.getValue().toInstant().atZone(ZoneId.of("UTC")).toLocalDate();
            return finder.parse(d.toString());
        }
        return Optional.empty();
    }
}
