# Transio development progress

## Current phase

Phase 1 — Project Foundation. Verified on Windows on 2026-12-14.

## Implemented

- Generated the Gradle 8.14.3 Wrapper and both npm lockfiles. CI and the application Dockerfiles use the checked-in wrapper and npm locks.
- Preserved the Spring Boot 3.5.8 and Spring Modulith 1.4.5 modular monolith. The architecture test verifies detected modules from the application package. The versions align with the [Spring Modulith compatibility matrix](https://docs.spring.io/spring-modulith/reference/1.4/appendix.html) and [Spring Boot build requirements](https://docs.spring.io/spring-boot/3.5/system-requirements.html).
- Added a MinIO Actuator indicator that checks access to the configured private bucket. Local and test profiles initialize the bucket, and production simulation opts in explicitly.
- Enabled Spring MVC problem details, tested the sanitized validation response, and limited public access to health and applicable Swagger routes. Restricted the mock provider to the test profile.
- Preserved the existing React screens and Tailwind configuration. Electron validates the health IPC sender as the main frame of the packaged renderer and bounds the HTTP request.
- Added isolated Redis and MinIO services to the test Compose file. Development, test and production simulation use the same pinned MinIO Community Edition source build.
- Updated the Windows and IntelliJ IDEA setup in the README and pointed the UI specification at AGENTS.md.

## Modified modules

Backend application bootstrap, `common`, `config`, `storage`, and the `ai` test provider. Build and configuration changes cover the backend, frontend, desktop, Compose, Nginx, and GitHub Actions.

## Endpoints

| Endpoint | Scope |
| --- | --- |
| `GET /api/v1/health` | Public process health. |
| `GET /actuator/health` | Public aggregate health. PostgreSQL, Redis and the MinIO bucket contribute to status. |
| `GET /swagger-ui.html` and `GET /v3/api-docs` | Local and test profiles. |

## Database migrations

The existing `V1__foundation.sql` remains the only migration. The Flyway integration test checks initial migration, validation, and a repeat run against PostgreSQL 16.

## Technical decisions

- Run the backend JVM and Gradle test workers in UTC because PostgreSQL rejected the Windows JDK's `Asia/Saigon` alias.
- Build MinIO locally from the pinned Community Edition source after its former Docker Hub image disappeared and Quay denied the pull. The SRS describes local file storage for its MVP, while the V1 spec and Phase 1 explicitly require validating the starter's MinIO integration. [MinIO Community Edition](https://github.com/minio/minio)
- The V1 spec limits the deterministic mock provider to tests. The starter also enabled it in local development, so Phase 1 removed the local activation.

## Verification

- Backend `test bootJar` passed with Java 21.0.12 and Gradle 8.14.3. All eight tests passed, including Modulith, HTTP security, problem details, Flyway, and Docker-backed checks against PostgreSQL, Redis and MinIO.
- Windows frontend and desktop clean installs each passed one Vitest test and a TypeScript/Vite build. The web build produced Tailwind output.
- The Windows NSIS packaging command produced the unsigned x64 installer at `desktop/release/Transio-Setup-0.2.0.exe`. Installation and uninstall were outside the build check.
- All three Compose files passed configuration validation. Development and test services reached healthy status. The production simulation built its images, started all services, and served both health endpoints through Nginx.
- The `local`, `test`, `staging`, and `prod` profiles each started with real infrastructure and reported `UP` for PostgreSQL, Redis, and the MinIO bucket. Swagger and OpenAPI worked with local and test, and direct documentation requests returned HTTP 403 with staging and prod.
- Vite proxy connectivity and native Windows Electron IPC reached the Spring Boot API while PostgreSQL, Redis and MinIO were healthy. An isolated failure-path smoke test confirmed that Actuator returned HTTP 503 and `DOWN` when dependencies were unavailable.
- All four GitHub Actions workflow files passed local YAML parsing and structural validation.

## Known limitations and pending work

- Hosted GitHub Actions execution remains unverified.
- Development verification used PostgreSQL host port 25432 because port 5432 was occupied on the Windows host. The README documents the override.

## Recommended next task

Begin Phase 2 core work after approval.
