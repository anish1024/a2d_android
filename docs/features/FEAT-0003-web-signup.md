# FEAT-0003 — Web Dashboard Sign-Up

- Status: Design
- Owner: project maintainer
- Last updated: 2026-11-27
- Related: [FEAT-0002-cloud-sync](FEAT-0002-cloud-sync.md), [docs/api routes](./../../A2D/README.md)
- Decisions resolved: UUID user ID confirmed safe for Android (TokenStore / A2DSyncApi already treat `userId` as `String`); `name` column added to `users` table and returned on login for the Welcome message.

## 1. Problem

Today the Web dashboard at `/login` accepts credentials only for an account that already exists on the server (created via `app.cli create-user`). There is no self-service sign-up path. New users cannot register through the browser, and tenants cannot be created through the dashboard.

The root cause of the recent `/v1/sync/tasks` 500 for user `tester@example.com` was a missing / inaccessible tenant database (`data/users/<userId>/tasks.db`) — the account existed in the control DB but its tenant was never provisioned (or the file became unreadable). A sign-up flow that atomically creates both the control-DB user row **and** provisions the tenant DB in the same request would prevent this class of “tenant missing” errors going forward.

## 2. Goals

1. Self-service account registration from the Web dashboard login page.
2. On successful registration: insert user into `users` (control DB) and provision the user's tenant directory + SQLite file (tenant DB) in one request.
3. After registration, redirect to `/login` so the user can sign in immediately.
4. Idempotent re-provisioning: calling sign-up for an existing email returns a clear error (`409`) instead of crashing.

## 3. Non-goals (v1)

- OAuth / social login / OIDC.
- Email verification or confirmation flow.
- Password reset / forgot password.
- Direct web editing of tasks (deferred per FEAT-0002 §6).
- Standalone “Create account” page; sign-up is embedded in the login page.

## 4. User-facing changes

### 4.1 Login page (`login.html`)

Add a secondary **"Create Account"** button below the existing login form. Clicking it reveals an inline registration form with three fields:

- **Full Name** (`text`, required)
- **Email** (`email`, required)
- **Password** (`password`, required, min 6 chars)

A **"Register"** button submits via `POST /v1/auth/signup` (form-encoded). On success → redirect to `/login`. On failure → show error inline.

The login form itself is unchanged. Both forms share the same `#login-error` red error block.

### 4.2 Dashboard (`dashboard.html`)

The welcome banner now shows the user's **name** (from the login response) instead of the email: `Welcome <name>!!`. `fetchUserInfo()` should prefer `data.name` and fall back to `data.email` if `name` is missing.

## 5. Backend changes

### 5.1 New route `POST /v1/auth/signup` (`app/api/auth.py`)

```python
@router.post("/signup")
async def signup(email: str = Form(...), password: str = Form(...), name: str = Form(...)):
```

**Request**: form-encoded fields `email`, `password`, `name`.  
**Response**: `{"detail": "Account created – please log in"}` on success. Errors use standard HTTP status codes:
- `422` invalid email / password too short / name empty
- `409` email already registered
- `500` internal failure during tenant provisioning

**Behavior**:
1. Normalise `email` (strip + lowercase).
2. Validate email regex (same `_EMAIL_RE` as login).
3. Validate `len(password) >= 6` and `name` non-empty.
4. Hash password with `hash_password(password)` (same scheme as login).
5. In one control-DB transaction:
   - Check `SELECT id FROM users WHERE email = :email` → if row exists, return `409`.
   - `INSERT INTO users (id, email, password_hash, name, is_active, created_at)` with a UUID `id` and the submitted `name`.
   - Call `tenant_store.provision_tenant(user_id)` → creates `$DATA_DIR/users/<userId>/tasks.db` and runs the tenant DDL (`CREATE TABLE IF NOT EXISTS …`) plus the initial `user_state` row.

**Login response change** (`POST /v1/auth/login`): include the user's `name` so the dashboard can render `Welcome <name>!!`. The `/v1/auth/me` endpoint should also return `name`.

### 5.2 Password hashing helpers (`app/security.py`)

Add two functions used by both login and sign-up:

```python
def hash_password(password: str) -> str:
    salt = os.urandom(16)
    dk = hashlib.pbkdf2_hmac('sha256', password.encode('utf-8'), salt, 100000)
    return (salt + dk).hex()   # or 'salt$hash' — must match verify_password
```

`verify_password` already exists; `hash_password` must be the corresponding inverse so login continues to work after sign-up sets the hash.

### 5.3 Tenant provisioning (`app/tenant.py`)

No change required to the implementation — `TenantStore.provision_tenant(user_id)` already creates the directory, SQLite file, and DDL tables idempotently.

**One cleanup already planned**: remove the dead `idempotency_keys` `CREATE TABLE IF NOT EXISTS` block from `provision_tenant()` (see the idempotency-docs alignment). That table lives in the control DB only, per FEAT-0002 §10.2.

### 5.4 Data model

No new tables or columns. Uses existing `users` (control DB) and tenant DDL (`user_state`, `tasks`, `action_items`). The `users` table now also has a `name TEXT` column; login response returns it for the Welcome message.

## 6. Failure modes & mitigations

| Failure | Cause | Mitigation |
|---------|-------|------------|
| `PermissionError` creating `data/users/<uid>/` | Directory missing or owned by wrong user | Ensure `data/users/` exists (`mkdir -p`) and is owned by the backend user (`chown -R a2dcloud:a2dcloud`). Backend runs as `a2dcloud`. |
| Duplicate email registration | Race or re-attempt | `users.email` is `UNIQUE`; `INSERT` raises `IntegrityError` → catch and return `409`. |
| Password-hash mismatch | `hash_password` / `verify_password` diverge | Unit-test both together; keep them co-located in `security.py`. |
| Tenant provisioning half-fails | User row inserted but `provision_tenant()` throws | Wrap user insert + tenant provisioning in one control-DB transaction (rollback on exception). |
| Re-provisioning an existing tenant | `provision_tenant` uses `CREATE TABLE IF NOT EXISTS` / `INSERT OR IGNORE` | Safe to call repeatedly; no duplicate rows. |

## 7. Open questions / decisions needed

1. **User ID format**: generate a UUID (`str(uuid.uuid4())`) or reuse an existing scheme? **Decision (accepted)**: UUID for simplicity; Android compatibility confirmed (`TokenStore` / `A2DSyncApi` already use `userId: String`, so a UUID string is handled seamlessly).
2. **Name field**: added to `users` table; login response returns `name` for the Welcome message. **Decision (accepted)**.
3. **Success redirect**: go directly to `/login` (auto-login later deferred). **Decision (accepted)**.
4. **Rate limiting**: no rate limit on `/v1/auth/signup` in v1; revisit if abuse appears. **Decision (accepted)**.

## 8. Definition of done

- `POST /v1/auth/signup` endpoint exists and returns 200 on success, 409 on duplicate email, 422 on invalid input.
- Sign-up creates the tenant directory `$DATA_DIR/users/<userId>/` (mode `0700`) and `tasks.db` with correct DDL.
- Login page has a working "Create Account" button that shows/hides the registration form.
- After successful sign-up, browser redirects to `/login`.
- Login response includes the user's `name`; dashboard Welcome banner displays `Welcome <name>!!`.
- `./gradlew compileDebugKotlin` unaffected (Android untouched).
- Backend unit/test coverage added for sign-up endpoint (existing test patterns under `a2d-cloud/tests/`).
- This document updated to "Implemented" with commit SHA once merged.
