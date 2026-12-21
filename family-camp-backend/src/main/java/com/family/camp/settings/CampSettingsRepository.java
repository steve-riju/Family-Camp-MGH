package com.family.camp.settings;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import jakarta.persistence.LockModeType;

public interface CampSettingsRepository extends JpaRepository<CampSettings, Byte> {

    default CampSettings getSingleton() {
        return findById(CampSettings.SINGLETON_ID).orElseThrow(() -> new IllegalStateException("camp_settings row missing"));
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from CampSettings s where s.id = 1")
    Optional<CampSettings> findSingletonForUpdate();
}
