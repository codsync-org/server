# Build
FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY pom.xml .
COPY src ./src

# Retry Maven build if Maven Central temporarily rate-limits requests
RUN for i in 1 2 3; do \
      mvn -B -DskipTests package && exit 0; \
      echo "Maven build failed. Retrying in 20 seconds..."; \
      sleep 20; \
    done; \
    exit 1

# Run
FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /app/target/codsync-backend-*.jar app.jar

ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC"

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]