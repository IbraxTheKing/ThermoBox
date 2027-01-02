#!/bin/bash
# Backups of a production ThermoBox (service « backup » of docker-compose.prod.yml):
#
#   backup.sh loop          one now if the last is too old, then one every BACKUP_EVERY_HOURS
#   backup.sh once          one now
#   backup.sh check [name]  is a backup whole (the latest by default)? its checksums, its compression
#                           and the end of the dump. Restoring it is the real proof: scripts/restore.sh --test
#
# Each one is a folder of /backups, readable by root only:
#   thermobox.sql.gz   the database
#   data/              the data folder (settings, secrets.key, certificates), without the downloaded
#                      versions, which GitHub still has
#   SHA256SUMS
# It holds secrets: keep a copy elsewhere, encrypted. The folder secrets/ and .env of the machine are
# not in it (wiki/Sauvegardes-et-restauration.md).
set -euo pipefail
umask 077
OUT=${BACKUP_DIR:-/backups}
DATA=${BACKUP_DATA:-/data}
EVERY=$(( ${BACKUP_EVERY_HOURS:-24} * 3600 ))
KEEP=${BACKUP_KEEP_DAYS:-14}

say() { echo "[ThermoBox backup] $*"; }

check() {
  local dir=$1
  [ -f "$dir/SHA256SUMS" ] || { say "FAILED: $dir has no SHA256SUMS"; return 1; }
  (cd "$dir" && sha256sum --quiet -c SHA256SUMS) || { say "FAILED: $dir is damaged"; return 1; }
  # mysqldump writes this last: without it, the dump was cut
  gunzip -c "$dir/thermobox.sql.gz" | tail -n 5 | grep -q '^-- Dump completed' || { say "FAILED: the dump of $dir is not complete"; return 1; }
}

once() {
  local name dir options
  name=$(date +%Y-%m-%d_%H%M%S)
  dir=$OUT/.$name.part
  rm -rf "$OUT"/.*.part
  mkdir -p "$dir/data"
  # The password in a file of its own, not on the command line that every process can read
  options=$(mktemp)
  printf '[client]\nhost=%s\nuser=%s\npassword="%s"\n' "${MYSQL_HOST:-mysql}" "$MYSQL_USER" "$(cat "$MYSQL_PASSWORD_FILE")" > "$options"
  if ! mysqldump --defaults-extra-file="$options" --single-transaction --quick --no-tablespaces --set-gtid-purged=OFF \
      --default-character-set=utf8mb4 "$MYSQL_DATABASE" | gzip > "$dir/thermobox.sql.gz"; then
    rm -rf "$options" "$dir"; say "FAILED: the database could not be read"; return 1
  fi
  rm -f "$options"
  # Files may come and go in the folder of a server that runs: only those of the settings matter
  (cd "$DATA" && find . -mindepth 1 -maxdepth 1 ! -name updates ! -name backups ! -name '*.jsa' -exec cp -a {} "$dir/data/" \;) \
    || { rm -rf "$dir"; say "FAILED: the data folder could not be copied"; return 1; }
  (cd "$dir" && find . -type f ! -name SHA256SUMS -print0 | sort -z | xargs -0 sha256sum > SHA256SUMS)
  check "$dir" || { rm -rf "$dir"; return 1; }
  mv "$dir" "$OUT/$name"
  say "$name written and checked ($(du -sh "$OUT/$name" | cut -f1))"
  # The old ones go only after a good one is there
  find "$OUT" -mindepth 1 -maxdepth 1 -type d -name '20*' -mtime +"$KEEP" -print -exec rm -rf {} +
}

latest() { find "$OUT" -mindepth 1 -maxdepth 1 -type d -name '20*' -printf '%f\n' | sort | tail -n 1; }

case "${1:-loop}" in
  once) once ;;
  check)
    name=${2:-$(latest)}
    [ -n "$name" ] || { say "no backup yet"; exit 1; }
    check "$OUT/$name" && say "$name is whole" ;;
  loop)
    trap 'exit 0' TERM INT
    while true; do
      last=$(latest)
      age=$EVERY
      [ -z "$last" ] || age=$(( $(date +%s) - $(stat -c %Y "$OUT/$last") ))
      if [ "$age" -ge "$EVERY" ]; then
        # A failure is tried again in a quarter of an hour, and stays in the log until then
        if once; then wait=$EVERY; else wait=900; fi
      else
        wait=$(( EVERY - age ))
      fi
      sleep "$wait" & wait $!
    done ;;
  *) echo "usage: backup.sh loop | once | check [name]" >&2; exit 2 ;;
esac
