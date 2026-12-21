# Traveler MES backend image. Build from backend/:  docker build -t traveler-mes .
# The full stack (PostgreSQL, Kafka, this app) is in ../docker-compose.yml under the "app" profile.

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
# dependencies first, so a source-only change reuses this layer
COPY pom.xml .
RUN mvn -B -ntp -q dependency:go-offline
COPY src ./src
RUN mvn -B -ntp -q package -DskipTests && cp target/traveler-mes-*.jar /src/app.jar

FROM eclipse-temurin:21-jre
# curl for the HEALTHCHECK only
RUN apt-get update && apt-get install -y --no-install-recommends curl && rm -rf /var/lib/apt/lists/* \
    && groupadd --system traveler && useradd --system --gid traveler --no-create-home traveler
WORKDIR /app
COPY --from=build /src/app.jar app.jar
USER traveler
EXPOSE 8080
# readiness includes the database; Flyway runs at startup, so allow time for it
HEALTHCHECK --interval=10s --timeout=3s --start-period=90s --retries=3 \
    CMD curl -fsS http://localhost:8080/actuator/health/readiness > /dev/null || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
