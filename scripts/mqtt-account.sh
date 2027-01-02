#!/bin/sh
# Accounts of the production MQTT broker (secrets/mqtt/passwords; what each may do: docker/mosquitto/acl).
#
#   sh scripts/mqtt-account.sh add 42       account of the box of id 42 (shown in the client), and its
#                                           password, given once; again: another password
#   sh scripts/mqtt-account.sh remove 42
#   sh scripts/mqtt-account.sh enrolment    an account that only announces new boxes
#   sh scripts/mqtt-account.sh remove enrolment
#   sh scripts/mqtt-account.sh list
#   sh scripts/mqtt-account.sh server       the one of the ThermoBox server (secrets/mqtt_password)
#
# The broker is told at once. A box already connected stays so until its next connection:
# docker compose restart mosquitto cuts them all.
set -eu
cd "$(dirname "$0")/.."
umask 077
FILE=secrets/mqtt/passwords
IMAGE=eclipse-mosquitto:2.0
[ -d secrets/mqtt ] || { echo "First: sh scripts/init-production.sh --mqtt" >&2; exit 1; }
[ -f $FILE ] || : > $FILE

# $1: name, $2: password. Hashed by mosquitto_passwd (the one of the machine, or of the image), which
# reads it in a file: not on a command line
store() {
    work=$(mktemp -d)
    printf '%s:%s\n' "$1" "$2" > "$work/new"
    if command -v mosquitto_passwd >/dev/null 2>&1; then
        mosquitto_passwd -U "$work/new"
    else
        docker run --rm --network none --user "$(id -u):$(id -g)" -v "$work:/work" $IMAGE mosquitto_passwd -U /work/new
    fi
    # Still in clear: never stored so
    grep -q "^$1:\\\$" "$work/new" || { rm -rf "$work"; echo "mosquitto_passwd did not hash the password" >&2; exit 1; }
    { grep -v "^$1:" $FILE || true; cat "$work/new"; } > "$work/all"
    # Rewritten in place: the container sees this very file
    cat "$work/all" > $FILE
    rm -rf "$work"
    chmod 644 $FILE
}

drop() {
    grep -q "^$1:" $FILE || { echo "No account $1" >&2; exit 1; }
    rest=$(grep -v "^$1:" $FILE || true)
    printf '%s\n' "$rest" | sed '/^$/d' > $FILE
}

reload() { docker compose kill -s HUP mosquitto >/dev/null 2>&1 || echo "(the broker does not run: it will read this at its start)"; }

box() { case ${1:-} in ''|*[!0-9]*) echo "The id of a box is a number (shown in the client)" >&2; exit 2 ;; esac; }

case ${1:-} in
    add)
        box "${2:-}"
        password=$(openssl rand -hex 16)
        store "$2" "$password"; reload
        echo "Box $2, to enter in its settings (this password is not kept in clear):"
        echo "  address:  this machine, port 8883, TLS with the authority secrets/mqtt/ca.crt"
        echo "  user:     $2"
        echo "  password: $password" ;;
    enrolment)
        password=$(openssl rand -hex 16)
        store thermobox-enrolment "$password"; reload
        echo "  user:     thermobox-enrolment"
        echo "  password: $password"
        echo "Remove it once the boxes are announced: sh scripts/mqtt-account.sh remove enrolment" ;;
    remove)
        if [ "${2:-}" = enrolment ]; then name=thermobox-enrolment; else box "${2:-}"; name=$2; fi
        drop "$name"; reload
        echo "Account $name removed." ;;
    list) cut -d: -f1 $FILE ;;
    server) store thermobox-server "$(cat secrets/mqtt_password)"; reload ;;
    *) sed -n '2,15p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
