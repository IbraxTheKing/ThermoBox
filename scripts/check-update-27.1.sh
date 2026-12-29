#!/usr/bin/env bash
# The update of a real server from this version (26.12.1 and later) to the 27.1 LTS published on
# GitHub, as an administrator does it from a client. After mvn -Pdeploy package, with MySQL:
#
#   check-update-27.1.sh refused  Java 23: 27.1 is offered, the server says it needs Java 25
#   check-update-27.1.sh installed  Java 25: 27.1 is installed, and runs on the same database
#   check-update-27.1.sh docker <image>  the same, in the image of this version
#
# THERMOBOX_DB_USER / THERMOBOX_DB_PASSWORD, root password in MYSQL_ROOT_PASSWORD ("root" by
# default). It works in a database of its own, thermobox_update, dropped at the start.
set -euo pipefail
cd "$(dirname "$0")/.."
MODE=$1 IMAGE=${2:-} TARGET=${TARGET:-27.1.0-lts}

PORT=${PORT:-18080} API=http://127.0.0.1:${PORT:-18080}/api/v2
DATA=$(mktemp -d); LOG=$DATA.log; OUT=$DATA.out
export THERMOBOX_DATA_DIR=$DATA THERMOBOX_HTTP_HOST=127.0.0.1 THERMOBOX_HTTP_PORT=$PORT
export THERMOBOX_DB_URL="jdbc:mysql://127.0.0.1:3306/thermobox_update?allowPublicKeyRetrieval=true&useSSL=false"
export THERMOBOX_ADMIN_PASSWORD=Provisional-1234 THERMOBOX_UPDATE_CHECK=false THERMOBOX_DRIVER=simulated
export THERMOBOX_GITHUB_TOKEN=${GH_TOKEN:-}
mysql -h 127.0.0.1 -uroot -p"${MYSQL_ROOT_PASSWORD:-root}" -e "DROP DATABASE IF EXISTS thermobox_update; CREATE DATABASE thermobox_update CHARACTER SET utf8mb4; GRANT ALL ON thermobox_update.* TO '${THERMOBOX_DB_USER:-thermobox}'@'%';" 2>/dev/null

PID=
log() { if [ "$MODE" = docker ]; then docker logs thermobox-update 2>&1; else cat "$LOG"; fi; }
fail() { echo "::error::$1"; echo "--- last answer"; cat "$OUT" 2>/dev/null; echo; echo "--- server"; log | tail -60; exit 1; }
stop() { [ -z "$PID" ] || { kill "$PID" 2>/dev/null; wait "$PID" 2>/dev/null; }; [ "$MODE" != docker ] || docker rm -f thermobox-update >/dev/null 2>&1; }
trap 'stop || true' EXIT
call() { local m=$1 p=$2; shift 2; curl -s -o "$OUT" -w '%{http_code}' -X "$m" -H "Authorization: Bearer ${TOKEN:-}" -H 'Content-Type: application/json' "$@" "$API$p" || true; }
expect() { [ "$1" = "$2" ] || fail "$3: HTTP $2 instead of $1"; }
login() { # tried again: a server answers a moment before its first account exists
  for _ in 1 2 3 4; do
    [ "$(TOKEN='' call POST /auth/login -d "{\"username\":\"admin\",\"password\":\"$1\"}")" = 200 ] && { TOKEN=$(jq -r .token "$OUT"); return; }
    sleep 1
  done
  fail "login"
}

if [ "$MODE" = docker ]; then
  docker run -d --name thermobox-update --network host \
    -e THERMOBOX_HTTP_PORT -e THERMOBOX_DB_URL -e THERMOBOX_DB_USER -e THERMOBOX_DB_PASSWORD -e THERMOBOX_JWT_SECRET \
    -e THERMOBOX_ADMIN_PASSWORD -e THERMOBOX_UPDATE_CHECK -e THERMOBOX_DRIVER -e THERMOBOX_GITHUB_TOKEN "$IMAGE" >/dev/null
else
  sh scripts/thermobox-rest.sh deploy >"$LOG" 2>&1 & PID=$!
fi
for _ in $(seq 1 90); do curl -sf "$API/server" >/dev/null && break; sleep 1; done
curl -sf "$API/server" >/dev/null || fail "the server does not answer"
login "$THERMOBOX_ADMIN_PASSWORD"
expect 2 "$(call POST /auth/password -d "{\"currentPassword\":\"$THERMOBOX_ADMIN_PASSWORD\",\"newPassword\":\"Checked-by-the-CI-42\"}" | cut -c1)" "password"
login 'Checked-by-the-CI-42'

echo "== offered"
expect 200 "$(call POST /updates/check)" "check"
jq -c '{installedVersion, error, updateAvailable, available: [.available[].version]}' "$OUT"
jq -e --arg v "$TARGET" '.available | any(.version == $v and .prerelease == false)' "$OUT" >/dev/null || fail "$TARGET is not offered"
jq -e '.available | all(.prerelease == false)' "$OUT" >/dev/null || fail "a pre-release is offered on the stable channel"
expect 200 "$(call GET "/updates/$TARGET")" "preparation"
jq -r '.checks[] | "\(.level)  \(.title)"' "$OUT"

if [ "$MODE" = refused ]; then
  jq -e '.checks | any(.level == "BLOCKING" and (.title | contains("needs Java 25")))' "$OUT" >/dev/null || fail "Java 25 is not asked for"
  code=$(call POST "/updates/$TARGET/install" -d '{"backupDatabase":true,"acceptRisks":true}')
  [ "${code:0:1}" = 4 ] || fail "installed on an older Java: HTTP $code"
  echo "Refused before the download (HTTP $code): OK"
  exit 0
fi

echo "== installed"
expect 2 "$(call POST "/updates/$TARGET/install" -d '{"backupDatabase":true,"acceptRisks":true}' | cut -c1)" "installation"
version=
for _ in $(seq 1 180); do
  if [ "$(call GET /updates)" = 200 ]; then
    version=$(jq -r .installedVersion "$OUT")
    [ "$(jq -r '.installation.state' "$OUT")" != FAILED ] || fail "the installation failed"
    # DONE is written by the new version, within a minute
    [ "$version" = "$TARGET" ] && [ "$(jq -r '.installation.state' "$OUT")" = DONE ] && break
  fi
  sleep 1
done
jq -r '.installation.steps[]? | "\(.state)  \(.title)  \(.detail)"' "$OUT"
[ "$version" = "$TARGET" ] || fail "the server runs $version"
[ "$(jq -r '.installation.state' "$OUT")" = DONE ] || fail "the installation is not finished"
echo "== the accounts are still there"
login 'Checked-by-the-CI-42'
expect 200 "$(call GET /server)" "server"; jq -c '{version, features}' "$OUT"
echo "Update to $TARGET: OK"
