#!/bin/sh
# Prepares a production ThermoBox (docker-compose.prod.yml): .env, and in secrets/ the passwords, the
# keys and the certificate of the MQTT broker.
#
#   sh scripts/init-production.sh [--test] [--origin https://client.example.com] [--host name,address…]
#
# --test    test mode: simulated boxes, invented temperatures, no broker. To try an installation
# --origin  address of the web client (THERMOBOX_CORS_ALLOWED_ORIGINS)
# --host    names and addresses of this machine, for the certificates: thermobox.lan,192.168.1.20
#
# From a development installation (its .env): its database passwords, its JWT secret and its settings are
# kept, the former .env becomes .env.before-production. Run again, it replaces nothing: it adds
# what is missing and renews the certificate of the broker when it ends within 30 days.
set -eu
cd "$(dirname "$0")/.."
umask 077
command -v openssl >/dev/null 2>&1 || { echo "openssl is required." >&2; exit 1; }

TEST= ; ORIGIN= ; HOSTS=
while [ $# -gt 0 ]; do
    case $1 in
        --test) TEST=1 ;;
        --origin) shift; ORIGIN=${1:?--origin: an address} ;;
        --host) shift; HOSTS=${1:?--host: names} ;;
        *) echo "Unknown option: $1" >&2; exit 2 ;;
    esac
    shift
done

value() { [ -f "$1" ] && sed -n "s/^$2=//p" "$1" | tail -n 1 | tr -d '\r' || true; }
# The value through the environment of awk: it may hold any character
put() { NEW=$2 awk -v k="$1" 'index($0, k "=") == 1 { print k "=" ENVIRON["NEW"]; done = 1; next } { print } END { if (!done) print k "=" ENVIRON["NEW"] }' .env > .env.tmp && mv .env.tmp .env; }

OLD=
if [ -f .env ] && ! grep -q '^COMPOSE_FILE=.*docker-compose\.prod\.yml' .env; then
    [ ! -e .env.before-production ] || { echo ".env.before-production already exists: move it away first." >&2; exit 1; }
    OLD=.env.before-production
    mv .env "$OLD"
    echo "Former .env kept in $OLD (it holds passwords: delete it once all is well)."
fi
if [ ! -f .env ]; then
    cp .env.production.example .env
    if [ -n "$OLD" ]; then
        # What was set before, except what makes the difference between the two
        sed -n 's/^\([A-Z][A-Z0-9_]*\)=..*$/\1/p' "$OLD" | while read -r k; do
            case $k in
                COMPOSE_FILE|COMPOSE_PROFILES|THERMOBOX_REGISTRATION_MODE|THERMOBOX_DRIVER|THERMOBOX_IMAGE|THERMOBOX_VERSION|MYSQL_PASSWORD|MYSQL_ROOT_PASSWORD|THERMOBOX_JWT_SECRET) ;;
                THERMOBOX_MQTT_*|MQTT_PORT|MQTT_BIND|MYSQL_PORT|REST_PORT|THERMOBOX_ADMIN_PASSWORD|THERMOBOX_HTTPS) ;;
                *) put "$k" "$(value "$OLD" "$k")" ;;
            esac
        done
    fi
fi
[ -z "$ORIGIN" ] || put THERMOBOX_CORS_ALLOWED_ORIGINS "$ORIGIN"
[ -z "$HOSTS" ] || { put TLS_HOSTNAMES "$HOSTS"; put MQTT_HOSTNAMES "$HOSTS"; }
[ -z "$TEST" ] || { put COMPOSE_PROFILES ""; put THERMOBOX_DRIVER simulated; }
if [ -n "$OLD" ] && [ -z "$TEST" ] && grep -q '^THERMOBOX_DRIVER=simul' "$OLD"; then
    echo "The former installation simulated its boxes: this one listens to real ones. The invented measurements are still in the database."
fi

# secrets/ lets nobody in but its owner; the files inside can be read by anyone who is given them, that is
# the containers they are mounted in, whose users (10001, 1883, 999) are not yours.
mkdir -p secrets/mqtt secrets/mqtt-ca secrets/tls backups
chmod 700 secrets secrets/mqtt-ca backups
chmod 755 secrets/mqtt secrets/tls
secret() { [ -s "secrets/$1" ] || { printf '%s' "$2" > "secrets/$1"; }; chmod 644 "secrets/$1"; }
# « tb »: EclipseLink (THERMOBOX_DB_ACCESS=jpa) takes a password of hexadecimal digits only for an encrypted one
kept() { [ -n "$OLD" ] && value "$OLD" "$1" || true; }
v=$(kept MYSQL_ROOT_PASSWORD); secret mysql_root_password "${v:-tb$(openssl rand -hex 24)}"
v=$(kept MYSQL_PASSWORD); secret mysql_password "${v:-tb$(openssl rand -hex 24)}"
v=$(kept THERMOBOX_JWT_SECRET); secret jwt_secret "${v:-$(openssl rand -hex 32)}"
secret mqtt_password "$(openssl rand -hex 24)"

# An authority of this installation, that the boxes know, and the certificate of the broker it signs.
# Its key stays on this machine, in no container.
CA=secrets/mqtt-ca/ca.key
CRT=secrets/mqtt/ca.crt
if [ ! -s "$CA" ]; then
    openssl ecparam -name prime256v1 -genkey -noout -out "$CA"
    openssl req -x509 -new -key "$CA" -sha256 -days 3650 -subj "/CN=ThermoBox MQTT authority" \
        -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign" -out "$CRT"
fi
names="DNS:mosquitto,DNS:localhost,IP:127.0.0.1"
for h in $(value .env MQTT_HOSTNAMES | tr ',' ' '); do
    case $h in
        *:*) n=IP:$h ;;
        *[!0-9.]*) n=DNS:$h ;;
        *) n=IP:$h ;;
    esac
    case ",$names," in *",$n,"*) ;; *) names="$names,$n" ;; esac
done
SRV=secrets/mqtt/server
if [ ! -s $SRV.crt ] || [ "$(cat secrets/mqtt-ca/names 2>/dev/null)" != "$names" ] || ! openssl x509 -in $SRV.crt -noout -checkend 2592000 >/dev/null; then
    tmp=$(mktemp -d)
    openssl ecparam -name prime256v1 -genkey -noout | openssl pkcs8 -topk8 -nocrypt -out "$tmp/key"
    openssl req -new -key "$tmp/key" -subj "/CN=ThermoBox MQTT broker" -out "$tmp/csr"
    printf 'subjectAltName=%s\nbasicConstraints=CA:FALSE\nkeyUsage=digitalSignature\nextendedKeyUsage=serverAuth\n' "$names" > "$tmp/ext"
    openssl x509 -req -in "$tmp/csr" -CA "$CRT" -CAkey "$CA" -set_serial "0x$(openssl rand -hex 16)" -days 825 -sha256 -extfile "$tmp/ext" -out "$tmp/crt" 2>/dev/null
    cat "$tmp/crt" > $SRV.crt; cat "$tmp/key" > $SRV.key
    rm -rf "$tmp"
    echo "$names" > secrets/mqtt-ca/names
    echo "Certificate of the MQTT broker made for: $names"
fi
chmod 644 "$CRT" $SRV.crt $SRV.key

# The account of the server on the broker
if [ -n "$(value .env COMPOSE_PROFILES)" ]; then
    [ -f secrets/mqtt/passwords ] && grep -q '^thermobox-server:' secrets/mqtt/passwords || sh scripts/mqtt-account.sh server
fi

echo "Ready: .env and secrets/. Keep a copy of both, encrypted, apart from this machine."
[ -n "$(value .env THERMOBOX_CORS_ALLOWED_ORIGINS)" ] || echo "To fill in .env: THERMOBOX_CORS_ALLOWED_ORIGINS, the address of your web client."
[ "$(value .env THERMOBOX_DRIVER)" != simulated ] || echo "TEST MODE: the temperatures will be invented."
echo "Then: docker compose up -d"
