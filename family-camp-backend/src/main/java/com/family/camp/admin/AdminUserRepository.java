package com.family.camp.admin;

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
}
