package receipts.api;

import java.io.IOException;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import receipts.ReceiptExtractor;
import receipts.ReceiptResult;

/**
 * {@code POST /receipts}: upload one receipt PDF as the form field {@code file}, get its date, items and
 * subtotal back as JSON.
 *
 * <pre>curl -F file=@receipt.pdf http://localhost:8080/receipts</pre>
 *
 * Errors come back as RFC 9457 "problem details" JSON: 400 when the upload is missing or is not a PDF,
 * 413 when it is over the size limit (spring.servlet.multipart.max-file-size), 502 when OCI never answered.
 */
@RestController
public class ReceiptController {

    private final ReceiptExtractor extractor;

    /** Spring passes in the {@link ReceiptExtractor} bean from {@link ReceiptConfig}. */
    public ReceiptController(ReceiptExtractor extractor) {
        this.extractor = extractor;
    }

    @PostMapping(path = "/receipts", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ReceiptResult> extract(@RequestParam("file") MultipartFile file) throws IOException {
        byte[] pdf = file.getBytes();
        if (!isPdf(pdf)) {
            throw problem(HttpStatus.BAD_REQUEST, "not-a-pdf", "Not a PDF",
                    "The uploaded file '" + file.getOriginalFilename() + "' does not start with %PDF.");
        }
        ReceiptResult result;
        try {
            result = extractor.extract(pdf);
        } catch (IOException e) {
            // PDFBox could not open it to rotate it for a retry: a damaged PDF, not a server fault.
            throw problem(HttpStatus.BAD_REQUEST, "unreadable-pdf", "Unreadable PDF", e.getMessage());
        }
        if (result.ociFailed()) {
            ProblemDetail detail = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY,
                    "OCI Document Understanding did not answer: " + String.join("; ", result.ociErrors()));
            detail.setType(URI.create("urn:receipts:oci-failed"));
            detail.setTitle("OCI failed");
            throw new ErrorResponseException(HttpStatus.BAD_GATEWAY, detail, null);
        }
        return ResponseEntity.ok(result);
    }

    static boolean isPdf(byte[] bytes) {
        return bytes.length >= 4 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F';
    }

    private static ErrorResponseException problem(HttpStatus status, String type, String title, String detail) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setType(URI.create("urn:receipts:" + type));
        body.setTitle(title);
        return new ErrorResponseException(status, body, null);
    }
}
