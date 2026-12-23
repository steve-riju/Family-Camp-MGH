package com.family.camp.admin;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface AdminUserRepository extends JpaRepository<AdminUser, Long> {

    /** Row lock so concurrent failed attempts cannot lose counter increments. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AdminUser a where a.username = :username")
    Optional<AdminUser> findByUsernameForUpdate(@Param("username") String username);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AdminUser a where a.id = :id")
    Optional<AdminUser> findByIdForUpdate(@Param("id") Long id);

    /** Locks every active admin (ids ascending) so two concurrent disables cannot remove the last one. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from AdminUser a where a.status = com.family.camp.admin.AdminUser.Status.ACTIVE order by a.id")
    List<AdminUser> findActiveForUpdate();

    boolean existsByUsername(String username);

    List<AdminUser> findAllByOrderByStatusAscDisplayNameAsc();

    /** Per-request session check: status and password stamp only (no entity load). */
    @Query("select a.status as status, a.passwordChangedAt as passwordChangedAt from AdminUser a where a.id = :id")
    Optional<CredentialState> findCredentialState(@Param("id") Long id);

    interface CredentialState {
        AdminUser.Status getStatus();

        Instant getPasswordChangedAt();
    }
}
