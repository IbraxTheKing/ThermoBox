#!/usr/bin/env bash
# The security settings on the server as it is shipped (CI, or by hand after mvn -Pdeploy package):
# HTTPS required, no HTTP, registrations, CORS, reverse proxies, health, secrets in files and logs.
# The containers and the MQTT broker: scripts/check-production.sh.
#
# Needs MySQL, as scripts/check-plugin-engine.sh; works in a database of its own, thermobox_security.
set -euo pipefail
cd "$(dirname "$0")/.."
SERVER_JAR=${SERVER_JAR:-deploy/RestServer.jar}
PORT=${PORT:-18080}; TLS_PORT=${TLS_PORT:-18443}
DATA=$(mktemp -d); LOG=$DATA/server.log
HTTP=http://127.0.0.1:$PORT; HTTPS=https://127.0.0.1:$TLS_PORT
ADMIN_PASSWORD=Checked-by-the-CI-42

# The secrets in files only, as Docker gives them
printf '%s\n' "${THERMOBOX_DB_PASSWORD:-thermobox}" > "$DATA/db"
printf 'ci-only-secret-of-at-least-thirty-two-bytes' > "$DATA/jwt"
unset THERMOBOX_DB_PASSWORD THERMOBOX_JWT_SECRET
export THERMOBOX_DB_PASSWORD_FILE=$DATA/db THERMOBOX_JWT_SECRET_FILE=$DATA/jwt THERMOBOX_DB_USER=${THERMOBOX_DB_USER:-thermobox}
export THERMOBOX_DB_URL="jdbc:mysql://127.0.0.1:3306/thermobox_security?allowPublicKeyRetrieval=true&useSSL=false"
export THERMOBOX_DATA_DIR=$DATA/home THERMOBOX_HTTP_HOST=127.0.0.1 THERMOBOX_HTTP_PORT=$PORT THERMOBOX_HTTPS_PORT=$TLS_PORT
export THERMOBOX_ADMIN_PASSWORD=Provisional-1234 THERMOBOX_UPDATE_CHECK=false THERMOBOX_DRIVER=simulated
mysql -h 127.0.0.1 -uroot -p"${MYSQL_ROOT_PASSWORD:-root}" -e "DROP DATABASE IF EXISTS thermobox_security; CREATE DATABASE thermobox_security CHARACTER SET utf8mb4; GRANT ALL ON thermobox_security.* TO '$THERMOBOX_DB_USER'@'%';" 2>/dev/null

PID=; TOKEN=; HOG=
fail() { echo "::error::$1"; echo "--- answer"; cat "$DATA/out" 2>/dev/null || true; echo "--- server"; tail -40 "$LOG"; exit 1; }
stop() { [ -z "$PID" ] || { kill "$PID" 2>/dev/null || true; wait "$PID" 2>/dev/null || true; }; PID=; }
trap 'stop; [ -z "$HOG" ] || kill "$HOG" 2>/dev/null; rm -rf "$DATA"' EXIT
launch() { env "$@" java -jar "$SERVER_JAR" >>"$LOG" 2>&1 & PID=$!; }
# start <address> [VARIABLE=value…]: until it says it is ready
start() {
  local url=$1; shift; stop; launch "$@"
  for _ in $(seq 1 90); do [ "$(curl -sk -o /dev/null -w '%{http_code}' "$url/health/ready")" = 200 ] && return; kill -0 "$PID" 2>/dev/null || fail "the server stopped"; sleep 1; done
  fail "the server is not ready"
}
# refuses <text> [VARIABLE=value…]: it does not start, says why, and answers nowhere meanwhile
refuses() {
  local why=$1 code=0; shift; stop; : > "$DATA/refusal"
  env "$@" java -jar "$SERVER_JAR" >"$DATA/refusal" 2>&1 & PID=$!
  while kill -0 "$PID" 2>/dev/null; do
    curl -s -m 1 -o /dev/null "$HTTP/api/v2/server" && { cat "$DATA/refusal" >> "$LOG"; fail "HTTP answered while HTTPS was required"; }
    sleep 0.2
  done
  wait "$PID" || code=$?; PID=; cat "$DATA/refusal" >> "$LOG"
  [ "$code" -ne 0 ] && [ "$code" -ne 75 ] || fail "exit code $code"
  grep -q "does not start: .*$why" "$DATA/refusal" || fail "the reason is not said: $why"
}
# code <method> <address> [curl options…]: the HTTP code; the answer in out, its headers in head
code() { local m=$1 u=$2; shift 2; curl -sk -m 15 -o "$DATA/out" -D "$DATA/head" -w '%{http_code}' -X "$m" "$u" "$@"; }
expect() { [ "$1" = "$2" ] || fail "$3: HTTP $2 instead of $1"; echo "  ok: $3"; }
header() { tr -d '\r' < "$DATA/head" | sed -n "s/^$1: //Ip" | head -n 1; }
json=(-H 'Content-Type: application/json')
register() { code POST "$HTTP/api/v2/users" "${json[@]}" -d "{\"username\":\"$1\",\"password\":\"A-long-password-1\"${2:-}}" "${@:3}"; }
login() {
  TOKEN=$(curl -sk -X POST "${json[@]}" -d "{\"username\":\"admin\",\"password\":\"$ADMIN_PASSWORD\"}" "$1/api/v2/auth/login" | jq -r .token)
  [ "$TOKEN" != null ] || fail "login"; auth=(-H "Authorization: Bearer $TOKEN")
}

echo "== as 27.1.0: HTTP, open to everyone"
start "$HTTP"
ADMIN_PASSWORD=Provisional-1234 login "$HTTP"
expect 204 "$(code POST "$HTTP/api/v2/auth/password" "${json[@]}" "${auth[@]}" -d "{\"currentPassword\":\"Provisional-1234\",\"newPassword\":\"$ADMIN_PASSWORD\"}")" "the secrets come from files"
expect 200 "$(code GET "$HTTP/api/v2/server" -H 'Origin: https://anyone.example')" "the server"
[ "$(header Access-Control-Allow-Origin)" = '*' ] || fail "CORS has changed"
[ "$(jq -r .registration "$DATA/out")" = public ] || fail "registration"
expect 201 "$(register alice)" "registration"
expect 409 "$(register alice)" "a name already taken"
expect 200 "$(code GET "$HTTP/health")" "health"
[ "$(jq -c .components "$DATA/out")" = '{"server":"UP","database":"UP","https":"OFF","mqtt":"OFF"}' ] || fail "components"
expect 200 "$(code GET "$HTTP/health/live")" "live"
expect 200 "$(code GET "$HTTP/api/server")" "the old API"

grep -q 'TEST MODE' "$LOG" || fail "simulated devices, and nothing says it"

echo "== real devices by default"
start "$HTTP" THERMOBOX_DRIVER= THERMOBOX_MQTT_URL=tcp://127.0.0.1:1
expect 503 "$(code GET "$HTTP/health")" "a broker that does not answer, and it is said"
[ "$(jq -r .components.mqtt "$DATA/out")" = DOWN ] || fail "mqtt"
expect 200 "$(code GET "$HTTP/health/ready")" "the clients are served all the same"

echo "== HTTPS required"
start "$HTTPS" THERMOBOX_HTTPS_REQUIRED=true
curl -s -m 2 "$HTTP/health/live" && fail "HTTP answers"
login "$HTTPS"
expect 200 "$(code GET "$HTTPS/api/v2/server/https" "${auth[@]}")" "its state"
[ "$(jq -c '[.running,.locked,.required,.httpEnabled]' "$DATA/out")" = '[true,true,true,false]' ] || fail "the state of HTTPS"
expect 409 "$(code PUT "$HTTPS/api/v2/server/https" "${json[@]}" "${auth[@]}" -d '{"enabled":false}')" "a client cannot turn it off"
grep -q -- "- https://127.0.0.1:$TLS_PORT .*SHA-256" "$LOG" || fail "the address is not written in the log"
if command -v openssl >/dev/null; then
  openssl s_client -connect "127.0.0.1:$TLS_PORT" -tls1_1 </dev/null >/dev/null 2>&1 && fail "TLS 1.1 is accepted"
fi
echo "== the health check of the image, in each mode"
health() { env THERMOBOX_HTTP_HOST=0.0.0.0 "$@" sh docker/rest/healthcheck.sh; }
health THERMOBOX_HTTPS_REQUIRED=true || fail "it should be healthy"
health THERMOBOX_HTTP_ENABLED=false || fail "it should be healthy"
health A=1 && fail "healthy in HTTP, which is off"
start "$HTTP"
health A=1 || fail "it should be healthy"
health THERMOBOX_HTTPS_REQUIRED=true && fail "HTTP is taken for a proof of HTTPS"
stop

echo "== HTTPS that cannot run: no start, no HTTP"
python3 -c "
import socket,time
s=socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1); s.bind(('127.0.0.1',$TLS_PORT)); s.listen(); time.sleep(600)" & HOG=$!
sleep 1
refuses "port $TLS_PORT .* cannot be used" THERMOBOX_HTTPS_REQUIRED=true THERMOBOX_HTTP_ENABLED=true
refuses "port $TLS_PORT .* cannot be used" THERMOBOX_HTTP_ENABLED=false
# Not required: HTTP goes on, as documented, and the log says it
start "$HTTP" THERMOBOX_HTTPS=true
grep -q 'security\] HTTPS: it cannot start' "$LOG" || fail "not said"
kill $HOG; HOG=
echo garbage > "$DATA/bad.pem"
refuses 'bad.pem' THERMOBOX_HTTPS_REQUIRED=true THERMOBOX_TLS_CERT="$DATA/bad.pem" THERMOBOX_TLS_KEY="$DATA/bad.pem"
refuses 'does not exist' THERMOBOX_HTTPS_REQUIRED=true THERMOBOX_TLS_CERT="$DATA/none.pem" THERMOBOX_TLS_KEY="$DATA/none.pem"
refuses 'both turned off' THERMOBOX_HTTP_ENABLED=false THERMOBOX_HTTPS=false
refuses 'THERMOBOX_REGISTRATION_MODE' THERMOBOX_REGISTRATION_MODE=closed
refuses 'THERMOBOX_CORS_ALLOW_CREDENTIALS' THERMOBOX_CORS_ALLOW_CREDENTIALS=true
echo "  ok: refused, and said"

echo "== registrations: disabled, admin"
start "$HTTP" THERMOBOX_REGISTRATION_MODE=disabled
expect 403 "$(register bob)" "disabled"; [ "$(jq -r .code "$DATA/out")" = registration_disabled ] || fail "code"
expect 403 "$(register alice)" "an existing name is not told apart"; [ "$(jq -r .code "$DATA/out")" = registration_disabled ] || fail "code"
login "$HTTP"
expect 409 "$(code POST "$HTTP/api/v2/invitations" "${json[@]}" "${auth[@]}" -d '{}')" "no invitation in this mode"
start "$HTTP" THERMOBOX_REGISTRATION_MODE=admin
expect 403 "$(register bob)" "admin: not anyone"
expect 403 "$(register bob '' -H 'Authorization: Bearer not.a.token')" "admin: nor with a false token"
login "$HTTP"
expect 201 "$(register bob '' "${auth[@]}")" "admin: an administrator"
BOB=$(curl -s -X POST "${json[@]}" -d '{"username":"bob","password":"A-long-password-1"}' "$HTTP/api/v2/auth/login" | jq -r .token)
expect 403 "$(register carol '' -H "Authorization: Bearer $BOB")" "admin: not a user signed in"

echo "== registrations: invitations"
start "$HTTP" THERMOBOX_REGISTRATION_MODE=invitation
login "$HTTP"
expect 403 "$(code POST "$HTTP/api/v2/invitations" "${json[@]}" -H "Authorization: Bearer $BOB" -d '{}')" "only an administrator invites"
expect 201 "$(code POST "$HTTP/api/v2/invitations" "${json[@]}" "${auth[@]}" -d '{"days":2,"note":"CI"}')" "an invitation"
CODE=$(jq -r .code "$DATA/out")
expect 403 "$(register carol)" "without an invitation"
expect 403 "$(register carol ',"invitation":"false-code"')" "with a false one"
expect 409 "$(register bob ",\"invitation\":\"$CODE\"")" "a name taken does not use it up"
expect 201 "$(register carol ",\"invitation\":\"$CODE\"")" "with it"
expect 403 "$(register dave ",\"invitation\":\"$CODE\"")" "only once"
expect 200 "$(code GET "$HTTP/api/v2/invitations" "${auth[@]}")" "the list"; [ "$(jq length "$DATA/out")" = 0 ] || fail "still listed"

echo "== too many registrations, and who is behind a proxy"
start "$HTTP" THERMOBOX_REGISTRATION_MAX_PER_IP=3
# This machine is a trusted proxy: the address is the last one it gives, whatever the client wrote before
for i in 1 2 3; do expect 409 "$(register alice '' -H "X-Forwarded-For: 9.9.9.$i, 203.0.113.5")" "attempt $i"; done
expect 429 "$(register alice '' -H 'X-Forwarded-For: 8.8.8.8, 203.0.113.5')" "limited, a false address changes nothing"
[ "$(header Retry-After)" -gt 0 ] || fail "Retry-After"
expect 409 "$(register alice '' -H 'X-Forwarded-For: 203.0.113.6')" "another client is not"
login "$HTTP"
expect 409 "$(register alice '' -H 'X-Forwarded-For: 203.0.113.5' "${auth[@]}")" "nor an administrator"
grep -q 'security\] registrations refused: too many from 203.0.113.5' "$LOG" || fail "not in the log"
for _ in 1 2 3 4 5; do code POST "$HTTP/api/v2/auth/login" "${json[@]}" -d '{"username":"alice","password":"Not-the-password"}' >/dev/null; done
expect 429 "$(code POST "$HTTP/api/v2/auth/login" "${json[@]}" -d '{"username":"alice","password":"A-long-password-1"}')" "the limit of the logins is still there"
grep -q "security\] logins refused: 5 wrong passwords for the account 'alice'" "$LOG" || fail "not in the log"

echo "== CORS"
start "$HTTP" THERMOBOX_CORS_ALLOWED_ORIGINS=https://client.example.com
preflight() { code OPTIONS "$HTTP/api/v2/users" -H "Origin: $1" -H "Access-Control-Request-Method: $2" -H 'Access-Control-Request-Headers: authorization'; }
expect 204 "$(preflight https://client.example.com POST)" "the client"
[ "$(header Access-Control-Allow-Origin)" = https://client.example.com ] || fail "its origin"
[ -z "$(header Access-Control-Allow-Credentials)" ] || fail "credentials"
expect 204 "$(preflight tauri://localhost GET)" "the applications"
expect 403 "$(preflight https://evil.example GET)" "another origin"
[ -z "$(header Access-Control-Allow-Origin)" ] || fail "its origin is accepted"
expect 403 "$(preflight https://client.example.com PATCH)" "another method"
expect 200 "$(code GET "$HTTP/api/v2/server" -H 'Origin: https://evil.example')" "an ordinary request"
[ -z "$(header Access-Control-Allow-Origin)" ] || fail "its origin is accepted"
tr -d '\r' < "$DATA/head" | grep -qi '^vary:.*origin' || fail "Vary"
stop

echo "== the logs"
for secret in "$(cat "$DATA/db" | grep -v '^thermobox$' || echo none-to-look-for)" "$(cat "$DATA/jwt")" "$ADMIN_PASSWORD" Provisional-1234 A-long-password-1 "$CODE" "$TOKEN"; do
  grep -qF -- "$secret" "$LOG" && fail "a secret is in the log"
done
echo "Security: OK"
