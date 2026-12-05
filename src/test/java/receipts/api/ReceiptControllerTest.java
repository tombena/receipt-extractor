package receipts.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import receipts.ReceiptExtractor;
import receipts.ReceiptResult;

/**
 * The web layer alone: {@code @WebMvcTest} starts only Spring MVC and {@link ReceiptController}, with no
 * server, no OCI client and no {@link ReceiptConfig}. {@code @MockitoBean} puts a fake extractor where
 * the real one would be injected, so these tests run offline and say exactly what the extractor returns.
 */
@WebMvcTest(ReceiptController.class)
class ReceiptControllerTest {

    private static final byte[] PDF = "%PDF-1.7 fake".getBytes();

    @Autowired
    MockMvc mvc;

    @MockitoBean
    ReceiptExtractor extractor;

    private static ReceiptResult result(boolean ociFailed) {
        return new ReceiptResult(
                ociFailed ? null : LocalDate.of(2026, 11, 11),
                ociFailed ? "OCI error" : "OCR text, TransactionDate agrees",
                ociFailed ? List.of() : List.of(
                        new ReceiptResult.Item("House Burger", null, null, new BigDecimal("14.50")),
                        new ReceiptResult.Item("Iced Tea", new BigDecimal("2"), new BigDecimal("3.25"), new BigDecimal("6.50")),
                        new ReceiptResult.Item("Member Savings", null, null, new BigDecimal("-1.00"))),
                ociFailed ? new BigDecimal("0.00") : new BigDecimal("20.00"),
                ociFailed ? null : new BigDecimal("20.00"),
                ociFailed ? "INCOMPLETE" : "BALANCED",
                null,
                List.of(),
                ociFailed ? 4 : 1,
                ociFailed ? List.of("rotation 0, attempt 1: HTTP 401 NotAuthenticated") : List.of(),
                ociFailed,
                1234);
    }

    @Test
    void returnsTheReceiptAsJson() throws Exception {
        when(extractor.extract(PDF)).thenReturn(result(false));

        mvc.perform(multipart("/receipts").file(new MockMultipartFile("file", "r.pdf", "application/pdf", PDF)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-11-11"))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[1].name").value("Iced Tea"))
                .andExpect(jsonPath("$.items[1].quantity").value(2))
                .andExpect(jsonPath("$.items[2].lineTotal").value(-1.00))
                .andExpect(jsonPath("$.subtotal").value(20.00))
                .andExpect(jsonPath("$.check").value("BALANCED"))
                .andExpect(jsonPath("$.ociFailed").value(false));
    }

    @Test
    void rejectsAFileThatIsNotAPdf() throws Exception {
        mvc.perform(multipart("/receipts").file(new MockMultipartFile("file", "r.png", "image/png", new byte[] {1, 2, 3})))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:receipts:not-a-pdf"))
                .andExpect(jsonPath("$.title").value("Not a PDF"));
        verify(extractor, never()).extract(any());
    }

    @Test
    void rejectsARequestWithNoFile() throws Exception {
        mvc.perform(multipart("/receipts").param("other", "x"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsAPdfThatCannotBeOpened() throws Exception {
        when(extractor.extract(PDF)).thenThrow(new IOException("Missing root object specification in trailer."));

        mvc.perform(multipart("/receipts").file(new MockMultipartFile("file", "r.pdf", "application/pdf", PDF)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value("urn:receipts:unreadable-pdf"));
    }

    @Test
    void answers502WhenOciNeverAnswered() throws Exception {
        when(extractor.extract(PDF)).thenReturn(result(true));

        mvc.perform(multipart("/receipts").file(new MockMultipartFile("file", "r.pdf", "application/pdf", PDF)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.type").value("urn:receipts:oci-failed"))
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("HTTP 401")));
    }
}
