# syntax=docker/dockerfile:1.7
#
# REST server image (Jersey + Jetty) -> deploy/RestServer.jar + deploy/base.jar
# Build context: root of the repository (see docker-compose.yml)

# Built with Java 23, the version of the 26.12 series; run on Java 25, which 27.1 needs: a server on
# this image can then be updated to 27.1 from a client.
ARG JAVA_VERSION=23
ARG JAVA_RUNTIME_VERSION=25

# ---------------------------------------------------------------------------
# Build stage.
# ---------------------------------------------------------------------------
# On the machine that builds (BUILDPLATFORM): the jars are the same for every processor, and an
# arm64 image built on amd64 would otherwise run Maven under emulation, ten times slower.
FROM --platform=$BUILDPLATFORM maven:3.9-eclipse-temurin-${JAVA_VERSION} AS build
WORKDIR /workspace
# Version written into the build, read by the update system (docker-compose.yml: THERMOBOX_VERSION)
ARG THERMOBOX_VERSION=dev

COPY pom.xml ./
COPY ibr-utils ./ibr-utils
COPY Common ./Common
COPY Persistence ./Persistence
COPY Business ./Business
COPY RestServer ./RestServer
COPY Base ./Base

RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -Pdeploy -DskipTests -Dthermobox.version=${THERMOBOX_VERSION} clean package

# ---------------------------------------------------------------------------
# Runtime image
# ---------------------------------------------------------------------------
FROM eclipse-temurin:${JAVA_RUNTIME_VERSION}-jre
ARG THERMOBOX_VERSION=dev

RUN groupadd --system --gid 10001 thermobox \
 && useradd  --system --uid 10001 --gid thermobox --no-create-home \
             --shell /usr/sbin/nologin thermobox

WORKDIR /app

# RestServer.jar references base.jar through Class-Path: both must stay side by side.
COPY --from=build --chown=thermobox:thermobox /workspace/deploy/RestServer.jar /workspace/deploy/base.jar ./
COPY --chmod=755 docker/rest/entrypoint.sh /usr/local/bin/thermobox-entrypoint.sh
# A Windows checkout may have turned the script into CRLF: "/bin/sh^M: bad interpreter"
RUN sed -i 's/\r$//' /usr/local/bin/thermobox-entrypoint.sh

# thermobox_data volume: downloaded versions, backups and settings
RUN mkdir -p /var/lib/thermobox && chown thermobox:thermobox /var/lib/thermobox

USER thermobox

# THERMOBOX_DISCOVERY: read by 27.1 only, once installed here (its announcement on the network would
# not leave the container).
# No THERMOBOX_DB_* nor THERMOBOX_JWT_SECRET in the image: they are given at startup
# (docker-compose.yml / .env). An empty THERMOBOX_JWT_SECRET would crash the server
# (JwtService needs at least 32 bytes when it is set).
ENV THERMOBOX_HTTP_HOST=0.0.0.0 \
    THERMOBOX_DISCOVERY=false \
    THERMOBOX_HTTP_PORT=8080 \
    THERMOBOX_DATA_DIR=/var/lib/thermobox \
    THERMOBOX_IMAGE_VERSION=${THERMOBOX_VERSION} \
    JAVA_OPTS="-Xms64m -Xmx768m -XX:G1PeriodicGCInterval=60000 -XX:+ExitOnOutOfMemoryError -Djava.awt.headless=true"
# -Xmx768m: the server needs a few hundred MB; without a ceiling the JVM takes a share of the
# machine's memory and keeps it. G1PeriodicGCInterval gives unused memory back when idle.
# ExitOnOutOfMemoryError: a server short of memory stops (and is restarted) rather than limping on.

EXPOSE 8080

# Runs /app/RestServer.jar, or the version installed from the interface (updates/current),
# and restarts the server when it stops for an update.
ENTRYPOINT ["/usr/local/bin/thermobox-entrypoint.sh"]
