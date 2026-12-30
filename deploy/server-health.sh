#!/bin/bash
set -eu
case "$SPRING_PROFILES_ACTIVE" in
  api)
    exec 3<>/dev/tcp/127.0.0.1/18080
    printf 'GET /actuator/health HTTP/1.0\r\nHost: localhost\r\nConnection: close\r\n\r\n' >&3
    read -r proto code rest <&3
    test "$code" = 200 ;;
  worker)
    test -s "$WORKER_HEARTBEAT_FILE"
    age=$(( $(date +%s) - $(stat -c %Y "$WORKER_HEARTBEAT_FILE") ))
    (( age >= 0 && age < 150 )) ;;
  *) exit 1 ;;
esac
