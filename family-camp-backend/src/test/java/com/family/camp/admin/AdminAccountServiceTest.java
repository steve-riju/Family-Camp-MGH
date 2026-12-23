package com.family.camp.admin;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.family.camp.audit.AuditService;
import com.family.camp.audit.SecurityEventService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.config.AppProperties;
import com.family.camp.security.AdminPrincipal;

/**
 * The last-active rule matters when two admins remove each other at the same moment: both pass the session
 * check, the active rows are locked in order, and the second sees only its target left active.
 */
class AdminAccountServiceTest {

    AdminUserRepository repository = mock(AdminUserRepository.class);
    AuditService audit = mock(AuditService.class);
    AdminAccountService service;

    @BeforeEach
    void setUp() {
        AppProperties props = new AppProperties(null, null, null, null, null, null, null, null);
        service = new AdminAccountService(repository, mock(PasswordEncoder.class), audit,
                mock(SecurityEventService.class), props, Clock.fixed(Instant.parse("2026-12-23T00:00:00Z"), ZoneOffset.UTC));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new AdminPrincipal(1L, "a", "A", Instant.EPOCH, false), null, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private static AdminUser admin(long id) {
        AdminUser u = new AdminUser("u" + id, "U" + id, "$2hash", Instant.EPOCH);
        ReflectionTestUtils.setField(u, "id", id);
        return u;
    }

    @Test
    void refusesToRemoveTheLastActiveAdmin() {
        AdminUser target = admin(2L);
        when(repository.findActiveForUpdate()).thenReturn(List.of(target)); // the actor was disabled concurrently
        when(repository.findById(2L)).thenReturn(Optional.of(target));
        assertThatThrownBy(() -> service.disable(2L, 0, null))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
        verify(audit, never()).recordAdmin(anyString(), anyString(), any(), any(), any(), any());
    }

    @Test
    void refusesToRemoveYourself() {
        assertThatThrownBy(() -> service.disable(1L, 0, null))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(ErrorCode.INVALID_STATE_TRANSITION);
    }

    @Test
    void createIsRefusedWithoutAConfiguredInitialPassword() {
        assertThatThrownBy(() -> service.create(new AdminAccountDtos.CreateAdminRequest("N", "new_one", null)))
            .isInstanceOf(BusinessException.class)
            .extracting("errorCode").isEqualTo(ErrorCode.ADMIN_INITIAL_PASSWORD_NOT_CONFIGURED);
    }
}
