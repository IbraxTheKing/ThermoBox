# REST server image (Jersey + Jetty) -> deploy/RestServer.jar + deploy/base.jar
# Build context: root of the repository (see docker-compose.yml)
#
# Builds with and without BuildKit: a Docker without the buildx plugin falls back on the old
# builder ("Sending build context to Docker daemon"), which knows neither RUN --mount nor
# COPY --chmod, and leaves BUILDPLATFORM empty. Checked by .github/workflows/docker-build.yml.

ARG JAVA_VERSION=25

# ---------------------------------------------------------------------------
# Build stage.
# ---------------------------------------------------------------------------
# On the machine that builds (BUILDPLATFORM): the jars are the same for every processor, and an
# arm64 image built on amd64 would otherwise run Maven under emulation, ten times slower.
# The old builder does not say which machine it is: it takes amd64.
FROM --platform=${BUILDPLATFORM:-linux/amd64} maven:3.9-eclipse-temurin-${JAVA_VERSION} AS build
WORKDIR /workspace

# The libraries first, from the poms alone: this layer is kept as long as no pom changes, and a
# change in the code does not download them again. Without the code this build cannot finish.
COPY pom.xml ./
COPY ibr-utils/pom.xml ./ibr-utils/
COPY Common/pom.xml ./Common/
COPY Persistence/pom.xml ./Persistence/
COPY Business/pom.xml ./Business/
COPY RestServer/pom.xml ./RestServer/
COPY Base/pom.xml ./Base/
# Named by the parent pom, but not built: the plugin engine is installed apart, from a client
COPY PluginEngine/pom.xml ./PluginEngine/
RUN mvn -B -ntp -q -Pdeploy -DskipTests -pl '!PluginEngine' --fail-at-end package > /tmp/libraries.log 2>&1 || true

# Version written into the build, read by the update system (docker-compose.yml: THERMOBOX_VERSION)
ARG THERMOBOX_VERSION=dev
# Where the build comes from (AGPL-3.0): the repository and the commit (docker-image.yml)
ARG THERMOBOX_SOURCE=https://github.com/IbraxTheKing/ThermoBox
ARG THERMOBOX_COMMIT=

COPY ibr-utils ./ibr-utils
COPY Common ./Common
COPY Persistence ./Persistence
COPY Business ./Business
COPY RestServer ./RestServer
COPY Base ./Base

RUN mvn -B -ntp -Pdeploy -DskipTests -pl '!PluginEngine' -Dthermobox.version=${THERMOBOX_VERSION} \
        -Dthermobox.source=${THERMOBOX_SOURCE} -Dthermobox.commit=${THERMOBOX_COMMIT} clean package

# ---------------------------------------------------------------------------
# Runtime image
# ---------------------------------------------------------------------------
FROM eclipse-temurin:${JAVA_VERSION}-jre
ARG THERMOBOX_VERSION=dev

RUN groupadd --system --gid 10001 thermobox \
 && useradd  --system --uid 10001 --gid thermobox --no-create-home \
             --shell /usr/sbin/nologin thermobox

WORKDIR /app

# RestServer.jar references base.jar through Class-Path: both must stay side by side.
COPY --from=build --chown=thermobox:thermobox /workspace/deploy/RestServer.jar /workspace/deploy/base.jar ./
# JAVA_OPTS=@/app/small.jvmopts: a small machine (compose.small.yml)
COPY docker/rest/small.jvmopts ./
COPY docker/rest/entrypoint.sh /usr/local/bin/thermobox-entrypoint.sh
COPY docker/rest/healthcheck.sh /usr/local/bin/thermobox-healthcheck.sh
# A Windows checkout may have turned the scripts into CRLF: "/bin/sh^M: bad interpreter"
RUN sed -i 's/\r$//' /usr/local/bin/thermobox-*.sh \
 && chmod 755 /usr/local/bin/thermobox-*.sh

# For the health check, which speaks HTTPS too (some Temurin images have it, some do not)
RUN command -v curl >/dev/null || (apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/*)

# thermobox_data volume: downloaded versions, backups and settings
RUN mkdir -p /var/lib/thermobox && chown thermobox:thermobox /var/lib/thermobox

USER thermobox

# No THERMOBOX_DB_* nor THERMOBOX_JWT_SECRET in the image: they are given at startup
# (docker-compose.yml / .env). An empty THERMOBOX_JWT_SECRET would crash the server
# (JwtService needs at least 32 bytes when it is set).
ENV THERMOBOX_HTTP_HOST=0.0.0.0 \
    THERMOBOX_DISCOVERY=false \
    THERMOBOX_HTTP_PORT=8080 \
    THERMOBOX_DATA_DIR=/var/lib/thermobox \
    THERMOBOX_IMAGE_VERSION=${THERMOBOX_VERSION} \
    JAVA_OPTS="-Xms64m -Xmx768m -XX:G1PeriodicGCInterval=60000 -XX:+ExitOnOutOfMemoryError -Djava.awt.headless=true --sun-misc-unsafe-memory-access=allow"
# -Xmx768m: the server needs a few hundred MB; without a ceiling the JVM takes a share of the
# machine's memory and keeps it. G1PeriodicGCInterval gives unused memory back when idle.
# ExitOnOutOfMemoryError: a server short of memory stops (and is restarted) rather than limping on.

# HTTP (none with THERMOBOX_HTTP_ENABLED=false or THERMOBOX_HTTPS_REQUIRED=true), and HTTPS once it is turned on
EXPOSE 8080 8443

# Ready to serve (GET /health/ready), in HTTPS when it is required
HEALTHCHECK --interval=15s --timeout=10s --start-period=60s --retries=5 CMD ["/usr/local/bin/thermobox-healthcheck.sh"]

# Runs /app/RestServer.jar, or the version installed from the interface (updates/current),
# and restarts the server when it stops for an update.
ENTRYPOINT ["/usr/local/bin/thermobox-entrypoint.sh"]
