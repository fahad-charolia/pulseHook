# --- Stage 1: Build the application ---
FROM maven:3.10.0-eclipse-temurin-27-alpine AS builder
WORKDIR /app

# Copy pom.xml first so the dependency layer is cached until the pom changes.
# The cache mount keeps the Maven repository between builds (needs BuildKit, the default in Docker Desktop).
COPY pom.xml .
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline

# Copy the source code and build the fat JAR (tests run in CI / `mvn verify`, not in the image build).
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests

# --- Stage 2: Create the runtime image ---
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Run as a non-root user.
RUN addgroup -S pulsehook && adduser -S pulsehook -G pulsehook
USER pulsehook

COPY --from=builder --chown=pulsehook:pulsehook /app/target/pulseHook-*.jar app.jar

EXPOSE 8080

# Default Spring profile for `docker run` / compose. Override at runtime with -e SPRING_PROFILES_ACTIVE=...
ENV SPRING_PROFILES_ACTIVE=docker

# JVM flags, in JAVA_TOOL_OPTIONS so they can be overridden at runtime without rebuilding
# (e.g. -e JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=50").
#  - MaxRAMPercentage=70: size the heap from the container's memory limit and leave 30% for metaspace,
#    thread stacks and off-heap buffers. Heap size also drives GC pauses, so tune it when load testing.
#  - ExitOnOutOfMemoryError: die and let the orchestrator restart us instead of limping along half-broken.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70.0 -XX:+ExitOnOutOfMemoryError"

# Liveness only (no database/Kafka/Redis checks), so an outage of a dependency does not mark the container unhealthy.
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
  CMD wget -qO- "http://localhost:${SERVER_PORT:-8080}/actuator/health/liveness" > /dev/null || exit 1

# Exec form: java is PID 1 and receives SIGTERM directly, which triggers Spring's graceful shutdown.
ENTRYPOINT ["java", "-jar", "app.jar"]
