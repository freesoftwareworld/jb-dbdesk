#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d)
trap 'pg_ctl -D "$tmp/data" -m fast -w stop >/dev/null 2>&1 || true; rm -rf "$tmp"' EXIT
export DESK_TEST_PORT=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
export DESK_TEST_PASS=$(openssl rand -hex 18)
echo "$DESK_TEST_PASS" > "$tmp/password"
initdb -D "$tmp/data" -U desk --pwfile="$tmp/password" -A scram-sha-256 --locale=C -E UTF8 > /dev/null
pg_ctl -D "$tmp/data" -l "$tmp/log" -o "-h 127.0.0.1 -k $tmp -p $DESK_TEST_PORT" -w start
./gradlew check buildPlugin
