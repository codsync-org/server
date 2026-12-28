# Build
FROM maven:3.9-eclipse-temurin-21 AS build

WORKDIR /app

COPY settings.xml /root/.m2/settings.xml
COPY pom.xml .
COPY src ./src

RUN mvn -B -DskipTests package

# Run
FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=build /app/target/codsync-backend-*.jar app.jar

ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+UseSerialGC"

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS -jar app.jar"]