#!/bin/sh
# Read-only public checks. No sign-in, poster fetch, import or external requests.
set -eu
base=${1:?Usage: sh smoke.sh http://127.0.0.1:18088}
base=${base%/}
case "$base" in http://*|https://*) ;; *) exit 2 ;; esac
tmp=$(mktemp -d)
trap 'rm -f "$tmp/headers" "$tmp/body" "$tmp/index"; rmdir "$tmp"' EXIT
request() {
    actual=$(curl -sS --max-time 15 -D "$tmp/headers" -o "$tmp/body" -w '%{http_code}' "$base$1")
    [ "$actual" = "$2" ] || { echo "$1 returned $actual, expected $2" >&2; exit 1; }
}
request /healthz 204
request / 200
grep -iq '^Cache-Control: no-cache' "$tmp/headers"
grep -iq '^X-Content-Type-Options: nosniff' "$tmp/headers"
cp "$tmp/body" "$tmp/index"
asset=$(grep -oE '/assets/[^"]+\.js' "$tmp/index" | head -1)
[ -n "$asset" ]
request "$asset" 200
grep -iq '^Cache-Control: .*immutable' "$tmp/headers"
request /assets/missing-s61.js 404
request /subject/123 200
cmp "$tmp/body" "$tmp/index"
request /api/v1/system/info 200
grep -q '"phase"' "$tmp/body"
request /api/v1/auth/csrf 200
grep -q '"token"' "$tmp/body"
request /api/v1/subjects?limit=1 200
grep -q '"items"' "$tmp/body"
request /actuator/health 404
request /v3/api-docs 404
echo 'PASS SPA, cache, headers, API, session, catalog and management isolation'
