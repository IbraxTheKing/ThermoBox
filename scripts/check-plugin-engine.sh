#!/usr/bin/env bash
# The plugin engine as an administrator uses it, on a server that runs (CI, or by hand after
# mvn -Pdeploy package): no plugin support at first, PluginEngine.jar installed through the API,
# a plugin approved and called, a restart, then the engine removed. Prints the memory at each step.
#
# Needs MySQL (THERMOBOX_DB_USER / THERMOBOX_DB_PASSWORD, root password in MYSQL_ROOT_PASSWORD,
# "root" by default): it works in a database of its own, thermobox_engine, dropped at the start.
set -euo pipefail
cd "$(dirname "$0")/.."

PORT=${PORT:-18080}
DATA=$(mktemp -d)
LOG=$DATA/server.log
API=http://127.0.0.1:$PORT/api/v2
export THERMOBOX_DATA_DIR=$DATA THERMOBOX_HTTP_HOST=127.0.0.1 THERMOBOX_HTTP_PORT=$PORT
export THERMOBOX_DB_URL="jdbc:mysql://127.0.0.1:3306/thermobox_engine?allowPublicKeyRetrieval=true&useSSL=false"
export THERMOBOX_ADMIN_PASSWORD=Provisional-1234 THERMOBOX_UPDATE_CHECK=false THERMOBOX_DRIVER=simulated

mysql -h 127.0.0.1 -uroot -p"${MYSQL_ROOT_PASSWORD:-root}" -e "DROP DATABASE IF EXISTS thermobox_engine; CREATE DATABASE thermobox_engine CHARACTER SET utf8mb4; GRANT ALL ON thermobox_engine.* TO '${THERMOBOX_DB_USER:-thermobox}'@'%';" 2>/dev/null

PID=
fail() { echo "::error::$1"; echo "--- server"; tail -60 "$LOG"; exit 1; }
trap '[ -n "$PID" ] && kill "$PID" 2>/dev/null; wait 2>/dev/null; rm -rf "$DATA"' EXIT
start() {
  # With the options of a small machine: the engine must fit in them too
  java @docker/rest/small.jvmopts -jar deploy/RestServer.jar >>"$LOG" 2>&1 & PID=$!
  for _ in $(seq 1 90); do curl -sf "$API/server" >/dev/null && return; kill -0 "$PID" 2>/dev/null || fail "the server stopped"; sleep 1; done
  fail "the server does not answer"
}
stop() { kill "$PID"; wait "$PID" 2>/dev/null || true; PID=; }
memory() { echo "memory, $1: $(( $(awk '/^VmRSS/{print $2}' "/proc/$PID/status") / 1024 )) MB"; }
features() { curl -sf "$API/server" | jq -r '.features | join(" ")'; }
call() { local m=$1 p=$2; shift 2; curl -s -o "$DATA/out" -w '%{http_code}' -X "$m" -H "Authorization: Bearer $TOKEN" "$@" "$API$p"; }
expect() { [ "$1" = "$2" ] || fail "$3: HTTP $2 instead of $1: $(cat "$DATA/out")"; }
login() { TOKEN=$(curl -s -X POST -H 'Content-Type: application/json' -d "{\"username\":\"admin\",\"password\":\"$1\"}" "$API/auth/login" | jq -r .token); [ "$TOKEN" != null ] || fail "login"; }

start
login "$THERMOBOX_ADMIN_PASSWORD"
expect 2 "$(call POST /auth/password -H 'Content-Type: application/json' -d "{\"currentPassword\":\"$THERMOBOX_ADMIN_PASSWORD\",\"newPassword\":\"Checked-by-the-CI-42\"}" | cut -c1)" "password"
login 'Checked-by-the-CI-42'

echo "== without the engine"
sleep 5; memory "without the engine"
features | grep -qw plugin-engine || fail "plugin-engine is not announced"
features | grep -qw server-plugins && fail "server-plugins is announced without the engine"
mkdir -p "$DATA/plugin"
echo '{"id":"ax.ibr.check","name":"Check","version":"1.0.0","permissions":["routes","storage"],"tables":{"notes":{"columns":{"text":"string"}}}}' > "$DATA/plugin/plugin.json"
echo "const t = thermobox.db.table('notes'); thermobox.routes.get('/count', () => { t.insert({ text: 'x' }); return t.count({}); });" > "$DATA/plugin/server.js"
(cd "$DATA/plugin" && zip -q ../check.tbsplugin plugin.json server.js)
expect 409 "$(call POST /server-plugins --data-binary @"$DATA/check.tbsplugin" -H 'Content-Type: application/octet-stream')" "an archive without the engine"

echo "== installed (the file put in the folder, as on a server without Internet)"
mkdir -p "$DATA/engine" && cp deploy/PluginEngine.jar "$DATA/engine/"
expect 202 "$(call POST /plugin-engine/install)" "install"
for _ in $(seq 1 60); do call GET /plugin-engine >/dev/null; [ "$(jq .installing "$DATA/out")" = false ] && break; sleep 1; done
jq -c . "$DATA/out"
[ "$(jq .running "$DATA/out")" = true ] || fail "the engine does not run"
features | grep -qw server-plugins || fail "server-plugins is not announced with the engine"
expect 200 "$(call POST /server-plugins --data-binary @"$DATA/check.tbsplugin" -H 'Content-Type: application/octet-stream')" "upload"
expect 200 "$(call POST /server-plugins/ax.ibr.check/approve -H 'Content-Type: application/json' -d "{\"sha256\":\"$(jq -r .pending.sha256 "$DATA/out")\"}")" "approve"
expect 200 "$(call GET /plugin-api/ax.ibr.check/count)" "the plugin"
[ "$(cat "$DATA/out")" = 1 ] || fail "the plugin answered $(cat "$DATA/out")"
sleep 5; memory "with the engine and a plugin"

echo "== after a restart"
stop; start; login 'Checked-by-the-CI-42'
# The server answers before its plugins are started: they never hold it up
for _ in $(seq 1 30); do features | grep -qw server-plugins && [ "$(call GET /plugin-api/ax.ibr.check/count)" = 200 ] && break; sleep 1; done
[ "$(jq . "$DATA/out")" = 2 ] || expect 200 "$(call GET /plugin-api/ax.ibr.check/count)" "the plugin after a restart"
[ "$(cat "$DATA/out")" = 2 ] || fail "the plugin answered $(cat "$DATA/out")"

echo "== removed"
expect 200 "$(call DELETE /plugin-engine)" "remove"
features | grep -qw server-plugins && fail "server-plugins is still announced"
expect 404 "$(call GET /plugin-api/ax.ibr.check/count)" "the plugin without the engine"
[ -z "$(find "$DATA/engine" -name '*.jar')" ] || fail "the engine is still on the disk"
stop; start; sleep 5; memory "after its removal and a restart"
grep -iE "restricted method|sun.misc.Unsafe|exception" "$LOG" | sort | uniq -c | head -5 || true
echo "Plugin engine: OK"
