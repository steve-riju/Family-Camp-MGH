package com.family.camp.security;

import java.io.IOException;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.session.ChangeSessionIdAuthenticationStrategy;
import org.springframework.security.web.authentication.session.CompositeSessionAuthenticationStrategy;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfAuthenticationStrategy;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import com.family.camp.admin.AdminUserRepository;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.response.ApiResponse;
import com.family.camp.common.web.RequestIdFilter;
import com.family.camp.config.AppProperties;

import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Security: deny by default.
 * <ul>
 * <li>Public API and the Razorpay webhook are open, cookie-less JSON endpoints (no CSRF).</li>
 * <li>Admin API ({@code /api/v1/admin/**}) uses a server-side session cookie (HttpOnly, Secure, SameSite=Strict)
 * and Spring's SPA CSRF mode: JS-readable {@code XSRF-TOKEN} cookie echoed in the {@code X-XSRF-TOKEN} header,
 * which Angular's HttpClient does automatically (A10). Only login and the CSRF bootstrap are anonymous.</li>
 * </ul>
 */
@Configuration
public class SecurityConfig {

    static final String PUBLIC_API = "/api/v1/public/**";
    static final String WEBHOOKS = "/api/v1/webhooks/**";
    public static final String ADMIN_API = "/api/v1/admin/**";
    public static final String ADMIN_LOGIN = "/api/v1/admin/auth/login";
    public static final String ADMIN_CSRF = "/api/v1/admin/auth/csrf";

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper objectMapper,
            CsrfTokenRepository csrfTokenRepository, SecurityContextRepository securityContextRepository,
            ObjectProvider<AdminSessionPolicy> sessionPolicy, ObjectProvider<AdminUserRepository> adminUsers)
            throws Exception {
        // Absent only in MVC slice tests (no JPA); the full application always has both.
        AdminSessionPolicy policy = sessionPolicy.getIfAvailable();
        AdminUserRepository admins = adminUsers.getIfAvailable();
        if (policy != null && admins != null) {
            http.addFilterBefore(new AdminSessionFilter(policy, admins, objectMapper), AuthorizationFilter.class);
        }
        http
            .cors(cors -> { })
            .csrf(csrf -> csrf.spa()
                .csrfTokenRepository(csrfTokenRepository)
                .ignoringRequestMatchers(PUBLIC_API, WEBHOOKS))
            .securityContext(ctx -> ctx.securityContextRepository(securityContextRepository))
            .formLogin(AbstractHttpConfigurer::disable)
            .httpBasic(AbstractHttpConfigurer::disable)
            .logout(AbstractHttpConfigurer::disable)
            .requestCache(AbstractHttpConfigurer::disable)
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                .requestMatchers(PUBLIC_API, WEBHOOKS).permitAll()
                .requestMatchers(ADMIN_LOGIN, ADMIN_CSRF).permitAll()
                .requestMatchers(ADMIN_API).hasRole("ADMIN")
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
    CsrfTokenRepository csrfTokenRepository(AppProperties props) {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookiePath("/");
        repository.setCookieCustomizer(cookie -> cookie
                .sameSite("Strict")
                .secure(props.security().secureCookies()));
        return repository;
    }

    @Bean
    SecurityContextRepository securityContextRepository() {
        return new HttpSessionSecurityContextRepository();
    }

    /** On login: new session id (fixation protection) and a fresh CSRF token. */
    @Bean
    SessionAuthenticationStrategy adminSessionAuthenticationStrategy(CsrfTokenRepository csrfTokenRepository) {
        return new CompositeSessionAuthenticationStrategy(List.of(
                new ChangeSessionIdAuthenticationStrategy(),
                new CsrfAuthenticationStrategy(csrfTokenRepository)));
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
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

    static void writeError(HttpServletResponse res, ObjectMapper mapper, ErrorCode code) throws IOException {
        res.setStatus(code.status().value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        mapper.writeValue(res.getOutputStream(), ApiResponse.failure(code.name(), code.defaultMessage(), null));
    }
}
