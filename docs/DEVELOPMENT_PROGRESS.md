# Transio development progress

## Current phase

Phase 2.8 — Core Backend Integration Testing and Review, **CONDITIONAL PASS**. Đủ điều kiện bắt đầu Phase 3 trên môi trường phát triển sau phê duyệt. Chưa sẵn sàng triển khai công khai.

## Phase 2.8 — Review Core Backend

- Đối chiếu 23 nhóm truy vết với SRS, nguồn và test. Có 13 nhóm đã triển khai trong phạm vi ghi ở bảng, 3 nhóm một phần, 1 thiếu ghi audit lifecycle và 6 ngoài phạm vi mốc. Các module nền gồm Auth, User, AI, Quota, Storage, Admin tối thiểu và Electron lab phát triển. API hiện có trong báo cáo; không thêm endpoint hoặc migration.
- Sửa quyết toán Quota để kết hợp token từ các báo cáo riêng khi có đủ bằng chứng. Nginx chuyển đúng namespace Swagger/OpenAPI lên backend và chỉ expose health ở namespace Actuator. Đặt timeout kết nối và lệnh Redis mặc định hai giây. SHA-256 V1–V4 khớp bản trước review.
- `gradlew.bat clean build --console=plain` lượt cuối **74 đạt, 0 lỗi, 0 bỏ qua**. Có 42 bài tích hợp Docker, gồm Flyway DB rỗng, V1 → V4 và V3 → V4; ai/quota với fixture; private Storage; Auth/User; ca cross-module và Spring Modulith trong bộ tổng. Frontend 1/1 và desktop 4/4, TypeScript/Vite build và NSIS thành công. Smoke Windows tổng hợp và mic mô phỏng đạt. Prototype không có trong ASAR.
- Ba cấu hình Compose hợp lệ. Simulation riêng lần lượt chạy prod và staging, health đều 200 và Swagger/OpenAPI bị chặn. Prod xác minh Auth/Storage qua Nginx; khi Redis dừng, usage vẫn 200 và Actuator trả 503 trong 2,06 giây, sau đó phục hồi về 200. Các container thử đã dừng; volume được giữ lại.
- Hosted GitHub Actions, llama.cpp runtime/model thật, STT/OCR thật, mic vật lý, WSS production và ứng dụng họp chưa xác minh ở Phase 2.8. Điều kiện vận hành còn có rate limit, kiểm soát dung lượng, audit/retention và đối soát chi phí thật.
- [Báo cáo test, API và migrations](testing/PHASE_2_TEST_REPORT.md) · [Ma trận truy vết](testing/PHASE_2_REQUIREMENTS_TRACEABILITY.md) · [Review bảo mật](testing/PHASE_2_SECURITY_REVIEW.md) · [Review kiến trúc](architecture/PHASE_2_ARCHITECTURE_REVIEW.md) · [Luồng backend và 24 câu hỏi](learning/02-08-core-backend-review.md)
- Mốc tiếp theo theo kế hoạch là Phase 3 sau khi người dùng phê duyệt. Khi chuẩn bị vận hành, ưu tiên rate limit auth/upload, audit lifecycle và quyết định retention.

## Phase 2.7 — Phạm vi và kết quả

- Thêm lab riêng trong `desktop/prototype` và script desktop. Electron 39.8.10 giữ sandbox, context isolation và tắt Node integration. Luồng mic/loopback cần click Start có xác nhận, cấp quyền ngắn hạn và từ chối camera. Các frame PCM nằm trong RAM. Không có endpoint, migration hoặc nhà cung cấp STT mới.
- Trên Windows build 26300 với Chromium 142.0.7444.265, ba smoke chạy thành công: tín hiệu tổng hợp, mic Chromium mô phỏng và loopback hệ thống thật với tone 523Hz được đồng ý. PCM16 LE mono ở 48kHz, chunk 20ms (1.920 byte), tải đệm đạt 2/4 chunk trong mẫu loopback. RTT nội bộ loopback trung bình 26,06ms, cao nhất 32,8ms, gồm ACK mô phỏng 25ms. Mất kết nối nội bộ dừng ACK, nối lại có khoảng sequence và Stop giải phóng track.
- Tự động kiểm chứng always-on-top, opacity, compact/restore bounds, native resize, bật xuyên chuột và phục hồi bằng timer. Chưa thử kéo bằng chuột vật lý, click đi đến cửa sổ bên dưới, phím tắt khi app khác foreground hoặc exclusive fullscreen.
- `npm.cmd test` đạt 4/4. `npm.cmd run build`, `npm.cmd run audio:build` và `npm.cmd run package:win` thành công. Kiểm tra ASAR có 98 mục và không có prototype. Installer NSIS local chưa ký.
- Microphone vật lý, Edge/Chrome riêng, Google Meet, Teams, Zoom, Discord và thu riêng từng ứng dụng chưa xác minh. Phase 5 cần kiểm tra thiết bị thật, giữ stream ID theo nguồn, chuẩn hóa PCM16 mono 16kHz theo `AiRequest.Speech` và đo đường WSS xác thực. Phase 2.8 chỉ bắt đầu sau phê duyệt.
- [Thu âm, số đo và ma trận Windows](architecture/AUDIO_CAPTURE_FEASIBILITY.md) · [Overlay](architecture/ELECTRON_OVERLAY_FEASIBILITY.md) · [Bài học và câu hỏi bảo vệ](learning/02-07-electron-audio-capture.md)

## Phase 2.6 — Phạm vi và quyết định

- Module `storage` sở hữu cổng lưu object, MinIO adapter, metadata và worker dọn. MinIO cục bộ là storage private theo đặc tả V1/Phase 1. PostgreSQL giữ metadata; filesystem chỉ staging ngắn hạn để kiểm tra và tính SHA-256.
- Module `auth` bảo vệ `POST /api/v1/files`, `GET /api/v1/files/{id}`, `GET /api/v1/files/{id}/content` và `DELETE /api/v1/files/{id}` bằng Bearer principal. Tải qua API với kiểm tra owner. Tên trùng được phép với key riêng. Upload cho DOCX, SRT và TXT UTF-8 mặc định 20.000.000 byte; Nginx simulation có trần request riêng cho route upload.
- [V4__storage_objects.sql](../backend/src/main/resources/db/migration/V4__storage_objects.sql) thêm `storage.objects`, FK chủ sở hữu, checksum SHA-256, trạng thái và index cleanup. Hash V1–V3 trùng bản trước triển khai. Giữ ảnh MinIO ghim `transio-minio:2025-10-15`.
- Thao tác với MinIO nằm ngoài transaction DB. PENDING quá hạn và READY chưa gắn quá 24 giờ được chuyển sang DELETE_PENDING để worker retry. Tombstone cho DELETE idempotent. Kiểm kê orphan dưới prefix riêng ở chế độ báo cáo. Các module nghiệp vụ có API nội bộ để gắn hoặc lên lịch hủy object cùng transaction của mình.
- `gradlew.bat clean test bootJar --console=plain` thành công với **67 bài đạt, 0 lỗi, 0 bỏ qua**. Gồm 9 bài tích hợp Storage chạy PostgreSQL 16 và MinIO đã ghim qua Testcontainers, 4 bài unit kiểm tra file, nâng cấp Flyway V3 → V4 và kiểm tra kiến trúc Spring Modulith. Kiểm tra upload/download/delete thật, quyền owner, đọc ẩn danh bị MinIO từ chối, multipart 413 qua Tomcat, cleanup và phục hồi. Dùng fault injection để mô phỏng outage, lỗi DB và lỗi sau khi ghi blob.
- `docker compose --env-file .env.example -f docker-compose.prod.yml config --quiet` và `nginx -t` trên ảnh simulation cục bộ thành công. Chưa chạy lại toàn stack simulation.
- Kiểm tra cấu trúc file và giới hạn tài nguyên đã có. Scanner malware, parser nghiệp vụ Phase 4, đầu vào ảnh OCR Q2 và chính sách purge tài khoản còn ở các mốc tiếp theo. Không tích hợp RAW audio, signed URL hoặc bucket công khai.
- [API, mã lỗi và ví dụ](api/README.md#file-riêng-tư--phase-26) · [Kiến trúc, cấu hình và phục hồi](architecture/STORAGE_MODULE.md) · [Bài học và câu hỏi bảo vệ](learning/02-06-minio-storage.md)

## Phase 2.5 — Phạm vi và quyết định

- Module `quota` sở hữu reservation, quyết toán và ledger PostgreSQL. Module `ai` gọi public API Quota trước dispatch và khi kết thúc; module `auth` bảo vệ `GET /api/v1/users/me/usage`. Route chỉ trả usage, phần đang giữ và hạn mức của principal.
- `V3__quota_and_budget.sql` thêm window, reservation, reservation items và usage ledger. V1/V2 giữ nguyên. Usage lưu metadata request/provider, token và nguồn đo, ký tự, trang, thời lượng audio, trạng thái, latency và chi phí ước tính VND. Redis không tham gia quyết định sổ bền vững.
- Hạn mức và kỳ UTC cấu hình được; mặc định ngày cho user, tháng cho ngân sách, audio dùng mili giây. Opt-in paid mặc định tắt. Lượt có thể tính phí còn cần bảng giá, quota input có biên khi áp dụng và trần ứng dụng. Chi phí dùng BigDecimal. Chi phí chưa rõ sau dispatch được giữ đến khi có dữ liệu đối soát.
- Giải phóng reservation HELD hết hạn; IN_FLIGHT hết hạn chuyển RECONCILE. Request và dispatch dùng ID ổn định cho idempotency. Counter và usage được ghi trong cùng transaction.
- [Thiết kế quota và cấu hình](architecture/QUOTA_AND_BUDGET.md) · [Bài học và câu hỏi bảo vệ](learning/02-05-quota-budget.md) · [Hợp đồng usage](api/README.md#usage-và-quota--phase-25)
- `gradlew.bat clean test bootJar` thành công với **54 bài đạt, 0 lỗi, 0 bỏ qua**. Có 7 bài tích hợp quota PostgreSQL 16/Testcontainers và 2 bài unit bổ sung. Đã kiểm tra nâng cấp Flyway từ V2, module qua Spring Modulith, giữ chỗ đồng thời, biên chính xác, idempotency, cancellation, Redis mất kết nối, tránh dispatch khi thiếu giá, khi hết ngân sách và đối soát sau lỗi. SHA-256 của V1/V2 khớp bản trước triển khai.
- Rate limit ngắn hạn, cảnh báo Admin chủ động, đối soát với hóa đơn provider và kết nối CAT/Live thực tế thuộc công việc sau. Các fixture giá chỉ dùng kiểm thử cục bộ; không gửi request tính phí.

## Phase 2.4 — Phạm vi và quyết định

- Module `ai` có hợp đồng kiểu rõ ràng cho dịch batch text, STT theo chunk và OCR một ảnh trang. Registry chọn provider/model theo capability và priority; gateway chuẩn hóa lỗi, hỗ trợ hủy, thử lại giới hạn, `Retry-After`, circuit breaker riêng theo route và fallback theo cấu hình.
- Adapter `llama-cpp` dùng WebClient trên loopback cho dịch text. Mặc định không có route bật và trả `NO_PROVIDER`. Fixture mock chỉ ở test source. STT/OCR mới được kiểm thử ở hợp đồng; embeddings chưa có yêu cầu đã duyệt.
- `AiUsage` tách dữ liệu đo được, dữ liệu provider báo, ước tính và biến không có dữ liệu. Có ID riêng cho từng lần dispatch. Quota integration mới ở hợp đồng; không lưu ledger hoặc gửi lại một dispatch có thể tính phí nếu chưa có đảm bảo lặp an toàn.
- Thay đổi nằm trong module AI, cấu hình và tài liệu. Không thêm REST endpoint, phụ thuộc Gradle hay migration. SHA-256 V1 và V2 giữ nguyên. JAR chứa adapter llama.cpp và loại trừ fixture mock.
- `gradlew.bat clean test bootJar` thành công với **45 bài đạt, 0 lỗi, 0 bỏ qua**. Có 19 bài AI, gồm 6 bài HTTP WireMock. Bộ hồi quy Auth/User, Flyway, PostgreSQL/Redis/MinIO Testcontainers và Spring Modulith đều chạy. WireMock xác minh model discovery, payload dịch, token usage, lỗi 401/429, timeout, chặn redirect, tool call và JSON thừa.
- [Thiết kế và cấu hình gateway](architecture/AI_PROVIDER_GATEWAY.md) · [So sánh nhà cung cấp](architecture/AI_PROVIDER_COMPARISON.md) · [Bài học và câu hỏi bảo vệ](learning/02-04-ai-provider-gateway.md)
- Runtime llama.cpp/model thật, chất lượng dịch, độ trễ production và các provider cloud chưa xác minh. OCR trong Web MVP vẫn chờ duyệt phạm vi, còn Live streaming và đếm quota bền vững thuộc mốc tiếp theo tương ứng.

## Phase 2.3 — Phạm vi và kết quả

- Module User triển khai hồ sơ và JSONB preferences. Profile cho phép sửa tên hiển thị và chỉ trả ID, email, tên, role. Preferences có mã ngôn ngữ mặc định, theme và tùy chỉnh Live Box theo SRS. Dữ liệu cũ `{}` và settings row chưa có dùng mặc định. Public API nội bộ `UserManagement.findPreferences` trả snapshot kiểu rõ ràng.
- `GET/PATCH /api/v1/users/me` và `GET/PUT /api/v1/users/me/preferences` dùng chủ sở hữu từ Bearer principal. Không có tuyến self-service chọn ID người khác, đổi email/role/status hay tự xóa account. PUT thay toàn bộ preferences.
- `PATCH /api/v1/admin/users/{id}/status` thực hiện phần khóa/mở khóa được duyệt trong FR-ADMIN-01. Service bảo vệ owner và phát sự kiện đồng bộ `AccountLocked`; Auth thu hồi phiên còn hiệu lực trong cùng transaction. Danh sách, tìm kiếm và giao diện Admin nằm ngoài mốc này.
- Giữ nguyên cả hai migration V1/V2 và không thêm dependency, table hoặc cột. Module `user`, `admin` và `auth` có thay đổi; hợp đồng JWT và các endpoint Phase 2.2 giữ nguyên. [API và ví dụ](api/README.md) · [Bài học và câu hỏi bảo vệ](learning/02-03-user-management.md)
- `gradlew.bat clean test bootJar` đạt **27 bài, 0 lỗi, 0 bỏ qua**. Trong đó có 8 bài tích hợp User/Admin trên PostgreSQL 16, 2 bài unit preferences và toàn bộ 17 bài hồi quy Phase 2.2, gồm Flyway, Spring Modulith và nền tảng PostgreSQL/Redis/MinIO. Lần kiểm tra lại ban đầu bỏ qua Testcontainers vì Docker Desktop đang tắt; bộ cuối chạy đầy đủ sau khi khởi động Docker.
- Tự xóa tài khoản và retention vẫn chờ chính sách đã duyệt. Web/Electron hiện có hợp đồng backend; chưa có màn hình hồ sơ hoặc đồng bộ giao diện thực tế. Rate limiting, dọn token hết hạn và thu hồi quyền trên WebSocket đang mở vẫn là các việc còn lại.

## Phase 2.2 — Phạm vi thực hiện

- Module `user` sở hữu account, settings và repository. Module `auth` sở hữu credential, phiên, refresh token, filter chain và các REST endpoint. Auth gọi public API của User; không truy cập repository nội bộ. Cấu hình local/Compose nhận khóa JWT từ môi trường.
- Migration [V2__identity_auth_audit.sql](../backend/src/main/resources/db/migration/V2__identity_auth_audit.sql) tạo `usr`, `auth`, `audit` cùng PK, FK và index. V1 giữ nguyên. `audit.events` là bảng chuẩn bị cho nghiệp vụ Admin sau.
- Public POST `/api/v1/auth/register`, `/login`, `/refresh` theo cùng tiền tố auth. Protected `GET /api/v1/auth/me`, `POST /api/v1/auth/logout`; owner-only `GET /api/v1/admin/me`. [Hợp đồng API](api/README.md)
- Tài khoản bootstrap lưu role `OWNER` và được ánh xạ sang `ADMIN`. Đăng ký công khai chỉ cấp USER. Chọn email ASCII, access Bearer JWT, refresh opaque chỉ lưu SHA-256, hạn refresh tuyệt đối từ lúc login và kiểm tra phiên DB trên mỗi request. Replay, logout và khóa tài khoản đều được kiểm tra trong luồng xác thực.
- [Bài học xác thực và JWT](learning/02-02-authentication-jwt.md) mô tả lớp đang chạy và các câu hỏi bảo vệ. Hợp đồng web/Electron và Admin đã được ghi; chưa triển khai màn hình hoặc IPC xác thực.
- Không có yêu cầu đổi hoặc đặt lại mật khẩu trong SRS áp dụng cho đợt này. Rate limit chống brute-force, chính sách dọn session/token đã hết hạn, quy trình khóa/mở khóa và thu hồi phiên toàn tài khoản qua Admin, cùng xác thực kết nối WebSocket đang hoạt động là các hạng mục còn lại. Q1/Q2/Q4–Q7 của thiết kế vẫn cần chốt theo mốc liên quan; Q3 đã có quyết định cho 2.2.

## Phase 2.2 — Kết quả xác minh

- `gradlew.bat clean test bootJar` thành công với **17 test đạt, 0 lỗi, 0 bỏ qua**, gồm 9 test tích hợp Auth trên PostgreSQL 16/Testcontainers, test PasswordPolicy, test kiến trúc Spring Modulith, test Flyway nâng cấp V1 → V2 và test nền tảng PostgreSQL/Redis/MinIO.
- Refresh đồng thời cùng token tạo đúng một hậu nhiệm. Yêu cầu còn lại trả 401, thu hồi cả family và chặn token vừa phát. Bộ test cũng kiểm tra khóa account, logout, token hết hạn hoặc bị sửa, phân quyền USER/ADMIN, Swagger Bearer, và chính sách JSON/CORS.
- `docker compose --env-file .env.example -f docker-compose.prod.yml config --quiet` đạt. SHA-256 của V1 vẫn là `69D295A22354A055743956EFA56B8C6BF14C76414707A3A1B19F9A1FFB4FEB7D`. Đợt này không chạy toàn bộ production simulation hoặc kiểm thử đăng nhập từ UI.

## Phase 2.1 design status

- Reviewed SRS v2.0, the V1 and UI specifications, and the actual backend package structure, configuration and Flyway V1 migration. The repository has no business JPA entities or repositories at the time of review.
- Drafted the [database design](database/DATABASE_DESIGN.md), [ERD](database/ERD.md), [data dictionary](database/DATA_DICTIONARY.md), [module ownership](database/MODULE_OWNERSHIP.md), [migration plan](database/MIGRATION_PLAN.md), and [Vietnamese learning and interview guide](learning/02-database-design.md).
- The proposal covers identity, CAT/document jobs, live transcripts, glossary/TM, storage, provider configuration, quota and audit. Translation and Admin use module APIs without separate persistence tables.
- Q1–Q7 in the design require sign-off on storage, OCR and history scope, owner administration, delivery scope, retention, quota and API/data rules.
- Validated all three Mermaid ERD blocks with the Mermaid parser, matched all 23 entity tables against the data dictionary, checked local Markdown links and confirmed the proposed Java module dependency graph is acyclic. The SHA-256 of `V1__foundation.sql` matched its pre-design value.
- Phase 2.1 changes documentation only. No application module, dependency, endpoint, or SQL migration was changed. No design-stage DDL or runtime test has been executed.

## Phase 1 implementation history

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

Phase 1 applied `V1__foundation.sql`. Phase 2.2 adds V2 without changing V1. The Flyway integration test now migrates to V1, upgrades to V2, validates, and confirms a repeat run applies zero migrations.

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

Phase 3 — CAT Editor Web là mốc tiếp theo. Phase 2.8 đã được duyệt để tiếp tục phát triển cục bộ. Chờ yêu cầu bắt đầu Phase 3 trước khi triển khai.
