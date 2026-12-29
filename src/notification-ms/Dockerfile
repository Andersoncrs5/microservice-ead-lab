# syntax=docker/dockerfile:1.7
# ---------- build ----------
FROM eclipse-temurin:25-jdk-alpine AS build
WORKDIR /workspace

# Wrapper and pom first, so dependencies stay cached while only code changes.
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw
RUN --mount=type=cache,sharing=locked,target=/root/.m2 ./mvnw -B dependency:go-offline

COPY src src
RUN --mount=type=cache,sharing=locked,target=/root/.m2 ./mvnw -B -DskipTests package \
    && cp target/*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --launcher --destination extracted

# ---------- runtime ----------
FROM eclipse-temurin:25-jre-alpine
WORKDIR /app

# The base image lags behind Alpine security fixes; pull them in at build time.
RUN apk upgrade --no-cache

# Continuous profiler. It only runs when JAVA_TOOL_OPTIONS asks for it (ADR-0019).
ADD --chmod=644 --checksum=sha256:31532aadc816fae18203a40713b6f83585df031fab1b76e2188b93af091e4b92 \
    https://github.com/grafana/pyroscope-java/releases/download/v2.10.0/pyroscope.jar /opt/pyroscope.jar

RUN addgroup -S -g 10001 app && adduser -S -u 10001 -G app app
USER 10001:10001

# One layer per Spring Boot layer: dependencies change rarely, application often.
COPY --from=build --chown=app:app /workspace/extracted/dependencies/ ./
COPY --from=build --chown=app:app /workspace/extracted/spring-boot-loader/ ./
COPY --from=build --chown=app:app /workspace/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=app:app /workspace/extracted/application/ ./

ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
EXPOSE 8085

HEALTHCHECK --interval=10s --timeout=3s --start-period=60s --retries=5 \
  CMD ["wget", "-qO-", "http://localhost:8085/actuator/health/liveness"]

ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
