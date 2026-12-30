#!/usr/bin/env bash
# One-time bootstrap on a fresh development instance, using RustFS CLI 0.1.38.
set -euo pipefail
: "${S3_SECRET_KEY:?}" "${RUSTFS_SECRET_KEY:?}"
test "$S3_BUCKET" = startrail-media
test "$S3_ENDPOINT" = http://127.0.0.1:19580
curl -fsS --retry 20 --retry-connrefused --retry-delay 2 "$S3_ENDPOINT/health" >/dev/null
alias_name="orbit$RANDOM$$"
rc alias set "$alias_name" "$S3_ENDPOINT" "$RUSTFS_ACCESS_KEY" "$RUSTFS_SECRET_KEY" >/dev/null
trap 'rc alias remove "$alias_name" >/dev/null' EXIT
rc bucket create "$alias_name/$S3_BUCKET"
rc admin user add "$alias_name" "$S3_ACCESS_KEY" "$S3_SECRET_KEY"
rc admin policy create "$alias_name" poster infra/poster-policy.json
rc admin policy attach "$alias_name" poster --user "$S3_ACCESS_KEY"
