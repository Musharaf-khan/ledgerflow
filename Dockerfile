# Builds either service: docker build --build-arg MODULE=ledger-service .
FROM maven:3.9-eclipse-temurin-21 AS build
ARG MODULE
WORKDIR /src
COPY pom.xml .
COPY ledger-service ledger-service
COPY activity-service activity-service
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -q -pl ${MODULE} package -DskipTests

FROM eclipse-temurin:21-jre
ARG MODULE
RUN useradd --system --uid 10001 app
USER app
COPY --from=build /src/${MODULE}/target/${MODULE}-1.0.0.jar /app.jar
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=60", "-jar", "/app.jar"]
