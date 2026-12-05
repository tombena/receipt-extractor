package receipts.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import com.oracle.bmc.auth.AuthenticationDetailsProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import receipts.ReceiptExtractor;

/**
 * The whole app starts: settings are read, {@link ReceiptConfig} creates its beans and Spring connects them.
 * Only the two OCI beans are fakes, so the test needs no ~/.oci/config and makes no OCI call.
 */
@SpringBootTest(properties = "receipts.oci.compartment-id=ocid1.compartment.oc1..test")
@AutoConfigureMockMvc
class ReceiptApiApplicationTest {

    @MockitoBean
    AuthenticationDetailsProvider ociAuth;

    @MockitoBean
    AIServiceDocumentClient documentClient;

    @Autowired
    ReceiptExtractor extractor;

    @Autowired
    OciProperties oci;

    @Autowired
    MockMvc mvc;

    @Test
    void startsAndWiresTheExtractor() {
        assertThat(extractor).isNotNull();
        assertThat(oci.compartmentId()).isEqualTo("ocid1.compartment.oc1..test");
        assertThat(oci.profile()).isEqualTo("DEFAULT");
    }

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }
}
