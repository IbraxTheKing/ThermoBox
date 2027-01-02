# syntax=docker/dockerfile:1.7

FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /workspace

COPY . /workspace

# Build the deployment artifacts of the project (RestServer.jar + base.jar)
RUN mvn -B -Pdeploy -DskipTests clean package

FROM eclipse-temurin:25-jre
WORKDIR /app

# Copy of the production artifacts
COPY --from=build /workspace/deploy/RestServer.jar /app/RestServer.jar
COPY --from=build /workspace/deploy/base.jar /app/base.jar

RUN useradd --system --create-home --home-dir /home/thermobox thermobox \
    && chown -R thermobox:thermobox /app

USER thermobox

# HTTP, and HTTPS once it is turned on
EXPOSE 8080 8443

# No password in an image: THERMOBOX_DB_PASSWORD and THERMOBOX_JWT_SECRET (or their _FILE) at the start
ENV THERMOBOX_DB_URL='jdbc:mysql://mysql:3306/thermobox' \
    THERMOBOX_DB_USER='thermobox' \
    THERMOBOX_JWT_TTL_MINUTES='60'

ENTRYPOINT ["sh", "-c", "java -jar /app/RestServer.jar"]
