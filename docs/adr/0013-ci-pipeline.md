# 13. CI on GitHub Actions: per-service matrix with quality gates and no external services

Date: 2026-12-15 · Status: Accepted

## Context
Five independent Maven services (no parent POM), each with its own Dockerfile. CI must run on pushes and pull
requests to `main` and `development`, check quality and security, and later publish images to Docker Hub.
Options for analysis were a hosted platform (SonarCloud, needs an account and a token) or tools that run inside
the build and report to GitHub. We chose the second: nothing to sign up for, no secrets, results in the Security tab.

## Decision
**Workflows** (`.github/workflows`)
- `ci.yml`: push/PR to `main` and `development`, plus manual runs.
  - `changes`: `dorny/paths-filter` picks the services whose `src/<service>/**` changed. Changes to
    `config/quality/**` or `ci.yml` rebuild all five; a manual run builds all five. Changes to `infra/wiremock/**`
    rebuild payment-ms and delivery-ms, whose tests use those files.
  - `build` (matrix per changed service): `spotless:check`, then `mvn verify`, which runs tests (Testcontainers
    on the runner's Docker), SpotBugs + FindSecBugs, PMD + CPD and the JaCoCo gate. Reports are uploaded as
    artifacts and the line coverage goes to the job summary.
  - `docker` (matrix, after `build`): builds the real image with Buildx (GHA layer cache per service, nothing
    pushed) and scans it with Trivy.
  - `lint`: actionlint for workflows, hadolint for every Dockerfile, `docker compose config` for the compose file.
  - `secrets`: gitleaks over the full history.
  - `trivy-repo`: Trivy over the repo (dependency CVEs, Dockerfile/compose misconfigurations, secrets).
  - `dependency-review`: on PRs, blocks new dependencies with HIGH+ advisories.
  - `ci-success`: one aggregate check, `CI result`, to mark as required in branch protection. It passes when
    jobs were skipped because no service changed, and fails if any job failed or was cancelled.
- `codeql.yml`: CodeQL `security-and-quality` for Java with `build-mode: none` (no build, all services at once),
  on push/PR and every Monday.
- `dependabot.yml`: weekly PRs to `development` for Maven (per service, Spring and quality plugins grouped),
  Docker base images (per service) and GitHub Actions.

**Gates in the POMs** (same block in each service, rules shared from `config/quality/`)
- Spotless with palantir-java-format. `./mvnw spotless:apply` fixes formatting locally.
- SpotBugs (effort Max, threshold Medium) with FindSecBugs; `spotbugs-exclude.xml` lists accepted patterns.
- PMD 7 `quickstart` rules (`pmd-ruleset.xml`) and CPD (100 tokens). Both fail the build.
- JaCoCo: report every build, fail below 60% line coverage (`jacoco.minimum.line.coverage`). `*Application`
  classes are excluded since they hold no logic.
- Trivy fails on CRITICAL/HIGH CVEs that have a fix. Unfixed ones are reported, not blocking.

**Versions**: actions are pinned to a major tag (Dependabot bumps them); tools and plugins to exact versions.

## Consequences
- A change in one service builds and tests only that service; shared changes still cover everything.
- `./mvnw verify` locally runs the same gates as CI (Docker needed for the tests).
- The quality plugin block is repeated in five POMs, like the Dockerfiles (ADR 0002).
- Fork PRs cannot upload SARIF, so those uploads are skipped for forks; the failing steps still gate them.
- Gates may need tuning as real code arrives (coverage minimum, PMD rules, SpotBugs exclusions); each change
  goes through this ADR's files, not inline suppressions scattered in code.
- Transitive CVEs found by Trivy are fixed by pinning in `dependencyManagement` with a comment saying when to drop
  the pin (today: `lz4-java` and `snappy-java` from `kafka-clients`).
- **Publishing is not done yet.** The commented `PUBLISH` block in `ci.yml` marks where a `publish` job goes:
  push events only, after `CI result`, Docker Hub login from secrets, `push: true` reusing the GHA cache.
