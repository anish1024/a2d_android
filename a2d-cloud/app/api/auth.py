"""Authentication API routes."""
import re
import time
import secrets
import uuid

from fastapi import APIRouter, Form, HTTPException, Header, Depends
from sqlalchemy import text

from app.control_db import get_control_session
from app.security import verify_password, hash_password, generate_token
from app.config import get_settings
from app.api.dependencies import get_current_user
from app.tenant import get_tenant_store


router = APIRouter(prefix="/v1/auth", tags=["auth"])

settings = get_settings()

_EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")


@router.post("/login")
async def login(email: str = Form(...), password: str = Form(...)):
    """Authenticate a user and return access + refresh tokens."""
    email = email.strip().lower()
    if not _EMAIL_RE.match(email):
        raise HTTPException(status_code=422, detail="Invalid email address")

    with get_control_session() as session:
        row = session.execute(
            text(
                "SELECT id, email, password_hash, is_active, created_at, name "
                "FROM users WHERE email = :email"
            ),
            {"email": email},
        ).fetchone()

    if row is None:
        raise HTTPException(status_code=401, detail="Invalid credentials")

    user_id, user_email, password_hash, is_active, created_at, user_name = row

    if not is_active:
        raise HTTPException(status_code=401, detail="Account disabled")

    if not verify_password(password, password_hash):
        raise HTTPException(status_code=401, detail="Invalid credentials")

    now = int(time.time())
    access_token = generate_token(
        user_id, device_id="", ttl_seconds=settings.access_token_ttl_seconds, email=user_email, name=user_name
    )
    refresh_token = generate_token(
        user_id, device_id="", ttl_seconds=settings.refresh_token_ttl_seconds, email=user_email
    )

    return {
        "access_token": access_token,
        "refresh_token": refresh_token,
        "token_type": "bearer",
        "expires_in": settings.access_token_ttl_seconds,
        "user_id": user_id,
        "email": user_email,
        "name": user_name,
    }


@router.post("/logout")
async def logout(current_user: dict = Depends(get_current_user)):
    """Logout the current user by revoking all their refresh tokens."""
    user_id = current_user.get("sub")
    now = int(time.time())
    if not user_id:
        raise HTTPException(status_code=401, detail="User id missing")

    with get_control_session() as session:
        session.execute(
            text("UPDATE refresh_tokens SET revoked_at = :now "
                 "WHERE user_id = :user_id AND revoked_at IS NULL"),
            {"now": now, "user_id": user_id},
        )
    return {"detail": "Successfully logged out"}


@router.get("/refresh")
async def refresh_token(user: dict = Depends(get_current_user)):
    """Issue a fresh access + refresh token for an authenticated user.

    The caller must present a valid Bearer access token. This rotates the
    short-lived access token (and issues a new refresh token) so a worker can
    keep syncing without re-entering credentials.
    """
    user_id = user.get("sub")
    if not user_id:
        raise HTTPException(status_code=401, detail="Token missing user id")

    device_id = user.get("device_id", "")
    email = user.get("email")
    access_token = generate_token(
        user_id, device_id=device_id, ttl_seconds=settings.access_token_ttl_seconds, email=email
    )
    refresh_token = generate_token(
        user_id, device_id=device_id, ttl_seconds=settings.refresh_token_ttl_seconds, email=email
    )

    return {
        "access_token": access_token,
        "refresh_token": refresh_token,
        "token_type": "bearer",
        "expires_in": settings.access_token_ttl_seconds,
        "user_id": user_id,
    }


@router.post("/signup")
async def signup(
    email: str = Form(...),
    password: str = Form(...),
    name: str = Form(...),
):
    """Create a new user account and provision a tenant database."""
    email = email.strip().lower()
    if not _EMAIL_RE.match(email):
        raise HTTPException(status_code=422, detail="Invalid email address")
    if len(password) < 6:
        raise HTTPException(status_code=422, detail="Password too short")
    if not name.strip():
        raise HTTPException(status_code=422, detail="Name required")

    # Hash password
    password_hash = hash_password(password)

    # Check for duplicate email
    with get_control_session() as session:
        existing = session.execute(
            text("SELECT id FROM users WHERE email = :email"),
            {"email": email},
        ).fetchone()
        if existing:
            raise HTTPException(status_code=409, detail="User already exists")

        # Insert new user with name
        user_id = str(uuid.uuid4())
        now = int(time.time() * 1000)
        session.execute(
            text(
                "INSERT INTO users (id, email, password_hash, name, is_active, created_at) "
                "VALUES (:uid, :email, :hash, :name, 1, :created_at)"
            ),
            {
                "uid": user_id,
                "email": email,
                "hash": password_hash,
                "name": name.strip(),
                "created_at": now,
            },
        )

        # Provision tenant database
        tenant_store = get_tenant_store()
        tenant_store.provision_tenant(user_id)

    return {"detail": "Account created – please log in"}


@router.get("/me")
async def me(current_user: dict = Depends(get_current_user)):
    """Return the email address and name of the currently authenticated user."""
    return {
        "email": current_user.get("email", current_user.get("sub", "")),
        "name": current_user.get("name", ""),
    }
