package com.family.camp.admin;

import java.util.List;
import java.util.Map;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.response.ApiResponse;
import com.family.camp.security.AdminPrincipal;
import com.family.camp.security.CurrentAdmin;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Admin session login/logout (A10). All state-changing calls require the CSRF header. */
@RestController
@RequestMapping("/api/v1/admin/auth")
public class AdminAuthController {

    private static final List<SimpleGrantedAuthority> ADMIN_AUTHORITIES = List.of(new SimpleGrantedAuthority("ROLE_ADMIN"));

    private final AdminAuthService authService;
    private final SecurityContextRepository securityContextRepository;
    private final SessionAuthenticationStrategy sessionAuthenticationStrategy;
    private final CsrfTokenRepository csrfTokenRepository;

    public AdminAuthController(AdminAuthService authService, SecurityContextRepository securityContextRepository,
            SessionAuthenticationStrategy sessionAuthenticationStrategy, CsrfTokenRepository csrfTokenRepository) {
        this.authService = authService;
        this.securityContextRepository = securityContextRepository;
        this.sessionAuthenticationStrategy = sessionAuthenticationStrategy;
        this.csrfTokenRepository = csrfTokenRepository;
    }

    public record LoginRequest(@NotBlank @Size(max = 64) String username, @NotBlank @Size(max = 128) String password) {
        @Override
        public String toString() {
            return "LoginRequest[username=" + username + ", password=****]";
        }
    }

    public record AdminMe(Long id, String username, String displayName) {
        static AdminMe of(AdminPrincipal p) {
            return new AdminMe(p.id(), p.username(), p.displayName());
        }
    }

    /** Issues the XSRF-TOKEN cookie before the first state-changing call (e.g. login). */
    @GetMapping("/csrf")
    public ApiResponse<Map<String, String>> csrf(CsrfToken token) {
        token.getToken(); // forces generation so the cookie is written
        return ApiResponse.ok(Map.of("headerName", token.getHeaderName()));
    }

    @PostMapping("/login")
    public ApiResponse<AdminMe> login(@Valid @RequestBody LoginRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        AdminPrincipal principal = authService.authenticate(body.username(), body.password())
                .orElseThrow(() -> new BusinessException(ErrorCode.ADMIN_LOGIN_FAILED));
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(principal, null, ADMIN_AUTHORITIES);
        request.getSession(true);
        sessionAuthenticationStrategy.onAuthentication(authentication, request, response);
        // The strategy rotated the CSRF token (old cookie deleted, new one deferred). Render the new one now so
        // the login response carries a fresh XSRF-TOKEN cookie for the very next state-changing request.
        if (request.getAttribute(CsrfToken.class.getName()) instanceof CsrfToken rotated) {
            rotated.getToken();
        }
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
        return ApiResponse.ok(AdminMe.of(principal));
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        csrfTokenRepository.saveToken(null, request, response);
        return ApiResponse.ok(null);
    }

    @GetMapping("/me")
    public ApiResponse<AdminMe> me() {
        return ApiResponse.ok(AdminMe.of(CurrentAdmin.require()));
    }
}
