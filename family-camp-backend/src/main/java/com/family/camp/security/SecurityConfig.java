package com.family.camp.security;

import java.io.IOException;
import java.util.List;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.response.ApiResponse;
import com.family.camp.common.web.RequestIdFilter;
import com.family.camp.config.AppProperties;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Security foundation: deny by default.
 * <ul>
 * <li>Public API ({@code /api/v1/public/**}) and the Razorpay webhook are open; they are cookie-less
 * JSON endpoints, so CSRF is not applicable to them. Rate limiting is added with those endpoints.</li>
 * <li>Everything else (including {@code /api/v1/admin/**}) requires authentication. No admin login
 * mechanism exists yet (session vs token is decided in the admin-auth task), so admin APIs are
 * currently unreachable — intentionally fail-closed. CSRF stays enabled for them.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    static final String PUBLIC_API = "/api/v1/public/**";
    static final String WEBHOOKS = "/api/v1/webhooks/**";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper objectMapper) throws Exception {
        http
            .cors(cors -> { })
            .csrf(csrf -> csrf.ignoringRequestMatchers(PUBLIC_API, WEBHOOKS))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers(PUBLIC_API, WEBHOOKS).permitAll()
                .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                // Only reachable when springdoc is enabled (dev profile); disabled by default.
                .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                .requestMatchers("/error").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint((req, res, e) ->
                        writeError(res, objectMapper, ErrorCode.ADMIN_UNAUTHENTICATED))
                .accessDeniedHandler((req, res, e) ->
                        writeError(res, objectMapper, ErrorCode.FORBIDDEN)));
        return http.build();
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(AppProperties props) {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        List<String> origins = props.cors().allowedOrigins();
        if (origins.isEmpty()) {
            return source; // no origins configured => no cross-origin access
        }
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Content-Type", "Accept", "Accept-Language", "Idempotency-Key", "X-XSRF-TOKEN"));
        config.setExposedHeaders(List.of(RequestIdFilter.HEADER));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
        source.registerCorsConfiguration("/api/**", config);
        return source;
    }

    private static void writeError(HttpServletResponse res, ObjectMapper mapper, ErrorCode code) throws IOException {
        res.setStatus(code.status().value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        mapper.writeValue(res.getOutputStream(), ApiResponse.failure(code.name(), code.defaultMessage(), null));
    }
}
