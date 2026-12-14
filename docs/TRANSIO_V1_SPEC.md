# Transio V1.0 technical specification
Real AI translation product: web CAT Editor (text, documents, OCR, segment editing, glossary, TM, history), independent Windows Live Meeting Box (system audio, STT, bilingual streaming overlay, compact/subtitle modes, reconnect), private owner Admin (users, jobs, meetings metadata, provider health, quota, costs, audit). Not a meeting platform. SRS is business source of truth; report conflicts.

## Architecture
Modular monolith: auth, user, translation, document, live, glossary, memory, ai, quota, admin, storage, audit, common, config. Spring Modulith verification; public module APIs and events; DTOs, thin controllers, transactions, no cross-module repositories. PostgreSQL + Flyway, Redis, MinIO; pgvector optional. Java 21 Spring Boot Gradle Groovy, React TypeScript Vite Tailwind shadcn/ui, Electron TypeScript renderer and secure IPC, Spring AI/WebClient as needed, optional Python worker. REST /api/v1 and authenticated WebSocket. JWT rotation/revocation and owner-only admin planned. No microservices/Kafka/Kubernetes initially.

## AI and privacy
Free-first paid-ready provider interfaces for translation, STT, OCR, embeddings if needed. Deterministic mock for tests only. Future gateway: routing, timeouts, bounded retry, quota, cost tracking, budget reservations and fallback; paid providers explicitly enabled. Verify provider terms, quality and pricing. No keys in clients. Audio consent and capture indicator; no permanent raw audio by default; transcript deletion/retention; no private content in admin/logs. Secure Electron preload, no arbitrary IPC, validate uploads and resource ownership.

## Delivery
Local daily: IntelliJ backend, Vite web, Electron on Windows; Docker infra. Production simulation: Docker backend/web/Nginx/infra; native EXE. Test local fully before renting VPS; staging over Internet, closed beta, domain HTTPS then public release. Budget target 200–300k VND/month, unverified capacity. Initial VPS estimate 2 vCPU/4GB, benchmark. GitHub private repo, CI tests, versioned images and Windows installer; public binaries separate. Backup/restore, rollback, monitoring, HTTPS before release.

## Phases
1 Foundation (current): runnable base, profiles, infrastructure, health, mock provider, CI, architecture test. Verify builds and dependency locks before marking done.
2 Core: auth, user, provider gateway, quota, storage, early audio capture prototype.
3 CAT: text, document, OCR, editing, glossary, TM, history, export.
4 Live: audio capture, streaming STT/translation, overlay, reconnect, history.
5 Admin: users, metadata monitoring, cost, quota, health, audit.
6 Full local: JUnit/Mockito/Testcontainers/WireMock, Vitest/Playwright, k6, security, long meetings, clean Windows installer, backup restore.
7 VPS staging and public release after approval.
Implement one phase at a time; report actual tests, blockers and next steps.
