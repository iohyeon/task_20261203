# syntax=docker/dockerfile:1
FROM eclipse-temurin:25-jdk-noble AS build
ARG MODULE
WORKDIR /workspace
COPY gradlew settings.gradle.kts build.gradle.kts gradle.properties ./
COPY gradle ./gradle
COPY member-service ./member-service
COPY group-service ./group-service
RUN chmod +x gradlew \
    && ./gradlew --no-daemon ":${MODULE}:bootJar" \
    && cp "${MODULE}/build/libs/${MODULE}.jar" /tmp/app.jar

FROM eclipse-temurin:25-jre-noble
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /tmp/app.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
