# syntax=docker/dockerfile:1
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
# Tests need a Docker daemon (Testcontainers); run `mvn verify` locally or in CI.
RUN mvn -B -q -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app
RUN useradd -r -u 1001 app \
    && mkdir -p /data/uploads && chown app /data/uploads
COPY --from=build /app/target/*.jar app.jar
USER app
EXPOSE 8080
ENV SPRING_PROFILES_ACTIVE=prod \
    STORAGE_DIR=/data/uploads \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70"
# The JRE image has no curl/wget, so the health check lives in docker-compose
# (via a /dev/tcp probe) rather than here.
ENTRYPOINT ["java","-jar","app.jar"]
