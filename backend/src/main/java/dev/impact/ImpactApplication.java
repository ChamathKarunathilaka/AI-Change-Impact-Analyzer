package dev.impact;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ImpactApplication {
    public static void main(String[] args) {
        SpringApplication.run(ImpactApplication.class, args);
    }
}
