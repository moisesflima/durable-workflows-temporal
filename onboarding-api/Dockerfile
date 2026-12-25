# Onboarding API Dockerfile
FROM maven:3.9.6-eclipse-temurin-21 AS build

WORKDIR /app

# Copy parent pom and module pom
COPY pom.xml .
COPY onboarding-api/pom.xml onboarding-api/

# Download dependencies
RUN mvn dependency:go-offline -pl onboarding-api -am

# Copy source
COPY onboarding-api/src onboarding-api/src

# Build
RUN mvn clean package -pl onboarding-api -am -DskipTests

# Runtime stage
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app

# Create non-root user
RUN addgroup -g 1000 -S appgroup && \
    adduser -u 1000 -S appuser -G appgroup

# Copy built jar
COPY --from=build /app/onboarding-api/target/onboarding-api-*.jar app.jar

# Change ownership
RUN chown appuser:appgroup app.jar

USER appuser

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]