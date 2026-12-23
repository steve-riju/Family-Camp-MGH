package com.family.camp.security;

import java.io.IOException;
import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import com.family.camp.admin.AdminUser;
import com.family.camp.admin.AdminUserRepository;
import com.family.camp.common.exception.ErrorCode;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import tools.jackson.databind.ObjectMapper;

/**
 * Runs on every authenticated admin API request, before authorisation:
 * <ol>
 * <li>Inactivity ({@link AdminSessionPolicy}): expired sessions are destroyed (ADMIN_SESSION_EXPIRED);
 * idle sessions may only call session status, extend or logout (ADMIN_SESSION_IDLE).</li>
 * <li>Revocation: the account must still be ACTIVE and its password stamp must equal the one the session was
 * opened with. A disabled account or a password changed elsewhere ends the session (ADMIN_SESSION_REVOKED).</li>
 * <li>Activity: any other admin call counts as activity. The status endpoint deliberately does not.</li>
 * </ol>
 * Not a Spring bean (it would also be registered as a servlet filter); SecurityConfig adds it to the chain.
 */
public class AdminSessionFilter extends OncePerRequestFilter {

    static final String ADMIN_PREFIX = "/api/v1/admin/";
    public static final String SESSION_STATUS = "/api/v1/admin/auth/session";
    public static final String SESSION_EXTEND = "/api/v1/admin/auth/session/extend";
    static final String LOGOUT = "/api/v1/admin/auth/logout";

    private final AdminSessionPolicy policy;
    private final AdminUserRepository admins;
    private final ObjectMapper objectMapper;

    public AdminSessionFilter(AdminSessionPolicy policy, AdminUserRepository admins, ObjectMapper objectMapper) {
        this.policy = policy;
        this.admins = admins;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith(ADMIN_PREFIX) || path.equals(SecurityConfig.ADMIN_LOGIN)
                || path.equals(SecurityConfig.ADMIN_CSRF) || "OPTIONS".equals(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof AdminPrincipal principal)) {
            chain.doFilter(request, response); // anonymous: authorisation answers 401
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        HttpSession session = request.getSession(false);
        AdminSessionPolicy.State state = session == null ? AdminSessionPolicy.State.ACTIVE
                : policy.snapshot(session).state();
        if (state == AdminSessionPolicy.State.EXPIRED) {
            end(request, response, ErrorCode.ADMIN_SESSION_EXPIRED);
            return;
        }
        Optional<AdminUserRepository.CredentialState> current = admins.findCredentialState(principal.id());
        if (current.isEmpty() || current.get().getStatus() != AdminUser.Status.ACTIVE
                || principal.passwordChangedAt() == null
                || current.get().getPasswordChangedAt().toEpochMilli() != principal.passwordChangedAt().toEpochMilli()) {
            end(request, response, ErrorCode.ADMIN_SESSION_REVOKED);
            return;
        }
        boolean sessionCall = path.equals(SESSION_STATUS) || path.equals(SESSION_EXTEND) || path.equals(LOGOUT);
        if (state == AdminSessionPolicy.State.IDLE_WARNING && !sessionCall) {
            SecurityConfig.writeError(response, objectMapper, ErrorCode.ADMIN_SESSION_IDLE);
            return;
        }
        if (session != null && !sessionCall) {
            policy.touch(session);
        }
        chain.doFilter(request, response);
    }

    private void end(HttpServletRequest request, HttpServletResponse response, ErrorCode code) throws IOException {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        SecurityConfig.writeError(response, objectMapper, code);
    }
}
