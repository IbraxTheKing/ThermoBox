#!/bin/sh
# Restores a backup of the production installation (made by the service « backup »).
#
#   sh scripts/restore.sh --test [name]    restores it in a database aside, counts what it holds, then
#                                          deletes it: the server goes on. To do regularly
#   sh scripts/restore.sh <name>           replaces the database and the settings of the server by it
#
# name: a folder of backups/ (the latest by default for --test).
set -eu
cd "$(dirname "$0")/.."
TEST=
[ "${1:-}" != --test ] || { TEST=1; shift; }
NAME=${1:-}
# The commands below run in the containers, where the passwords are
# (without the standard input: it is for the question below)
backup() { docker compose run --rm --no-deps -T "$@" </dev/null; }
# The password through the environment of the client, not on its command line
SQL='MYSQL_PWD=$(cat /run/secrets/mysql_root_password) exec mysql -uroot --default-character-set=utf8mb4'

if [ -z "$NAME" ]; then
    [ -n "$TEST" ] || { sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 2; }
    NAME=$(backup --entrypoint sh backup -c 'ls /backups | grep "^20" | sort | tail -n 1' | tr -d '\r')
fi
case $NAME in ''|*[!0-9_-]*) echo "No such backup: $NAME" >&2; exit 1 ;; esac
backup backup check "$NAME"
dump() { backup --entrypoint sh backup -c "gunzip -c /backups/$NAME/thermobox.sql.gz"; }

if [ -n "$TEST" ]; then
    DB=thermobox_restore_test
    clean() { echo "DROP DATABASE IF EXISTS $DB;" | docker compose exec -T mysql sh -c "$SQL"; }
    trap clean EXIT
    echo "DROP DATABASE IF EXISTS $DB; CREATE DATABASE $DB CHARACTER SET utf8mb4;" | docker compose exec -T mysql sh -c "$SQL"
    dump | docker compose exec -T mysql sh -c "$SQL $DB"
    n=$(echo "SELECT COUNT(*) FROM user" | docker compose exec -T mysql sh -c "$SQL -N $DB" | tr -d '\r')
    [ "$n" -ge 1 ] || { echo "FAILED: no account in the restored database" >&2; exit 1; }
    echo "$NAME can be restored: $n account(s), and"
    echo "SELECT table_name, table_rows FROM information_schema.tables WHERE table_schema='$DB' AND table_rows > 0 ORDER BY 2 DESC LIMIT 8" | docker compose exec -T mysql sh -c "$SQL -t $DB"
    exit 0
fi

printf 'The database and the settings of the server will be REPLACED by the backup %s. Type yes: ' "$NAME"
read -r answer
[ "$answer" = yes ] || { echo "Nothing was changed."; exit 1; }
# What is there now, in case this backup is not the right one
echo "A backup of the current state first…"
backup backup once
docker compose stop rest backup
docker compose up -d --wait mysql
DB=$(docker compose exec -T mysql printenv MYSQL_DATABASE | tr -d '\r')
echo "DROP DATABASE IF EXISTS \`$DB\`; CREATE DATABASE \`$DB\` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;" | docker compose exec -T mysql sh -c "$SQL"
dump | docker compose exec -T mysql sh -c "$SQL $DB"
# The files with their owner (10001) and their permissions. updates/ stays: it is not in the backup
volume=$(docker volume ls -q --filter label=com.docker.compose.project="$(docker compose config --format json | sed -n 's/^ *"name": "\([^"]*\)",*$/\1/p' | head -n 1)" --filter label=com.docker.compose.volume=thermobox_data)
folder=$(cd "${BACKUP_FOLDER:-$(sed -n 's/^BACKUP_FOLDER=//p' .env | tail -n 1 | grep . || echo backups)}" && pwd)
docker run --rm --network none -v "${volume:?the volume thermobox_data was not found}:/data" -v "$folder/$NAME/data:/from:ro" --entrypoint sh mysql:8.4 -c '
    find /data -mindepth 1 -maxdepth 1 ! -name updates ! -name backups -exec rm -rf {} + && cp -a /from/. /data/ && chown 10001:10001 /data'
docker compose up -d --wait
echo "Restored: $NAME. Check it: sign in, and look at a room and its history."
