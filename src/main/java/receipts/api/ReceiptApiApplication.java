package receipts.api;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Starts the REST API: {@code mvn spring-boot:run}, or {@code java -jar target/receipt-extractor-*.jar}.
 *
 * <p>{@code @SpringBootApplication} turns on three things: component scanning (Spring finds the classes
 * marked {@code @Configuration}, {@code @RestController}... in this package and below), auto-configuration
 * (Spring Boot sets up Tomcat, JSON and the rest from what is on the classpath) and configuration of this
 * class itself. Only {@code receipts.api} is scanned: the extractor in {@code receipts} knows nothing of
 * Spring, and {@link ReceiptConfig} creates its objects.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class ReceiptApiApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReceiptApiApplication.class, args);
    }
}
