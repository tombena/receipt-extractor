package receipts.api;

import com.oracle.bmc.ConfigFileReader;
import com.oracle.bmc.aidocument.AIServiceDocumentClient;
import com.oracle.bmc.auth.AuthenticationDetailsProvider;
import com.oracle.bmc.auth.ConfigFileAuthenticationDetailsProvider;
import java.io.IOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import receipts.ReceiptExtractor;

/**
 * Creates the objects ("beans") the API needs, once, when the app starts. Spring then hands them to
 * whoever asks in a constructor: {@link ReceiptController} asks for a {@link ReceiptExtractor}, the
 * extractor bean asks for the OCI client, and the client asks for the credentials. This is dependency
 * injection: no class creates what it depends on, so a test can swap in a fake.
 */
@Configuration
public class ReceiptConfig {

    /** OCI credentials and region from the OCI config file, as the OCI CLI uses them. */
    @Bean
    AuthenticationDetailsProvider ociAuth(OciProperties oci) throws IOException {
        ConfigFileReader.ConfigFile config = oci.configFile() == null || oci.configFile().isBlank()
                ? ConfigFileReader.parseDefault(oci.profile())
                : ConfigFileReader.parse(oci.configFile(), oci.profile());
        return new ConfigFileAuthenticationDetailsProvider(config);
    }

    /**
     * One client for the whole app: it is thread-safe and keeps its connections open between requests.
     * Spring calls {@code close()} on it when the app stops.
     */
    @Bean(destroyMethod = "close")
    AIServiceDocumentClient documentClient(AuthenticationDetailsProvider auth) {
        return AIServiceDocumentClient.builder().build(auth);
    }

    @Bean
    ReceiptExtractor receiptExtractor(AIServiceDocumentClient client, OciProperties oci) {
        return new ReceiptExtractor(client, oci.compartmentId());
    }
}
