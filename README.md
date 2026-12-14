# Transio Base V2

Phase 1 foundation for the Transio CAT Editor, Windows Live Meeting Box, and private Admin Console. The repository uses Java 21, Spring Boot 3.5.8, Spring Modulith 1.4.5, Gradle 8.14.3, React, TypeScript, Vite, Electron, PostgreSQL, Redis and MinIO.

## Windows development

Install a JDK 21 distribution, IntelliJ IDEA, Node.js 22 LTS, and Docker Desktop with Linux containers. Confirm that `java -version`, `node -v`, and `docker info` work in PowerShell. Use the included Gradle Wrapper. If PowerShell blocks the npm script shim, use `npm.cmd` as shown below.

From the repository root:

```powershell
Copy-Item .env.example .env
docker compose up -d --build --wait
```

In IntelliJ IDEA, open the `backend` directory as a Gradle project. Set the Project SDK and Gradle JVM to JDK 21, choose the wrapper as the Gradle distribution, and run `com.transio.TransioApplication`. The default Spring profile is `local`. If you customized `.env`, set the matching database and storage variables in the IntelliJ run configuration. Compose reads the root `.env` automatically. Spring needs values from its own environment.

If another PostgreSQL instance already uses port 5432, set `POSTGRES_HOST_PORT=25432` in `.env` and set `DB_URL=jdbc:postgresql://127.0.0.1:25432/transio` in the backend run configuration.

To start the backend from PowerShell:

```powershell
Set-Location backend
.\gradlew.bat bootRun
```

From the repository root, open each client in a separate terminal:

```powershell
Set-Location frontend
npm.cmd ci
npm.cmd run dev
```

```powershell
Set-Location desktop
npm.cmd ci
npm.cmd run build
npm.cmd start
```

- Open [Vite](http://localhost:5173) and use **Kiểm tra backend**. Vite proxies `/api` to port 8080.
- Use the same button in the native Electron window. Its preload calls a single health IPC handler, which targets `http://127.0.0.1:8080` by default.
- [API health](http://127.0.0.1:8080/api/v1/health) reports process health. [Actuator health](http://127.0.0.1:8080/actuator/health) checks PostgreSQL, Redis, and the MinIO bucket.
- Open [Swagger UI](http://127.0.0.1:8080/swagger-ui.html), [OpenAPI JSON](http://127.0.0.1:8080/v3/api-docs), or the [MinIO console](http://127.0.0.1:9001). The default private bucket is `transio-documents`.

## Profiles and test infrastructure

| Profile | Infrastructure and exposure |
| --- | --- |
| `local` | Loopback defaults, Swagger enabled, bucket created at startup if missing. |
| `test` | PostgreSQL on 15432, Redis on 16379, MinIO on 19000. Swagger and the deterministic test provider are enabled. |
| `staging` | Set database, Redis and storage environment variables. Swagger is disabled. Provision the private bucket before startup. |
| `prod` | Uses the same external configuration contract as staging. Local production simulation opts into bucket creation explicitly. |

To exercise the `test` profile manually, run `docker compose -p transio-test -f docker-compose.test.yml up -d --build --wait` from the root, then run the backend with `SPRING_PROFILES_ACTIVE=test`. Use `docker compose -p transio-test -f docker-compose.test.yml down` when finished. The automated integration tests start their own containers and select mapped ports independently.

The first MinIO image build compiles a pinned Community Edition release from source. The backend and its test JVM run in UTC to keep PostgreSQL startup independent of Windows timezone aliases.

Staging and production require `DB_URL`, `DB_USER`, `DB_PASSWORD`, `REDIS_HOST`, `STORAGE_ENDPOINT`, `STORAGE_ACCESS_KEY`, and `STORAGE_SECRET_KEY`. Override `REDIS_PORT` and `STORAGE_BUCKET` as needed.

## Local production simulation

From the root, after creating `.env` from `.env.example`:

```powershell
docker compose -p transio-sim -f docker-compose.prod.yml up -d --build
```

Nginx serves the [web app](http://127.0.0.1:8088), [API health](http://127.0.0.1:8088/api/v1/health), and [Actuator health](http://127.0.0.1:8088/actuator/health). The database, Redis, MinIO and backend stay on the Compose network. The simulation uses separate volumes from development. In the desktop terminal, run `$env:TRANSIO_API_URL = 'http://127.0.0.1:8088'` before starting Electron to target the simulation.

## Verification and packaging

- Backend, from `backend` — `.\gradlew.bat test bootJar`. With Docker running, build the MinIO test image first if you have not built a Compose stack. Run `docker compose -f docker-compose.test.yml build minio-test` from the root. Docker-backed Flyway and application tests are skipped when Testcontainers cannot reach Docker.
- Web and desktop, from each client directory — `npm.cmd ci`, `npm.cmd test`, and `npm.cmd run build`.
- Compose, from the root — run `docker compose --env-file .env.example -f <file> config --quiet` for each of `docker-compose.yml`, `docker-compose.test.yml`, and `docker-compose.prod.yml`.
- Windows installer, from `desktop` — `npm.cmd run package:win`. The unsigned NSIS installer is written to `release/`. The tag workflow uploads it as a GitHub Actions artifact.
- See [development progress](docs/DEVELOPMENT_PROGRESS.md) for actual verification results.
