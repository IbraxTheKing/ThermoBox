#!/usr/bin/env bash
# ThermoBox on a small machine, for real: the server and MySQL in containers of the size of
# compose.small.yml, on one slow core (half a core of the runner each), a site of 24 devices with a
# year of measurements, then people using it. Compared with the default settings. Writes a table
# (to $GITHUB_STEP_SUMMARY on GitHub). Fails if the small server stops or answers with errors.
#
# After mvn -Pdeploy verify (deploy/, and Business/target/test-classes for the data). Needs docker, node.
set -euo pipefail
cd "$(dirname "$0")/.."
OUT=${GITHUB_STEP_SUMMARY:-/dev/stdout}
JRE=eclipse-temurin:25-jre
export PASSWORD=password123 # of the accounts of DatabaseSeeder
WORK=$(mktemp -d); chmod 777 "$WORK"
cleanup() { docker rm -f tb-small-rest tb-small-mysql >/dev/null 2>&1 || true; }
trap cleanup EXIT

memory() { docker stats --no-stream --format '{{.MemUsage}}' "$1" | cut -d/ -f1; }
cpu() { docker exec "$1" cat /sys/fs/cgroup/cpu.stat | awk '/^usage_usec/{print $2}'; }
sql_ready() { for _ in $(seq 1 90); do docker exec tb-small-mysql mysql -h127.0.0.1 -uthermobox -pthermobox -e 'SELECT 1' thermobox >/dev/null 2>&1 && return; sleep 1; done; docker logs --tail 40 tb-small-mysql; exit 1; }

# The commands come from the compose files themselves: what is measured is what is shipped
config() { MYSQL_PASSWORD=x MYSQL_ROOT_PASSWORD=x THERMOBOX_JWT_SECRET=x docker compose "$@" config --format json; }

measure() { # name, compose files…
  local name=$1; shift
  local conf; conf=$(config "$@")
  cleanup
  mapfile -t mysql < <(jq -r '.services.mysql.command[]' <<<"$conf")
  local opts; opts=$(jq -r '.services.rest.environment.JAVA_OPTS' <<<"$conf")
  local arenas; arenas=$(jq -r '.services.rest.environment.MALLOC_ARENA_MAX // ""' <<<"$conf")
  docker run -d --name tb-small-mysql --memory "$(jq -r .services.mysql.mem_limit <<<"$conf")" -p 3307:3306 ${arenas:+-e MALLOC_ARENA_MAX=$arenas} \
    -e MYSQL_ROOT_PASSWORD=root -e MYSQL_DATABASE=thermobox -e MYSQL_USER=thermobox -e MYSQL_PASSWORD=thermobox \
    -v tb-small-data-"$name":/var/lib/mysql mysql:8.4 "${mysql[@]}" >/dev/null
  sql_ready
  export THERMOBOX_DB_URL="jdbc:mysql://127.0.0.1:3307/thermobox?allowPublicKeyRetrieval=true&useSSL=false" THERMOBOX_DB_USER=thermobox THERMOBOX_DB_PASSWORD=thermobox
  local seed="java -cp Business/target/test-classes:deploy/RestServer.jar:deploy/base.jar DatabaseSeeder"
  $seed demo >"$WORK/seed" 2>&1 || { tail -20 "$WORK/seed"; exit 1; }
  $seed huge buildings=1 floors=3 rooms=8 devices=1 days=365 step=30 users=2 groups=1 unattached=0 >"$WORK/seed" 2>&1 || { tail -20 "$WORK/seed"; exit 1; }
  docker update --cpus 0.5 tb-small-mysql >/dev/null; docker restart tb-small-mysql >/dev/null; sql_ready

  mkdir -p "$WORK/$name"; chmod 777 "$WORK/$name"
  docker run -d --name tb-small-rest --cpus 0.5 --memory "$(jq -r .services.rest.mem_limit <<<"$conf")" --network host \
    -v "$PWD/deploy:/app:ro" -v "$PWD/docker/rest/small.jvmopts:/opts/small.jvmopts:ro" -v "$WORK/$name:/var/lib/thermobox" ${arenas:+-e MALLOC_ARENA_MAX=$arenas} \
    -e THERMOBOX_DB_URL -e THERMOBOX_DB_USER -e THERMOBOX_DB_PASSWORD -e THERMOBOX_DATA_DIR=/var/lib/thermobox -e THERMOBOX_HTTP_PORT=18081 -e THERMOBOX_HTTP_HOST=127.0.0.1 \
    -e THERMOBOX_DB_POOL_SIZE="$(jq -r .services.rest.environment.THERMOBOX_DB_POOL_SIZE <<<"$conf")" -e THERMOBOX_JWT_SECRET=ci-only-secret-of-at-least-thirty-two-bytes -e THERMOBOX_UPDATE_CHECK=false -e THERMOBOX_DRIVER=simulated \
    $JRE sh -c "exec java ${opts//\/app\/small.jvmopts//opts/small.jvmopts} -jar /app/RestServer.jar" >/dev/null
  local first second; first=$(up)
  docker stop -t 90 tb-small-rest >/dev/null; docker start tb-small-rest >/dev/null; second=$(up)
  sleep 20
  local idle dbidle c0 c1; idle=$(memory tb-small-rest); dbidle=$(memory tb-small-mysql)
  c0=$(cpu tb-small-rest); sleep 60; c1=$(cpu tb-small-rest)
  local rest; rest=$(awk "BEGIN{printf \"%.1f\", ($c1-$c0)/600000}")
  local five; five=$(node scripts/small-load.mjs http://127.0.0.1:18081/api/v2 45 5 1500) || { echo "$five"; docker logs --tail 40 tb-small-rest; exit 1; }
  local busy; busy=$(node scripts/small-load.mjs http://127.0.0.1:18081/api/v2 45 30 1500) || { echo "$busy"; docker logs --tail 40 tb-small-rest; exit 1; }
  [ "$(docker inspect -f '{{.State.Running}} {{.RestartCount}}' tb-small-rest)" = "true 0" ] || { docker logs --tail 40 tb-small-rest; exit 1; }
  echo "| $name | $idle | $(memory tb-small-rest) | $dbidle | $(memory tb-small-mysql) | ${first} s | ${second} s | $rest % | $five | $busy |" | tee -a "$WORK/table"
}

up() {
  local t0; t0=$(date +%s%N)
  for _ in $(seq 1 600); do
    curl -sf http://127.0.0.1:18081/api/v2/server >/dev/null && { awk "BEGIN{printf \"%.0f\", ($(date +%s%N)-$t0)/1e9}"; return; }
    sleep 0.2
  done
  docker logs --tail 40 tb-small-rest >&2; exit 1
}

measure default -f docker-compose.yml
measure small -f docker-compose.yml -f compose.small.yml
{
  echo "### ThermoBox on a small machine (half a core each for the server and MySQL)"
  echo "| Settings | Server, idle | after load | MySQL, idle | after load | First start | Next starts | CPU idle | 5 people | 30 people |"
  echo "|---|---|---|---|---|---|---|---|---|---|"
  cat "$WORK/table"
} | tee -a "$OUT"
