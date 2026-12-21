package com.family.camp.config;

import java.time.ZoneId;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Application-level settings bound from {@code app.*} properties.
 *
 * @param businessZone zone used for camp-facing dates and registration-window checks (Asia/Kolkata)
 * @param cors         CORS settings for the Angular frontend
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(ZoneId businessZone, Cors cors) {

    public AppProperties {
        if (businessZone == null) {
            businessZone = ZoneId.of("Asia/Kolkata");
        }
        if (cors == null) {
            cors = new Cors(List.of());
        }
    }

    /** @param allowedOrigins exact frontend origins; wildcards are rejected */
    public record Cors(List<String> allowedOrigins) {
        public Cors {
            allowedOrigins = allowedOrigins == null
                    ? List.of()
                    : allowedOrigins.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
            if (allowedOrigins.stream().anyMatch(o -> o.contains("*"))) {
                throw new IllegalArgumentException("Wildcard CORS origins are not permitted: " + allowedOrigins);
            }
        }
    }
}
