#!/usr/bin/env bash
set -euo pipefail

# Test the export API endpoints (JSON and CSV).
#
# Usage:
#   BASE=https://devapp8000.anisandbox.org \
#   EMAIL=importtest@example.com PASSWORD=importpass123 \
#   ./a2d-cloud/tests/test_api_export.sh

BASE="${BASE:-https://devapp8000.anisandbox.org}"
EMAIL="${EMAIL:-importtest@example.com}"
PASSWORD="${PASSWORD:-importpass123}"

TMP_DIR=$(mktemp -d)
trap 'rm -rf "$TMP_DIR"' EXIT

echo "=== 0. Health check ==="
curl -s "$BASE/healthz"
echo

echo "=== 1. Login ==="
LOGIN_RESPONSE=$(curl -s -X POST "$BASE/v1/auth/login" \
  -H "Content-Type: application/x-www-form-urlencoded" \
  --data-urlencode "email=$EMAIL" \
  --data-urlencode "password=$PASSWORD")
echo "$LOGIN_RESPONSE"

TOKEN=$(printf '%s' "$LOGIN_RESPONSE" | python3 -c "import sys,json; print(json.load(sys.stdin)['access_token'])")
echo "TOKEN length: ${#TOKEN}"

echo "=== 2. /me ==="
curl -s "$BASE/v1/auth/me" -H "Authorization: Bearer $TOKEN"
echo

echo "=== 3. Export JSON (GET /v1/sync/export?format=json&includeDeleted=false) ==="
curl -s -D "$TMP_DIR/export_json.headers" -o "$TMP_DIR/export.json" -w "HTTP:%{http_code}\n" \
  "$BASE/v1/sync/export?format=json&includeDeleted=false" \
  -H "Authorization: Bearer $TOKEN"
cat "$TMP_DIR/export_json.headers"
echo "--- body preview ---"
head -c 300 "$TMP_DIR/export.json"
echo

python3 - "$TMP_DIR/export.json" <<'PY'
import json, sys
with open(sys.argv[1], encoding="utf-8") as fh:
    doc = json.load(fh)
assert doc.get("format") == "a2d.tasks", doc.get("format")
assert doc.get("formatVersion") == 1, doc.get("formatVersion")
assert isinstance(doc.get("tasks"), list), type(doc.get("tasks"))
print(f"JSON valid: format={doc['format']} formatVersion={doc['formatVersion']} tasks={len(doc['tasks'])}")
PY

echo "=== 4. Export CSV (GET /v1/sync/export?format=csv&includeDeleted=false) ==="
curl -s -D "$TMP_DIR/export_csv.headers" -o "$TMP_DIR/export.csv" -w "HTTP:%{http_code}\n" \
  "$BASE/v1/sync/export?format=csv&includeDeleted=false" \
  -H "Authorization: Bearer $TOKEN"
cat "$TMP_DIR/export_csv.headers"
echo "--- body preview ---"
head -n 3 "$TMP_DIR/export.csv"
echo

echo "=== 5. Logout ==="
curl -s -X POST "$BASE/v1/auth/logout" -H "Authorization: Bearer $TOKEN"
echo

echo "Done."