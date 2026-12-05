# Changelog

All notable changes to A2D (Adult ADHD Assistant) are recorded here.
Format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/); versioning follows
[Semantic Versioning](https://semver.org/).

- Status: Current
- Owner: project maintainer
- Last updated: 2026-12-05
- Last verified against: code baseline after offline login (FEAT-0004) changes

## [Unreleased]

### Added

- **Cloud sync (FEAT-0002) — full implementation.** Offline-first sync between the Room database and the
  `a2d-cloud` backend (JWT auth, LWW merge, tombstones, keyset pagination):
  - Network stack: Retrofit 2.11 + OkHttp 4.12 + Gson (`A2DSyncApi`, `ApiClient`, `ApiModels`);
    `INTERNET` permission; base URL from `BuildConfig.A2D_CLOUD_BASE_URL`.
  - `TokenStore` (EncryptedSharedPreferences via `MasterKey` AES256_GCM) stores access/refresh tokens,
    expiry, user id, and a per-install device id.
  - `SyncEngine` (Hilt singleton) orchestrates backup-then-download: uploads dirty rows
    (`POST /v1/sync/backup` with `Idempotency-Key`), then downloads server changes
    (`GET /v1/sync/updates` keyset pagination, up to `MAX_BATCH_ROWS = 500`), marking uploaded rows
    clean and advancing the `sync_state` watermarks only on success.
  - `SyncDao` (Room) with dirty-row reads, watermark persistence, per-row dirty/sync-meta bookkeeping,
    syncId lookups, and download upserts; `SyncStateEntity` (`sync_state` table) tracks
    `last_backup_at` / `last_download_at` (opaque server cursor) / `last_sync_at` / `last_sync_status`.
  - Room v3: `A2DDatabase` version 2 → 3 with `MIGRATION_2_3` creating + seeding `sync_state`.
  - Domain models `Task` / `ActionItem` carry `syncId` / `updatedAt` / `dirty` (and `taskSyncId` on
    action items); `TaskRepositoryImpl` writes UUID `syncId` + `updatedAt` + `dirty = 1` on every save.
  - Deletions are tombstones: `TaskDao.tombstoneTask`/`tombstoneActionItemsForTask` set `deleted = 1,
    dirty = 1` instead of hard DELETE; display queries filter `deleted = 0`; tombstones propagate to the
    server on the next backup.
  - `TaskViewModel.syncNow()` is a suspend function wired to the injected `SyncEngine`; `MainActivity`
    runs it in a coroutine scope and surfaces the result via Toast ("Cloud sync OK: uploaded N,
    downloaded M" / "Cloud sync failed: ...").
  - DI: `AppModule` provides `A2DDatabase`, `TaskDao`, `SyncDao`, `ApiClient`, `TokenStore`, `SyncEngine`.
  - Dependencies added in `libs.versions.toml` + `app/build.gradle.kts`: retrofit 2.11.0,
    converter-gson 2.11.0, okhttp 4.12.0, logging-interceptor 4.12.0, security-crypto 1.1.0-alpha06,
    work-runtime-ktx 2.9.0.
  - **Login → backend auth wired.** `LoginViewModel` is now `@HiltViewModel` with injected `ApiClient`
    and `TokenStore`; `onContinueClicked()` calls `POST /v1/auth/login` (email + password form fields)
    on `Dispatchers.IO` and, on success, populates `TokenStore` with the access/refresh tokens, expiry,
    user id, and email. `LoginScreen` gained a password `OutlinedTextField` (keyboard type `Password`,
    inline error state). On failure the user sees "Unable to connect. Check your internet and try again."
    (network/parse error) or the HTTP status code/message. The 800ms simulated delay is removed.
- `RoomMigration.MIGRATION_1_2` with `ALTER TABLE` column adds + UUID/`updated_at` backfill and
  `dirty = 1` for every existing row, so the first backup uploads the full dataset.
- Room schema export enabled (`exportSchema = true`, Room Gradle plugin); committed
  `A2D/app/schemas/com.a2d.app.data.local.A2DDatabase/2.json`.
- `RoomMigrationTest` (Robolectric + `room-testing`) covering the v1→v2 migration: data preservation,
  new columns, and backfill. **Note:** the test compiles and is wired into `testDebugUnitTest` but
  currently fails on this ARM64 host because Robolectric needs a native `conscrypt` library that is
  not available (environment limitation, not a code defect); the other 11 unit tests pass.
- **Web dashboard + import/export + auto-sync convergence (FEAT-0002 P3).**
  - Backend `GET /v1/sync/tasks` + `GET /v1/sync/tasks/{syncId}`: read-only task list/detail with
    nested activities (Bear token auth).
  - Backend `GET /v1/sync/export` + `POST /v1/sync/import`: canonical JSON/CSV export and
    validated JSON import with dry-run and conflict policy (`skip`/`replace`/`duplicate`).
    Every applied row gets a fresh `server_updated_at` stamp so the next Android download delivers it.
  - Web UI: `/login` (JS `fetch` to `/v1/auth/login`, JWT in `localStorage`), `/dashboard` (task
    table with expandable activity sub-table, Export JSON / Import JSON buttons, toast notifications).
  - Android auto-sync: `LoginViewModel` calls `syncEngine.sync()` after login success; `TaskViewModel`
    calls `syncEngine.sync()` on creation (app start). Bidirectional convergence — web import reaches
    Android on next sync; Android edits reach cloud on next backup.

### Changed

- `A2D/app/src/main/java/com/a2d/app/ui/MainActivity.kt`: added a `TopAppBar` on the `taskList` route
  with a 3-dot overflow menu (`Icons.Filled.MoreVert`). The menu contains the **Sync** action (with a
  `Refresh` leading icon), wired to the placeholder `TaskViewModel.syncNow()` that returns a status
  string. This keeps the dashboard header clean and avoids misaligning the milestone / Add Task row.
- `A2D/app/src/main/java/com/a2d/app/ui/task/TaskListScreen.kt`: removed the standalone "Sync" button
  from the header; only the icon+text **Add Task** button remains there. The screen now accepts a
  `modifier` parameter so the host `Scaffold` can apply its inner padding.
- `TaskViewModel.syncNow()` now returns a `String` status message so the menu can show feedback
  ("Cloud sync is pending backend integration") until the real `SyncEngine` is wired in.
- **Task card completion (FEAT-0001 / redesign-02 round 3).** Restored the missing task/activity
  edit operations and the per-card affordances from the FEAT-0001 spec + Option B:
  - `TaskViewModel` gained `updateTask(taskId, newName, newDescription)` and
    `updateActivity(taskId, activityId, newDescription)`; `MainActivity` wires them to the list screen.
  - `TaskListScreen.TaskCard` gained inline edit mode (Edit/Done icon + name/description fields) and a
    per-card 3-dot overflow menu (**Edit Task**, **Export CSV**, **Import CSV**, **Move Up**, **Move Down**, **Delete**);
    header tap toggles the activity body with internal scrolling.
  - **Drag-and-drop reordering.** A `DragHandle` composable (using `detectVerticalDragGestures`) lets
    users reorder items by dragging up/down:
    - A drag handle icon appears **before the task name** in each task card header; drag gestures
      trigger `TaskViewModel.moveTask(taskId, up/down)`.
    - A drag handle icon appears **before each activity** in the activity list; drag gestures trigger
      `TaskViewModel.moveActivity(taskId, activityId, up/down)`.
    - Tasks are reordered by swapping their `priority` values in Room; activities are reordered by
      swapping `description`/`achieved` while preserving stable IDs.
    - The task-level **Edit** button was removed from the header and moved into the 3-dot menu as
      **Edit Task**, so the header row now shows drag handle + title + overflow menu only.
  - CSV export/import and move up/down are placeholders (visible Toast feedback) until backend/SAF wiring.
- `A2DDatabase` bumped from version 1 → 2 and now exposes a singleton `getDatabase(context)` that
  installs `MIGRATION_1_2`; `AppModule` delegates to it.
- `TaskEntity` / `ActionItemEntity` gain `syncId`, `updatedAt`, `deleted`, `dirty` fields (defaults
  added so existing call sites compile unchanged).

### Fixed

- **Login JSON type mismatch (cloud sync).** Backend returns `user_id` as a string UUID (e.g.
  `"Za64levcU1nje73vI7xwTQ"`), but `AuthResponse.userId` in the Android client was typed as `Long`,
  causing Gson parsing to fail and the generic "Unable to connect" error. Changed `userId` to `String`
  in `A2DSyncApi.kt` and `TokenStore.kt` (both the data class and the `saveTokens`/`Tokens` signatures).
  Compile passes; login now succeeds on device.

- **Cloud sync 400 (duplicate Authorization headers).** The OkHttp interceptor in `ApiClient` added
  `Authorization: Bearer <token>` to every request, and each Retrofit method also declared
  `@Header("Authorization") token` where callers passed `"Bearer $token"`. This produced two
  Authorization headers (one with a double `Bearer Bearer`), which Cloudflare rejected with
  `400 <html>` before the request reached FastAPI. Removed the per-method `@Header("Authorization")`
  parameters from `A2DSyncApi` (`syncBackup`, `syncUpdates`, `refreshToken`, `logout`) and dropped the
  `token` arguments from the `SyncEngine` / `AuthViewModel` call sites. All sync/auth endpoints now
  return 200 OK from the device.

- **Sign In menu item removed.** Removed the **Sign In** entry from the task-list 3-dot overflow menu in
  `MainActivity`; only **Sync** and **Sign Out** remain, matching the authenticated session state.

- **Tenant directory ownership (backend).** `Deployment/a2d-cloud/deploy.sh` now runs
  `chown -R "$A2D_RUN_USER:$A2D_RUN_GROUP" "$A2D_DATA_DIR/users"` after `migrate-users` so tenant
  directories created by manual CLI runs are owned by the service user. This prevents the
  `PermissionError: [Errno 1] Operation not permitted` that caused 500s on `/v1/sync/backup`.

- Task card duplicate description: the task description is now rendered exactly once per task card
  (in the card header, directly below the task name); the redundant copy previously shown in the
  expanded activity body was removed.
- Activity list scrollbar: the `VerticalScrollbar` / `rememberScrollbarAdapter` APIs turned out to be
  Compose Desktop-only and are not part of the Compose-for-Android artifact, so the build failed with
  `Unresolved reference`. Replaced with a custom `TaskActivityScrollbar` composable driven off
  `LazyListState` (proportional thumb) that renders only when the list is scrollable — visible scrollbars
  now work on Android devices.
- Task drag-and-drop reorder (REDESIGN-02 round 5) and Edit Task/Save task flow (round 5) remain
  fixed on top of the task card redesign.

- Cloud deployment: `deploy.sh` now flattens the `a2d-cloud/` tarball wrapper and chowns the target;
  `lib.sh` creates the service group before the user and uses `ensurepip` for a working pip on
  Python 3.13; `A2D_BIND_HOST` defaults to `0.0.0.0`. See `Deployment/a2d-cloud/README.md` §13.

### Removed

### Security

## [1.1.0] — 2026-12-05 — versionCode 2

Offline user login: local accounts (email/password) and a 6-digit PIN, with the PIN settable from
the task list 3-dot menu (below "Sync").

### Added

- Local Room `users` table (DB version 4 via `MIGRATION_3_4`): `UserEntity` (user_id,
  email, password_hash, pin_hash, group), `UserDao`, and `UserRepositoryImpl` with salted
  SHA-256 hashing for the password and the 6-digit PIN; plaintext credentials are never persisted.
- Local auth state in `TokenStore` (`local_user_id`, `local_authenticated`).
  `TokenStore.isAuthenticated()` checks only the cloud access token; `AuthViewModel` additionally
  honors the local authenticated flag.
- Cloud login now provisions a local user record (id + email + password hash) on the first
  successful login, so the account can sign in offline later.
- Offline fallback in `LoginViewModel.attemptOfflineLogin()`: when the network is unavailable,
  login with email/password (or PIN) is verified against the Room `users` table.
- PIN mode in `LoginScreen` ("Login with PIN (offline)") routes directly to local PIN
  verification; `LoginViewModel.onContinueClicked()` short-circuits to `attemptOfflineLogin()`
  when `usePin` is set.
- PIN setup from the task list top-bar 3-dot menu (below "Sync"): new **Set PIN** item opens a
  `PinSetupDialog`; the entered 6-digit PIN is validated and stored salted on the local user
  record.

### Changed

- `A2DDatabase` version bumped 3 → 4 (`MIGRATION_3_4` creates the `users` table).
- `AuthViewModel` gained `loginOffline`, `loginWithPin`, `provisionLocalAccount`, `setPin`,
  `hasPin`, `getLocalUserId`, offline-aware `isAuthenticated`/`logout`, and a `userEmail`
  getter that reflects the locally provisioned email.

### Release notes (user-facing)

Users can now sign in offline with their email/password or with their 6-digit PIN. The first cloud
login provisions a local account; the PIN can also be set later from the task list 3-dot menu
(below "Sync").

### Build & verification

- Code baseline: pending (all changes uncommitted at time of writing)
- Commit: pending
- Tests: `./gradlew test` → BUILD SUCCESSFUL

## [1.0.0] — 2026-11-06 — versionCode 1

Initial Android release. The app version is defined in `A2D/app/build.gradle.kts`.

### Added

- Task list with per-task cards, activity checkboxes, and delete confirmations.
- Task detail screen with completion badge and activity management.
- Hierarchical two-tier AND-gate completion engine:
  - Tier 1 latches each task's activities.
  - Tier 2 evaluates the task list into a milestone output.
- Room persistence with `TaskEntity` / `ActionItemEntity` cascade relationships.
- Hilt dependency injection for the database, DAO, repository, and gate processors.
- Jetpack Compose + Material 3 UI with task list, task detail, and logic-gate screens.
- Standalone logic-gate playground for manual pulse testing.

### Security

- Release signing uses the local `A2D/a2d-release-key.jks` referenced by `A2D/keystore.properties`;
  the keystore is not committed.

### Release notes (user-facing)

Initial release of A2D: create tasks, break them into activities, and track completion with a
hierarchical AND-gate progress system. Includes a logic-gate playground for testing gate behavior.

### Build & verification

- Code baseline: `8d3b7f4`
- Commit: `pending` — no release commit/tag has been created
- Tests: `./gradlew test` → 11 tests (recorded baseline in README §6)
- Build: `./gradlew assembleDebug` → `A2D/app/build/outputs/apk/debug/app-debug.apk`
- Release status: Play Store submission pending
- `MainActivity` 3-dot menu gained a **Sign In** item (person icon) that navigates to the `login`
  route, so users can authenticate before tapping Sync. Previously the `login` route existed but was
  unreachable from the task list, so `SyncEngine.sync()` always short-circuited with
  "Not authenticated".

- **Logout functionality (FEAT-0003)** — secure session termination, end-to-end:
  - `POST /v1/auth/logout` backend endpoint revokes all refresh tokens for the authenticated user
    (`a2d-cloud/app/api/auth.py`); added `test_logout_success` / `test_logout_unauthorized` tests.
  - Android: `A2DSyncApi.logout()` (`POST /v1/auth/logout` with Bearer header) and a new
    `@HiltViewModel AuthViewModel` that calls the endpoint, clears local tokens via
    `TokenStore.clearTokens()`, and exposes a `LogoutState` StateFlow.
  - `MainActivity`: 3-dot menu gained a **Sign Out** item (ExitToApp icon) that triggers
    `AuthViewModel.logout()`; `LaunchedEffect` observes `LogoutState.Success`, resets the state, and
    navigates to the `login` route (`popUpTo("taskList") { inclusive = true }`).

