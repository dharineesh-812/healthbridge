# syntax=docker/dockerfile:1
FROM eclipse-temurin:21-jdk-noble@sha256:43151467884a80872f6b3683c08969a8d07188ce3d0c357da52bb7e931c350c1 AS build
WORKDIR /build
RUN apt-get update && apt-get install --yes --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*
COPY --chmod=755 backend/mvnw ./
COPY backend/.mvn .mvn
COPY backend/core-service/pom.xml ./pom.xml
COPY backend/core-service/src/main src/main
RUN --mount=type=cache,target=/root/.m2 ./mvnw --batch-mode --no-transfer-progress -Dmaven.test.skip=true package \
    && cp target/healthbridge-*.jar /build/healthbridge.jar

FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
WORKDIR /app
RUN apk upgrade --no-cache && addgroup -S -g 10001 healthbridge && adduser -S -D -H -u 10001 -G healthbridge healthbridge
COPY --from=build /build/healthbridge.jar /app/healthbridge.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65.0 -Duser.timezone=UTC"
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=4s --start-period=45s --retries=8 \
  CMD wget -q -O /dev/null http://127.0.0.1:${PORT:-8080}/api/v1/health/readiness || exit 1
ENTRYPOINT ["java", "-jar", "/app/healthbridge.jar"]
