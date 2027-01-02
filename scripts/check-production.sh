#!/usr/bin/env bash
# The production containers as an administrator installs them (docker-compose.prod.yml): made by
# scripts/init-production.sh in a copy of the repository, started, attacked a little, saved and restored.
#
#   docker build -f docker/rest/Dockerfile -t thermobox/rest:local . && bash scripts/check-production.sh
#
# Needs docker (Compose 2.24.4 or later), curl, jq, openssl. Ports 8443 and 8883. Everything is removed after.
set -euo pipefail
cd "$(dirname "$0")/.."
WORK=$(mktemp -d)
git ls-files -co --exclude-standard -z | tar --null -cf - -T - | tar xf - -C "$WORK"
REPO=$PWD
cd "$WORK"
export COMPOSE_PROJECT_NAME=thermobox-check
trap 'docker compose down -v --remove-orphans >/dev/null 2>&1 || true; docker run --rm -v "$WORK:/w" --entrypoint sh eclipse-mosquitto:2.0 -c "rm -rf /w/backups/*" >/dev/null 2>&1 || true; rm -rf "$WORK"' EXIT
API=https://127.0.0.1:8443
fail() { echo "::error::$1"; docker compose ps -a || true; docker compose logs --tail 40 || true; exit 1; }
ok() { echo "  ok: $1"; }
code() { curl -sk -m 15 -o out -w '%{http_code}' "$@"; }

echo "== from a development .env"
# The test mode is asked for, never the default
sh scripts/init-production.sh --test --origin https://client.example.com >/dev/null
[ "$(grep -E '^(THERMOBOX_DRIVER|COMPOSE_PROFILES)=' .env | sort | tr '\n' ' ')" = "COMPOSE_PROFILES= THERMOBOX_DRIVER=simulated " ] || fail "--test"
docker compose config --services | grep -q mosquitto && fail "a broker in test mode"
rm -rf .env secrets
sh scripts/init-env.sh --test
DB_PASSWORD=$(sed -n 's/^MYSQL_PASSWORD=//p' .env)
sh scripts/init-production.sh --origin https://client.example.com --host localhost,127.0.0.1
[ "$(cat secrets/mysql_password)" = "$DB_PASSWORD" ] || fail "the password of the database was not kept"
[ "$(stat -c %a secrets)" = 700 ] && [ "$(stat -c %a secrets/mqtt-ca/ca.key)" = 600 ] || fail "secrets/ can be read by others"
for f in .env .env.before-production secrets/x backups/x; do git -C "$REPO" check-ignore -q $f || fail "$f can be committed"; done
sed -i 's#^THERMOBOX_IMAGE=.*#THERMOBOX_IMAGE=thermobox/rest:local#' .env
docker compose config > config.txt
for s in secrets/mysql_password secrets/mysql_root_password secrets/jwt_secret secrets/mqtt_password; do grep -qF "$(cat $s)" config.txt && fail "$s is in the configuration"; done
[ "$(docker compose config --format json | jq -r .services.rest.environment.THERMOBOX_DRIVER)" = mqtt ] || fail "the boxes are simulated in production"
ok "secrets apart, real boxes"
sh scripts/mqtt-account.sh add 1 > box1; sh scripts/mqtt-account.sh add 2 > box2
docker compose up -d --wait --wait-timeout 240 || fail "it does not start"
ok "started, every health check passes"

echo "== what is open"
ports=$(docker compose ps --format json | jq -rs 'flatten | [.[].Publishers[]? | select(.PublishedPort > 0) | .PublishedPort] | unique | join(" ")')
[ "$ports" = "8443 8883" ] || fail "published ports: $ports"
curl -s -m 3 http://127.0.0.1:8443/health/live >/dev/null && fail "HTTP is answered"
docker compose exec -T rest bash -c ': </dev/tcp/127.0.0.1/8080' 2>/dev/null && fail "HTTP is open in the container"
[ "$(code $API/health)" = 200 ] || fail "health: $(cat out)"
[ "$(jq -c .components out)" = '{"server":"UP","database":"UP","https":"UP","mqtt":"UP"}' ] || fail "components: $(cat out)"
[ "$(code -X OPTIONS -H 'Origin: https://evil.example' -H 'Access-Control-Request-Method: GET' $API/api/v2/server)" = 403 ] || fail "CORS"
[ "$(code -H 'Content-Type: application/json' -d '{"username":"x","password":"y"}' $API/api/v2/users)" = 403 ] || fail "registrations are open"
ok "HTTPS only, the broker in TLS, MySQL nowhere"

echo "== the containers"
[ "$(docker compose exec -T rest id -u | tr -d '\r')" = 10001 ] || fail "the server runs as root"
[ "$(docker compose exec -T mosquitto id -u | tr -d '\r')" = 1883 ] || fail "the broker runs as root"
docker compose exec -T rest sh -c 'touch /app/x' 2>/dev/null && fail "the server can change its files"
[ "$(docker inspect -f '{{.HostConfig.LogConfig.Config}}' "$(docker compose ps -q rest)")" = 'map[max-file:5 max-size:10m]' ] || fail "the logs have no limit"
ok "without privileges, on a read-only system, logs limited"

echo "== MQTT"
password() { awk '/password:/ {print $2}' "$1"; }
mqtt() { local tool=$1; shift; docker run --rm --network host -v "$WORK/secrets/mqtt/ca.crt:/ca.crt:ro" --entrypoint "$tool" eclipse-mosquitto:2.0 -h localhost -p 8883 --cafile /ca.crt "$@"; }
mqtt mosquitto_pub -t thermobox/temperatures/1 -m 20 2>/dev/null && fail "anonymous accepted"
mqtt mosquitto_pub -u 1 -P wrong -t thermobox/temperatures/1 -m 20 2>/dev/null && fail "wrong password accepted"
mqtt mosquitto_pub -u 2 -P "$(password box1)" -t thermobox/temperatures/2 -m 20 2>/dev/null && fail "box 1 passes for box 2"
# A client without the authority does not trust the broker
docker run --rm --network host --entrypoint mosquitto_pub eclipse-mosquitto:2.0 -h localhost -p 8883 --tls-use-os-certs -u 1 -P "$(password box1)" -t x -m 1 2>/dev/null && fail "certificate not checked"
mqtt mosquitto_sub -u thermobox-server -P "$(cat secrets/mqtt_password)" -t 'thermobox/#' -t 'thermobox/temperatures/+' -t thermobox/rooms -v -W 20 > server.txt 2>/dev/null & A=$!
mqtt mosquitto_sub -u 2 -P "$(password box2)" -t '#' -t 'thermobox/temperatures/+' -t 'thermobox/setpoints/+' -t thermobox/setpoints/2 -v -W 20 > box2.txt 2>/dev/null & B=$!
sleep 5
one=(-u 1 -P "$(password box1)" -q 1)
mqtt mosquitto_pub "${one[@]}" -t thermobox/temperatures/1 -m 21.5
mqtt mosquitto_pub "${one[@]}" -t thermobox/temperatures/2 -m 99
mqtt mosquitto_pub "${one[@]}" -t thermobox/setpoints/2 -m 99
mqtt mosquitto_pub "${one[@]}" -t thermobox/rooms -m intruder
srv=(-u thermobox-server -P "$(cat secrets/mqtt_password)" -q 1)
mqtt mosquitto_pub "${srv[@]}" -t thermobox/setpoints/1 -m 18
mqtt mosquitto_pub "${srv[@]}" -t thermobox/setpoints/2 -m 19
wait $A $B || true
[ "$(grep -v setpoints server.txt)" = "thermobox/temperatures/1 21.5" ] || fail "the server received: $(cat server.txt)"
[ "$(cat box2.txt)" = "thermobox/setpoints/2 19" ] || fail "box 2 received: $(cat box2.txt)"
ok "no anonymous, each box its topics"
sh scripts/mqtt-account.sh remove 1 >/dev/null; sleep 2
mqtt mosquitto_pub "${one[@]}" -t thermobox/temperatures/1 -m 20 2>/dev/null && fail "a removed account still connects"
ok "an account removed is refused at once"

echo "== kept after a new container"
first() { docker compose exec -T rest cat /var/lib/thermobox/first-admin-password.txt | sed -n 's/^provisional password: //p' | tr -d '\r'; }
P=$(first)
signin() { code -H 'Content-Type: application/json' -d "{\"username\":\"admin\",\"password\":\"$1\"}" $API/api/v2/auth/login; }
[ "$(signin "$P")" = 200 ] || fail "the first account: $(cat out)"
fingerprint() { openssl s_client -connect 127.0.0.1:8443 </dev/null 2>/dev/null | openssl x509 -noout -fingerprint -sha256; }
F=$(fingerprint)
docker compose down; docker compose up -d --wait --wait-timeout 240 || fail "it does not start again"
[ "$(signin "$P")" = 200 ] || fail "the account is gone"
[ "$(fingerprint)" = "$F" ] || fail "another certificate"
ok "accounts, settings, certificate"

echo "== a backup, restored"
docker compose exec -T backup bash /usr/local/bin/backup.sh once || fail "backup"
NAME=$(docker compose exec -T backup sh -c 'ls /backups | sort | tail -n 1' | tr -d '\r')
sh scripts/restore.sh --test || fail "restore --test"
T=$(jq -r .token out)
[ "$(code -X POST -H "Authorization: Bearer $T" -H 'Content-Type: application/json' -d "{\"currentPassword\":\"$P\",\"newPassword\":\"Changed-after-the-backup-1\"}" $API/api/v2/auth/password)" = 204 ] || fail "password: $(cat out)"
echo yes | sh scripts/restore.sh "$NAME" || fail "restore"
[ "$(signin "$P")" = 200 ] || fail "the account of the backup is not back: $(cat out)"
[ "$(first)" = "$P" ] && [ "$(fingerprint)" = "$F" ] || fail "the files of the backup are not back"
ok "the accounts and the files as they were"

echo "== a critical mistake in the settings"
echo garbage > secrets/tls/bad.pem; chmod 644 secrets/tls/bad.pem
sed -i 's#^TLS_CERT=.*#TLS_CERT=/run/tls/bad.pem#; s#^TLS_KEY=.*#TLS_KEY=/run/tls/bad.pem#' .env
docker compose up -d rest 2>/dev/null || true
for _ in $(seq 1 40); do docker compose logs rest 2>/dev/null | grep -q 'does not start: HTTPS is required' && break; sleep 1; done
docker compose logs rest | grep -q 'does not start: HTTPS is required' || fail "the mistake is not said"
curl -sk -m 2 $API/health/live >/dev/null && fail "it answers all the same"
[ "$(docker inspect -f '{{.State.Health.Status}}' "$(docker compose ps -aq rest)")" != healthy ] || fail "said healthy"
sed -i 's#^TLS_CERT=.*#TLS_CERT=#; s#^TLS_KEY=.*#TLS_KEY=#' .env
docker compose up -d --wait --wait-timeout 240 || fail "it does not start once corrected"
ok "nothing answers, the reason is in the log, and it starts again once corrected"

echo "== behind a reverse proxy"
COMPOSE_FILE=docker-compose.prod.yml:compose.proxy.yml docker compose config --format json > proxy.json
[ "$(jq -c '[.services.rest.ports[] | "\(.host_ip):\(.published)"]' proxy.json)" = '["127.0.0.1:8080"]' ] || fail "ports behind a proxy: $(jq -c .services.rest.ports proxy.json)"
docker compose down
sed -i 's#^COMPOSE_FILE=.*#COMPOSE_FILE=docker-compose.prod.yml:compose.proxy.yml#' .env
docker compose up -d --wait --wait-timeout 240 || fail "it does not start behind a proxy"
[ "$(curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/health/ready)" = 200 ] || fail "the proxy cannot reach it"
ok "HTTP for this machine only"

echo "== the logs hold no secret"
docker compose logs > logs.txt 2>&1
for s in "$DB_PASSWORD" "$(cat secrets/mysql_root_password)" "$(cat secrets/jwt_secret)" "$(cat secrets/mqtt_password)" "$P" "$T" "$(password box1)"; do grep -qF -- "$s" logs.txt && fail "a secret is in the logs"; done
echo "Production: OK"
