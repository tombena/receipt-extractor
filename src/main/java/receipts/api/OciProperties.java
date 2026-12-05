package receipts.api;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * The {@code receipts.oci.*} settings, read from application.properties, environment variables or the
 * command line. For example the environment variable {@code OCI_COMPARTMENT_ID} fills
 * {@code receipts.oci.compartment-id} (see application.properties).
 *
 * @param compartmentId the OCI compartment that Document Understanding calls are billed to; required
 * @param profile       the profile in the OCI config file; {@code DEFAULT} when not set
 * @param configFile    the OCI config file; {@code ~/.oci/config} when not set
 */
@Validated
@ConfigurationProperties("receipts.oci")
public record OciProperties(
        @NotBlank String compartmentId,
        @DefaultValue("DEFAULT") String profile,
        String configFile) {
}
