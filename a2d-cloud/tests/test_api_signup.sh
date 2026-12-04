#!/usr/bin/env bash
set -euo pipefail

# Test the self-service sign-up flow:
#   POST /v1/auth/signup -> login -> /me
# Usage:
#   BASE=http://localhost:8000 EMAIL=newuser@example.com PASSWORD=newpass123 NAME="New User" \
#     ./a2d-cloud/tests/test_api_signup.sh

BASE="${BASE:-http://localhost:8000}"
EMAIL="${EMAIL:-newuser@example.com}"
PASSWORD="${PASSWORD:-newpass123}"
NAME="${NAME:-New User}"

echo "=== 0. Health check ==="
curl -s "$BASE/healthz"
echo

echo "=== 1. Sign-up (POST /v1/auth/signup) ==="
SIGNUP_RESPONSE=$(curl -s -X POST "$BASE/v1/auth/signup" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  --data-urlencode "email=$EMAIL" \
  --data-urlencode "password=$PASSWORD" \
  --data-urlencode "name=$NAME")
echo "$SIGNUP_RESPONSE"

echo "=== 2. Duplicate sign-up should return 409 ==="
DUP_RESPONSE=$(curl -s -o /tmp/dup_resp.json -w "HTTP:%{http_code}\n" \
  -X POST "$BASE/v1/auth/signup" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  --data-urlencode "email=$EMAIL" \
  --data-urlencode "password=$PASSWORD" \
  --data-urlencode "name=$NAME")
echo "$DUP_RESPONSE"
cat /tmp/dup_resp.json
echo

echo "=== 3. Login after sign-up ==="
LOGIN_RESPONSE=$(curl -s -X POST "$BASE/v1/auth/login" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  --data-urlencode "email=$EMAIL" \
  --data-urlencode "password=$PASSWORD")
echo "$LOGIN_RESPONSE"
TOKEN=$(printf '%s' "$LOGIN_RESPONSE" | python3 -c "import sys,json; print(json.load(sys.stdin)['access_token'])")
echo "TOKEN length: ${#TOKEN}"

echo "=== 4. /me should include name ==="
curl -s "$BASE/v1/auth/me" -H "Authorization: Bearer $TOKEN"
echo

echo "=== 5. /tasks should return empty list (fresh tenant) ==="
curl -s "$BASE/v1/sync/tasks" -H "Authorization: Bearer $TOKEN"
echo

echo "=== 6. Logout ==="
curl -s -X POST "$BASE/v1/auth/logout" -H "Authorization: Bearer $TOKEN"
echo

echo "Done."