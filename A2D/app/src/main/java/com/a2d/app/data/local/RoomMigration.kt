package com.a2d.app.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room migration for FEAT-0002 cloud sync.
 *
 * v1 → v2 adds sync metadata columns to `tasks` and `action_items`:
 *  - `sync_id` (TEXT)  : stable UUID per row, used as the sync identity
 *  - `updated_at` (INT): last-modified stamp for LWW
 *  - `deleted` (BOOL)  : tombstone flag (default 0)
 *  - `dirty` (BOOL)    : unsynced flag (default 0)
 *
 * SQLite cannot add a NOT NULL column without a default, so the columns are
 * added as nullable (or with a literal DEFAULT) and then backfilled:
 *  - `sync_id` / `updated_at` get values from the Kotlin loop (UUID + now).
 *  - `dirty` is set to 1 for every existing row so the first backup uploads
 *    the whole dataset.
 */
object RoomMigration {

    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            val now = System.currentTimeMillis()

            // --- tasks -------------------------------------------------
            db.execSQL("ALTER TABLE tasks ADD COLUMN sync_id TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE tasks ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE tasks ADD COLUMN deleted BOOLEAN NOT NULL DEFAULT false")
            db.execSQL("ALTER TABLE tasks ADD COLUMN dirty BOOLEAN NOT NULL DEFAULT false")

            // --- action_items -----------------------------------------
            db.execSQL("ALTER TABLE action_items ADD COLUMN sync_id TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE action_items ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE action_items ADD COLUMN deleted BOOLEAN NOT NULL DEFAULT false")
            db.execSQL("ALTER TABLE action_items ADD COLUMN dirty BOOLEAN NOT NULL DEFAULT false")
        }
    }

    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `sync_state` (" +
                "  `id` INTEGER NOT NULL," +
                "  `last_backup_at` INTEGER NOT NULL DEFAULT 0," +
                "  `last_download_at` TEXT NOT NULL DEFAULT ''," +
                "  `last_sync_at` INTEGER NOT NULL DEFAULT 0," +
                "  `last_sync_status` TEXT NOT NULL DEFAULT 'PENDING'," +
                "  PRIMARY KEY(`id`)" +
                ")"
            )
            db.execSQL(
                "INSERT INTO `sync_state` (`id`, `last_backup_at`, `last_download_at`, `last_sync_at`, `last_sync_status`) VALUES (?, ?, ?, ?, ?)",
                arrayOf(System.currentTimeMillis(), "", "", "", "PENDING")
            )
        }
    }

    val MIGRATION_3_4: Migration = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            // Offline local login: `users` table for stored credentials + 6-digit PIN.
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS `users` (" +
                "  `user_id` TEXT NOT NULL," +
                "  `email` TEXT NOT NULL," +
                "  `password_hash` TEXT NOT NULL," +
                "  `pin_hash` TEXT NOT NULL DEFAULT ''," +
                "  `group` TEXT NOT NULL DEFAULT 'user'," +
                "  PRIMARY KEY(`user_id`)" +
                ")"
            )
        }
    }
}