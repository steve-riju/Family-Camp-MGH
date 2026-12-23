package com.family.camp.admin;

import java.time.Instant;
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

import com.family.camp.admin.AdminAccountDtos.ChangePasswordRequest;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.response.ApiResponse;
import com.family.camp.security.AdminPrincipal;
import com.family.camp.security.AdminSessionPolicy;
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
    private final AdminSessionPolicy sessionPolicy;
    private final AdminAccountService accounts;

    public AdminAuthController(AdminAuthService authService, SecurityContextRepository securityContextRepository,
            SessionAuthenticationStrategy sessionAuthenticationStrategy, CsrfTokenRepository csrfTokenRepository,
            AdminSessionPolicy sessionPolicy, AdminAccountService accounts) {
        this.sessionPolicy = sessionPolicy;
        this.accounts = accounts;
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

    public record AdminMe(Long id, String username, String displayName, boolean usingInitialPassword) {
        static AdminMe of(AdminPrincipal p) {
            return new AdminMe(p.id(), p.username(), p.displayName(), p.usingInitialPassword());
        }
    }

    /**
     * Server view of the inactivity window. Times are server instants; {@code serverTime} lets the browser
     * correct for its own clock offset.
     */
    public record SessionInfo(AdminMe admin, String state, Instant warningAt, Instant expiresAt, Instant serverTime,
            long idleTimeoutSeconds, long graceSeconds) {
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
        sessionPolicy.touch(request.getSession());
        return ApiResponse.ok(AdminMe.of(principal));
    }

    /** Status of the current session; does not count as activity (AdminSessionFilter). */
    @GetMapping("/session")
    public ApiResponse<SessionInfo> session(HttpServletRequest request) {
        return ApiResponse.ok(sessionInfo(request));
    }

    /** "Extend Session": accepted while active or in the warning period; an expired session is already gone. */
    @PostMapping("/session/extend")
    public ApiResponse<SessionInfo> extend(HttpServletRequest request) {
        sessionPolicy.touch(request.getSession());
        return ApiResponse.ok(sessionInfo(request));
    }

    /**
     * Changes the signed-in admin's password. The current session stays signed in (with a new session id); every
     * other session of this admin is refused on its next request because the password stamp changed.
     */
    @PostMapping("/password")
    public ApiResponse<AdminMe> changePassword(@Valid @RequestBody ChangePasswordRequest body,
            HttpServletRequest request, HttpServletResponse response) {
        AdminAccountService.ChangeOutcome outcome = accounts.changePassword(body);
        if (outcome.lockedNow()) {
            logout(request, response);
            throw new BusinessException(ErrorCode.ADMIN_SESSION_REVOKED,
                    "Too many incorrect attempts. The account is locked for a short time; please log in again later.");
        }
        if (!outcome.fieldErrors().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    outcome.fieldErrors());
        }
        AdminPrincipal updated = outcome.principal();
        Authentication authentication = UsernamePasswordAuthenticationToken.authenticated(updated, null, ADMIN_AUTHORITIES);
        request.changeSessionId();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);
        return ApiResponse.ok(AdminMe.of(updated));
    }

    private SessionInfo sessionInfo(HttpServletRequest request) {
        AdminSessionPolicy.Snapshot s = sessionPolicy.snapshot(request.getSession());
        return new SessionInfo(AdminMe.of(CurrentAdmin.require()), s.state().name(), s.warningAt(), s.expiresAt(),
                s.serverTime(), sessionPolicy.idleTimeout().toSeconds(), sessionPolicy.grace().toSeconds());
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
