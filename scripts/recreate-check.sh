#!/usr/bin/env bash
# Run only against the disposable S1 Compose stack after its first successful write.
set -euo pipefail
cd "$(dirname "$0")/.."
dc() { docker compose -f compose.yaml "$@"; }
for service in postgres rustfs; do
  id=$(dc ps -q "$service")
  test -n "$id"
  if [[ "$service" == postgres ]]; then old_pg=$id; else old_s3=$id; fi
done
dc up -d --force-recreate --wait postgres rustfs
for service in postgres rustfs; do
  id=$(dc ps -q "$service")
  test -n "$id"
  if [[ "$service" == postgres ]]; then old=$old_pg; else old=$old_s3; fi
  test "$old" != "$id"
  printf '%s recreated %s -> %s\n' "$service" "${old:0:12}" "${id:0:12}"
done
dc exec -T postgres psql -U "${DB_USER:?}" -d startrail -Atc "SELECT label FROM system_entries WHERE code='app'" | grep -Fx '星轨'
curl -fsS --retry 20 --retry-connrefused --retry-delay 2 "${S3_ENDPOINT:?}/health"
