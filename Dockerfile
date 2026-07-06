
# --- Stage 1: Build the application ---
FROM maven:3.9.16-eclipse-temurin-21-alpine AS builder
WORKDIR /app

# Copy pom.xml first to leverage Docker cache for dependencies
COPY pom.xml .
RUN mvn dependency:go-offline -B

# Copy the source code and build the fat JAR
COPY src ./src
RUN mvn clean package -DskipTests

# --- Stage 2: Create the runtime image ---
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

# Create a non-root user for security
RUN addgroup -S pulsehook && adduser -S pulsehook -G pulsehook
USER pulsehook

# Copy the compiled JAR from the builder stage
COPY --from=builder /app/target/pulseHook-*.jar app.jar

# Expose the application port
EXPOSE 8080

# Configure JVM flags for container awareness
ENTRYPOINT ["java", "-jar", "-Dspring.profiles.active=docker", "app.jar"]