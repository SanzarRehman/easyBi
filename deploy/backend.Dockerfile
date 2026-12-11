# syntax=docker/dockerfile:1.7
# EasyBI backend image. Build context: ../backend (see deploy/docker-compose.prod.yml).
# Tests are not run here: run ./mvnw verify on a machine with Docker before deploying.
FROM eclipse-temurin:25-jdk AS build
RUN apt-get update && apt-get install -y --no-install-recommends curl unzip && rm -rf /var/lib/apt/lists/*
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 chmod +x mvnw && ./mvnw -B -q dependency:go-offline || true
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -DskipTests -Djacoco.skip=true package \
    && cp "$(ls target/*.jar | grep -v -- '-plain' | head -1)" /src/app.jar

FROM eclipse-temurin:25-jre
RUN groupadd --system easybi && useradd --system --gid easybi --home /app easybi \
    && mkdir -p /app /tmp/easybi-uploads && chown easybi:easybi /app /tmp/easybi-uploads
WORKDIR /app
COPY --from=build --chown=easybi:easybi /src/app.jar /app/app.jar
USER easybi
EXPOSE 8090
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError"
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
