#!/bin/sh
# Run with "sh release.sh ...". Each version is an explicit local image tag.
set -eu
cd "$(dirname "$0")"
umask 077
fail() { echo "$*" >&2; exit 1; }
check_tag() {
    case "$1" in ''|latest|[!a-zA-Z0-9]*|*[!a-zA-Z0-9_.-]*) fail "Invalid version: $1";; esac
    [ "${#1}" -le 64 ] || fail "Tag too long"
}
part() { case "$1" in web|server) ;; *) fail 'Expected web or server';; esac; }
bundle() {
    part "$1"; check_tag "$2"
    name="startrail-$1-$2.tar"
    image="startrail-$1:$2"
}
dc() { docker compose --env-file .env -f compose.yaml "$@"; }
versions() {
    [ -f "versions/$1" ] || fail "No $1 deployment"
    read -r WEB_VERSION SERVER_VERSION < "versions/$1"
    check_tag "$WEB_VERSION"; check_tag "$SERVER_VERSION"
    export WEB_VERSION SERVER_VERSION
}
ready() {
    docker image inspect "startrail-web:$WEB_VERSION" >/dev/null
    docker image inspect "startrail-server:$SERVER_VERSION" >/dev/null
    dc config -q
}
case "${1:-}" in
  export)
    bundle "${2:-}" "${3:-}"
    mkdir -p releases; cd releases
    [ ! -e "$name" ] || fail "Archive already exists"
    docker image save -o "$name.partial" "$image"
    mv "$name.partial" "$name"
    sha256sum "$name" > "$name.sha256"; exit ;;
  import)
    bundle "${2:-}" "${3:-}"
    cd releases
    expected=$(awk 'NR==1 {print $1}' "$name.sha256")
    actual=$(sha256sum "$name" | cut -d' ' -f1)
    [ "$expected" = "$actual" ] || fail 'Checksum mismatch'
    docker image load -i "$name"
    docker image inspect "$image" >/dev/null; exit ;;
esac
[ -f .env ] || fail 'Create deploy/.env first'
mkdir -p versions
if [ ! -d tls ]; then mkdir -m 755 tls; fi
action=${1:-}
case "$action" in
  status) versions current; dc ps; exit ;;
  check|deploy)
    WEB_VERSION=${2:-}; SERVER_VERSION=${3:-$WEB_VERSION}
    check_tag "$WEB_VERSION"; check_tag "$SERVER_VERSION"
    export WEB_VERSION SERVER_VERSION ;;
  web|server)
    versions current
    check_tag "${2:-}"
    if [ "$action" = web ]; then WEB_VERSION=$2; else SERVER_VERSION=$2; fi ;;
  rollback) versions previous ;;
  *) fail 'Use check|deploy WEB_TAG [SERVER_TAG], web|server TAG, status, rollback, export|import PART TAG' ;;
esac
ready
[ "$action" != check ] || exit 0
# Save the last healthy pair before any change. Never revert a database automatically.
pair="$WEB_VERSION $SERVER_VERSION"
if [ -s versions/current ] && [ "$(cat versions/current)" != "$pair" ]; then
    cp versions/current versions/previous.tmp
    mv versions/previous.tmp versions/previous
fi
if [ "$action" = web ]; then
    dc up -d --no-deps --wait --wait-timeout 90 web
else
    dc stop worker
    dc up -d --wait --wait-timeout 180 api
    if [ "$action" = server ]; then
        dc up -d --no-deps --wait --wait-timeout 180 worker
    else
        dc up -d --wait --wait-timeout 180
    fi
fi
printf '%s\n' "$pair" > versions/current.tmp
mv versions/current.tmp versions/current
dc ps
