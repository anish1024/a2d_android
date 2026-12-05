package com.a2d.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Single-row table holding the client's sync watermarks.
 *
 * id = 1 is the only row, always present (inserted by the migration).
 * - `lastBackupAt` (ms) — last successful upload watermark; only advanced after a full batch is accepted.
 * - `lastDownloadAt` (opaque token) — last successful download watermark; the server's keyset cursor.
 * - `lastSyncAt` (ms) — wall-clock time of the last sync attempt (for UI / retry backoff).
 * - `lastSyncStatus` — short status string for the UI ("OK", "PENDING", "ERROR", etc.).
 */
@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "last_backup_at") val lastBackupAt: Long = 0L,
    @ColumnInfo(name = "last_download_at") val lastDownloadAt: String = "",
    @ColumnInfo(name = "last_sync_at") val lastSyncAt: Long = 0L,
    @ColumnInfo(name = "last_sync_status") val lastSyncStatus: String = "PENDING"
)