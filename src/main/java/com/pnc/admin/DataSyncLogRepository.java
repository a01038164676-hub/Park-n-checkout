package com.pnc.admin;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface DataSyncLogRepository extends JpaRepository<DataSyncLog, Long> {

    Optional<DataSyncLog> findFirstBySyncTypeOrderByStartedAtDesc(String syncType);

    Optional<DataSyncLog> findFirstBySyncTypeAndCompletedTrueOrderByStartedAtDesc(String syncType);
}
