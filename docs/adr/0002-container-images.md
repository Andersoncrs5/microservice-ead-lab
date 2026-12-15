# 2. Multi-stage Dockerfile per service on Temurin 25 Alpine

Date: 2026-12-15 · Status: Accepted

## Context
Each service is an independent Maven project (no parent POM) on Java 25 and Spring Boot 4.2.
Options were a Dockerfile, Cloud Native Buildpacks, or Jib.

## Decision
Every service has its own `Dockerfile` (identical today, free to diverge):
- build stage `eclipse-temurin:25-jdk-alpine` runs `./mvnw package`, with a BuildKit cache for `~/.m2`
  and the POM copied before the sources so dependencies stay cached;
- the jar is split with `java -Djarmode=tools ... extract --layers --launcher`;
- runtime stage `eclipse-temurin:25-jre-alpine`, one `COPY` per Spring Boot layer, non-root user,
  `-XX:MaxRAMPercentage=75`, healthcheck on `/actuator/health/liveness`.

## Consequences
- Services stay autonomous: each one builds from its own folder.
- Code-only changes rebuild just the small `application` layer.
- The same Dockerfile text lives in five places; a change has to be applied to each.
