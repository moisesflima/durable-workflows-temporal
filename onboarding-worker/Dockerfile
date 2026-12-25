# Onboarding Worker Dockerfile
FROM maven:3.9.6-eclipse-temurin-21 AS build

WORKDIR /app

# Copy parent pom and module pom
COPY pom.xml .
COPY onboarding-worker/pom.xml onboarding-worker/

# Download dependencies
RUN mvn dependency:go-offline -pl onboarding-worker -am

# Copy source
COPY onboarding-worker/src onboarding-worker/src

# Build
RUN mvn clean package -pl onboarding-worker -am -DskipTests

# Runtime stage
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app

# Create non-root user
RUN addgroup -g 1000 -S appgroup && \
    adduser -u 1000 -S appuser -G appgroup

# Copy built jar
COPY --from=build /app/onboarding-worker/target/onboarding-worker-*.jar app.jar

# Change ownership
RUN chown appuser:appgroup app.jar

USER appuser

EXPOSE 8081

ENTRYPOINT ["java", "-jar", "/app/app.jar"]