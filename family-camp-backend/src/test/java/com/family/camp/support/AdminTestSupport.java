package com.family.camp.support;

import java.time.Instant;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.family.camp.admin.AdminUser;
import com.family.camp.admin.AdminUserRepository;
import com.family.camp.security.AdminPrincipal;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

/** Creates real admin rows (audit FKs need them) and authenticated MockMvc requests. */
@Component
public class AdminTestSupport {

    public static final String PASSWORD = "correct-horse-battery";

    private final AdminUserRepository repository;
    private final PasswordEncoder passwordEncoder;

    public AdminTestSupport(AdminUserRepository repository, PasswordEncoder passwordEncoder) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
    }

    public AdminUser createAdmin(String username) {
        return repository.saveAndFlush(new AdminUser(username, "Test " + username, passwordEncoder.encode(PASSWORD),
                Instant.parse("2026-12-22T00:00:00Z")));
    }

    /**
     * Real double-submit CSRF (cookie + header), as Angular sends it. Deliberately NOT Spring's csrf()
     * post-processor, which replaces the CsrfFilter repository in the shared test context.
     */
    public static RequestPostProcessor xsrf() {
        return request -> {
            String token = java.util.UUID.randomUUID().toString();
            request.setCookies(new jakarta.servlet.http.Cookie("XSRF-TOKEN", token));
            request.addHeader("X-XSRF-TOKEN", token);
            return request;
        };
    }

    public static RequestPostProcessor as(AdminUser admin) {
        AdminPrincipal principal = new AdminPrincipal(admin.getId(), admin.getUsername(), admin.getDisplayName(),
                admin.getPasswordChangedAt(), false);
        return authentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }
}
