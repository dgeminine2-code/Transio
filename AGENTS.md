# TRANSIO — GLOBAL DEVELOPMENT RULES

## Project Objective

Transio is a production-oriented AI-powered translation platform consisting of:

- Transio CAT Editor Web Application.
- Transio Live Meeting Box Windows Desktop Application.
- Private Admin Console.

The project is intended for real users, not merely an academic demonstration.

## Source of Truth

Before implementing any task, inspect the existing repository and available documents:

- README.md
- AGENTS.md
- docs/TRANSIO_V1_SPEC.md
- docs/TRANSIO_UI_SPEC.md
- docs/srs/
- design/DESIGN_SYSTEM.md
- design/STITCH_LINKS.md
- design/stitch/

Preserve approved business requirements and UI designs.

If requirements conflict, report the conflict before implementation.

Do not silently invent business requirements.

## Technology Stack

Backend:
- Java 21.
- Spring Boot 3.x.
- Gradle Groovy DSL.
- Modular Monolith.
- Spring Modulith.
- Spring Security and JWT.
- Spring Data JPA.
- PostgreSQL.
- Redis.
- MinIO.
- Flyway.
- Spring AI where appropriate.
- WebSocket.
- WebClient.
- Swagger/OpenAPI.

Frontend:
- React.
- TypeScript.
- Vite.
- Tailwind CSS.
- shadcn/ui.
- React Router.
- TanStack Query.

Desktop:
- Electron.
- React.
- TypeScript.
- Electron Builder.
- Electron Updater when appropriate.

Infrastructure:
- Docker.
- Docker Compose.
- Nginx.
- GitHub Actions.

Python is optional and should only be introduced when technically necessary.

## Architecture Rules

- Maintain Modular Monolith architecture.
- Organize backend code by business module.
- Avoid circular module dependencies.
- Avoid direct access to another module's internal repositories.
- Use constructor dependency injection.
- Keep controllers thin.
- Separate DTOs from persistence entities.
- Use Flyway for database migrations.
- Centralize exception handling.
- Validate all external inputs.
- Maintain consistent API contracts.
- Use strict TypeScript.
- Create reusable frontend components.
- Avoid unnecessary dependencies and premature abstraction.

Do not introduce Microservices, Kubernetes, Kafka, Eureka, Config Server, or additional frameworks without approval.

## UI Rules

Google Stitch designs are the primary visual reference.

- Preserve approved layouts and visual identity.
- Preserve light and dark themes.
- Preserve lime-green accent colors.
- Use reusable components and shared design tokens.
- Do not redesign approved interfaces without permission.
- Report inaccessible or missing design references.
- Do not claim to have inspected inaccessible Stitch links.

The Live Meeting Box is an independent Windows overlay, not a video conferencing application.

## Local Development Rules

All development and testing must currently run locally.

Daily development:

- Spring Boot runs directly through IntelliJ IDEA.
- React runs through Vite.
- Electron runs directly on Windows.
- PostgreSQL, Redis, and MinIO run through Docker Compose.

Production simulation:

- Backend, frontend, Nginx, and infrastructure run through Docker Compose.
- Electron runs as a native Windows application.

Do not rent a VPS, purchase a domain, deploy publicly, or activate paid services.

## AI and Cost Rules

Follow Free-first, Paid-ready architecture.

- Use provider-independent AI interfaces.
- Provide deterministic mock providers.
- Keep API keys on the backend.
- Never expose private API keys to frontend or Electron.
- Paid providers must be explicitly enabled.
- Enforce user quotas and global budget limits.
- Never silently fall back to paid providers.
- Never return mock results as real AI results in production.

## Security Rules

- Never commit secrets.
- Validate resource ownership.
- Enforce backend authorization.
- Protect private user documents and meeting data.
- Require appropriate audio capture permissions and consent.
- Do not permanently store raw meeting audio by default.
- Do not log passwords, tokens, private documents, or conversation contents.
- Use secure Electron IPC and context isolation.

## Development Workflow

For every task:

1. Inspect relevant existing files.
2. Present a concise implementation plan.
3. Identify affected modules and dependencies.
4. Implement only the requested scope.
5. Preserve unrelated existing functionality.
6. Write or update automated tests.
7. Execute available tests and builds.
8. Fix errors introduced by the implementation.
9. Update relevant documentation.
10. Report actual results and remaining limitations.

Do not overwrite unrelated user changes.

Do not commit, push, deploy, or perform destructive operations without approval.

## Progress Tracking

Maintain docs/DEVELOPMENT_PROGRESS.md with:

- Current phase.
- Completed tasks.
- Pending tasks.
- Modified modules.
- API endpoints.
- Database migrations.
- Test results.
- Known issues.
- Technical decisions.
- Recommended next task.

Never mark a task as completed unless its implementation has been verified.

Stop after completing the requested phase and wait for approval before continuing.