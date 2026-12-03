package com.pnc.admin;

import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

/**
 * 공공데이터 동기화 기록.
 * 예전에는 "공공데이터 주차장이 1건이라도 있으면" 시작 시 동기화를 건너뛰어서,
 * 첫 동기화가 중간에 끊기면 나머지 데이터가 영원히 들어오지 않았습니다.
 * 이제 "끝까지 성공한 기록(completed=true)"이 있어야 건너뜁니다.
 */
@Entity
@Table(name = "data_sync_log", indexes = @Index(name = "idx_sync_type_started", columnList = "sync_type, started_at"))
public class DataSyncLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "sync_id")
    private Long syncId;

    @Column(name = "sync_type", length = 20, nullable = false)
    private String syncType;

    @Column(name = "started_at", nullable = false)
    private LocalDateTime startedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    @Column(name = "total_count")
    private int totalCount;

    @Column(name = "pages")
    private int pages;

    @Column(name = "failed_pages")
    private int failedPages;

    @Column(name = "fetched")
    private int fetched;

    @Column(name = "inserted")
    private int inserted;

    @Column(name = "updated")
    private int updated;

    @Column(name = "skipped")
    private int skipped;

    @Column(name = "completed", nullable = false)
    private boolean completed;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    protected DataSyncLog() {
    }

    public DataSyncLog(String syncType) {
        this.syncType = syncType;
        this.startedAt = LocalDateTime.now();
    }

    public void finish(int totalCount, int pages, int failedPages, int fetched, int inserted, int updated, int skipped,
                       boolean completed, String errorMessage) {
        this.finishedAt = LocalDateTime.now();
        this.totalCount = totalCount;
        this.pages = pages;
        this.failedPages = failedPages;
        this.fetched = fetched;
        this.inserted = inserted;
        this.updated = updated;
        this.skipped = skipped;
        this.completed = completed;
        this.errorMessage = errorMessage == null ? null
                : (errorMessage.length() > 500 ? errorMessage.substring(0, 500) : errorMessage);
    }

    public Long getSyncId() { return syncId; }
    public String getSyncType() { return syncType; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public int getTotalCount() { return totalCount; }
    public int getPages() { return pages; }
    public int getFailedPages() { return failedPages; }
    public int getFetched() { return fetched; }
    public int getInserted() { return inserted; }
    public int getUpdated() { return updated; }
    public int getSkipped() { return skipped; }
    public boolean isCompleted() { return completed; }
    public String getErrorMessage() { return errorMessage; }
}
