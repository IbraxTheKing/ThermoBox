#!/bin/sh
# Health check of the image: is the server ready to serve its clients (started, database, HTTPS when it
# is required)? Asked where the clients go: in HTTPS when it is required or when there is no HTTP,
# so that an HTTP port still open is never taken for a working HTTPS.

on() { case "$(printf %s "$1" | tr '[:upper:]' '[:lower:]' | tr -d ' ')" in true|1|yes|on) return 0 ;; *) return 1 ;; esac; }
off() { case "$(printf %s "$1" | tr '[:upper:]' '[:lower:]' | tr -d ' ')" in false|0|no|off) return 0 ;; *) return 1 ;; esac; }

case "${THERMOBOX_HTTP_HOST:-localhost}" in
    0.0.0.0|::|localhost) host=127.0.0.1 ;;
    *:*) host="[$THERMOBOX_HTTP_HOST]" ;;
    *) host=$THERMOBOX_HTTP_HOST ;;
esac

if on "$THERMOBOX_HTTPS_REQUIRED" || off "$THERMOBOX_HTTP_ENABLED"; then
    url="https://$host:${THERMOBOX_HTTPS_PORT:-8443}"
    # --insecure: the certificate is for the name of the server, not for this loopback address.
    # Nothing is sent nor trusted here, only whether it answers. A client must never do this.
    tls=--insecure
else
    url="http://$host:${THERMOBOX_HTTP_PORT:-8080}"
    tls=
fi

# shellcheck disable=SC2086
code=$(curl --silent --output /dev/null --max-time 4 --write-out '%{http_code}' $tls "$url/health/ready")
# A version before 27.1.1, put back from the interface, has no /health
# shellcheck disable=SC2086
[ "$code" = 404 ] && code=$(curl --silent --output /dev/null --max-time 4 --write-out '%{http_code}' $tls "$url/api/v2/server")
[ "$code" = 200 ]
