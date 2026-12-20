# syntax=docker/dockerfile:1
FROM eclipse-temurin:25-jdk-noble@sha256:0538ad255ad3893e3598b0b46f0314ae258481d483428c28f0ec3743602ac210 AS build
WORKDIR /build
RUN apt-get update && apt-get install --yes --no-install-recommends unzip && rm -rf /var/lib/apt/lists/*
COPY --chmod=755 mvnw ./
COPY .mvn .mvn
COPY core-service/pom.xml ./pom.xml
COPY core-service/src/main src/main
RUN --mount=type=cache,target=/root/.m2 ./mvnw --batch-mode --no-transfer-progress -Dmaven.test.skip=true package \
    && cp target/healthbridge-*.jar /build/healthbridge.jar

FROM eclipse-temurin:25-jre-alpine@sha256:69c2a26e9894016e274c880fa542956d005b3755f84db765145185e87405bd89
WORKDIR /app
RUN apk upgrade --no-cache && addgroup -S -g 10001 healthbridge && adduser -S -D -H -u 10001 -G healthbridge healthbridge
COPY --from=build /build/healthbridge.jar /app/healthbridge.jar
USER 10001:10001
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=65.0 -Duser.timezone=UTC"
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=4s --start-period=45s --retries=8 \
  CMD wget -q -O /dev/null http://127.0.0.1:8080/api/v1/health/readiness || exit 1
ENTRYPOINT ["java", "-jar", "/app/healthbridge.jar"]
