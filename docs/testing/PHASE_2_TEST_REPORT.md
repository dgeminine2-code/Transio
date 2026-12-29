# Báo cáo kiểm thử Core Backend — Phase 2.8

## Kết luận

**CONDITIONAL PASS**. Core Backend đủ làm nền để bắt đầu Phase 3 trong môi trường phát triển sau khi được phê duyệt. Trước vận hành với người dùng thật, cần rate limit xác thực, giới hạn dung lượng, chính sách retention/audit và xác minh provider thực theo từng capability. Những mốc chưa thực hiện bao gồm CAT/Live/Admin Console đầy đủ, WSS production, provider tính phí và phát hành công khai.

Phạm vi review thuộc working tree Phase 2 trên commit nền Phase 1 `57bd35d`. Quy tắc nguồn là SRS v2.0, V1/UI và quyết định từng mốc. Worktree có thay đổi Phase 2 từ trước; không tạo commit, tag hay push. [Bảng truy vết](PHASE_2_REQUIREMENTS_TRACEABILITY.md) · [Review bảo mật](PHASE_2_SECURITY_REVIEW.md) · [Review kiến trúc](../architecture/PHASE_2_ARCHITECTURE_REVIEW.md)

## Lệnh và kết quả thực tế

| Lệnh / kiểm tra | Exit | Kết quả |
| --- | --- | --- |
| `backend: gradlew.bat test --tests 'com.transio.ai.QuotaIntegrationTest.reconcilesTokenCountsReceivedInSeparateReports' --console=plain` | 1 trước sửa | Tái hiện 1 lỗi trên PostgreSQL: kỳ vọng CLOSED, thực tế RECONCILE. |
| `backend: gradlew.bat clean build --console=plain`, lần đầu sau sửa | 1 | 74 bài, hai lỗi trong test mới: so giá trị số JSON với kiểu Java quá chặt, và Mockito gọi stub trước khi gắn lỗi DB mô phỏng. Đã sửa assertion để so số thập phân và chuyển stub sang `doThrow`. |
| `backend: gradlew.bat clean build --console=plain`, lượt cuối sau khi đặt Redis timeout | 0 | JUnit XML xác nhận **74 đạt, 0 thất bại, 0 lỗi, 0 bỏ qua**. Boot JAR và plain JAR được tạo. |
| `frontend: npm.cmd test`, `npm.cmd run build` | 0 / 0 | 1/1, TypeScript và Vite build. |
| `desktop: npm.cmd test`, `npm.cmd run package:win` | 0 / 0 | 4/4; script package chạy TypeScript + Vite, NSIS cục bộ chưa ký. Electron Builder dùng fallback duyệt dependency vì `powershell.exe` không thấy; ASAR 98 mục và không chứa prototype. |
| `desktop: npm.cmd run audio:smoke`; `electron.cmd prototype/main.cjs --smoke-mic` | 0 / 0 | Windows build 26300, Electron 39.8.10; tổng hợp, mic Chromium mô phỏng, start/stop, cấp quyền, giới hạn buffer, ngắt/nối, overlay và timer phục hồi. RTT nội bộ TB 26,16ms và 26,28ms tại mốc active; gồm ACK mô phỏng 25ms. |
| `docker compose --env-file .env.example -f <file> config --quiet` | 0 cả ba | Chạy riêng cho `docker-compose.yml`, `docker-compose.test.yml` và `docker-compose.prod.yml`. |
| `docker compose --env-file .env.example -p transio-phase28-review -f docker-compose.prod.yml build backend web` | 0 | Build Dockerfile Java 21 và frontend Nginx từ workspace hiện tại; lần đầu và lần sau sửa đều thành công. |
| Production simulation trước sửa | 0 cho smoke quan sát | Health API/Actuator đều 200. Swagger/OpenAPI trả 200 `text/html` từ SPA fallback, xác nhận lỗi routing. |
| Production simulation trong lúc sửa | 1 / 1 / 1 | Lượt đầu xử lý sai body Actuator có MIME vendor trong PowerShell. Lượt sau đã đạt Auth, Swagger và upload/download/delete qua Nginx, rồi timeout 14 giây ở Actuator khi Redis dừng. Sau khi đặt Redis timeout, một lượt startup JVM vượt cửa sổ chờ 50 vòng; lượt cuối tăng cửa sổ chờ. |
| `docker compose --env-file .env.example -p transio-phase28-review -f docker-compose.prod.yml up -d --no-build --force-recreate --wait --wait-timeout 180` và HTTP smoke, sau đó `stop` | 0 | Chạy tuần tự prod rồi staging. Cả hai profile qua health và bảo vệ tài liệu. Prod kiểm Auth, Storage và lỗi Redis thật. Không còn container dự án đang chạy; hai volume được giữ lại. |

### Môi trường và phạm vi

- Testcontainers dùng PostgreSQL 16 và MinIO ghim `transio-minio:2025-10-15`; các đường runtime cần Redis dùng `redis:7-alpine`. Dữ liệu thử cô lập; kiểm thử Redis mất kết nối không cần truy cập dữ liệu dev. Fault injection mô phỏng lỗi quota DB và lỗi MinIO/DB giữa nhiều bước, theo các ca kiểm thử được đặt tên.
- Backend có 42 bài tích hợp Docker gồm Auth (9), User/Admin (8), Quota (9), Storage (9), Flyway (3) và Foundation/liên module (4). 32 bài còn lại gồm Spring Modulith (1), WireMock (6) và các kiểm tra không cần Docker (25). Ca liên module xác minh 1 tài khoản đi qua profile/preferences, dispatch thành công và thất bại, quota exhaustion, file private và thu hồi JWT. Ca fail-closed xác nhận sự cố accounting trả `ACCOUNTING_UNAVAILABLE` và provider nhận 0 lần gọi.
- Production simulation dùng project `transio-phase28-review` và cổng loopback. Kiểm tra dev/test Compose ở mức cấu hình. Profile test được chạy qua Testcontainers, không chạy đồng thời thêm cả stack test Compose. Profile local đọc cấu hình và policy; lần này không chạy lại toàn stack Dev.
- Kịch bản prod sau sửa ghi nhận health API/Actuator 200, Swagger/OpenAPI 401 khi không có token và 403 với USER, Actuator env 404. USER đăng ký/đăng nhập, không đọc Admin me (403), upload 201, tải đúng byte 200, tải không có token 401, xóa 204. Khi dừng Redis, usage vẫn 200 và Actuator trả 503 sau **2,06 giây**; khi Redis trở lại, Actuator về 200.
- Kịch bản staging local ghi nhận hai health 200, profile/me và ba đường dẫn Swagger/OpenAPI trả 401 khi không có token, Actuator env trả 404. Nginx có thể báo 502 trong lúc upstream khởi động; smoke đợi Actuator báo UP trước khi xác minh. Kết quả staging này chạy trong Compose local.
- Workflow GitHub đã đọc đủ backend, frontend, desktop CI và NSIS release. Backend CI build ảnh MinIO rồi chạy Gradle và validate Compose. Frontend/desktop CI dùng npm ci/test/build; workflow tag/manual tạo artifact installer unsigned với publish never. Endpoint Actions trên GitHub không cung cấp kết quả truy cập được. Hosted CI **chưa xác minh**, và mọi kết quả trong bảng là local.
- Loopback Windows với tone tổng hợp đã đạt ở Phase 2.7 có consent riêng. Phase 2.8 không chạy lại loopback thật. Không chạy mic vật lý, Google Meet, Teams, Zoom, Discord, Chrome/Edge ngoài Electron, WSS hay data audio riêng tư. [Bằng chứng Phase 2.7](../architecture/AUDIO_CAPTURE_FEASIBILITY.md)
- Llama.cpp mới xác minh bằng WireMock, chưa thử model thật. STT và OCR có hợp đồng và fixture; không có external provider thật. Liệt kê Boot JAR xác nhận không có `MockTranslationProvider`, `CoreReviewProvider` hoặc `TestQuota`. No-provider mặc định, chưa kích hoạt dịch vụ tính phí.
- Những chính sách chưa duyệt vẫn được giữ ở backlog tương ứng. Bài test hiện có chứng minh luồng Core, chưa đo tải dài hạn hoặc bảo đảm sẵn sàng production.

## API inventory

Các path sau có tiền tố `/api/v1` trừ Actuator và Swagger.

| Nhóm | Method và path |
| --- | --- |
| Health và docs | GET `/health`, GET `/actuator/health`; GET `/v3/api-docs` và Swagger UI chỉ local/test |
| Auth | POST `/auth/register`, `/auth/login`, `/auth/refresh`, `/auth/logout`; GET `/auth/me` |
| User | GET/PATCH `/users/me`; GET/PUT `/users/me/preferences` |
| Quota | GET `/users/me/usage`; provider/budget API Java nội bộ |
| Private Storage | POST `/files`; GET `/files/{id}`, `/files/{id}/content`; DELETE `/files/{id}` |
| Owner Admin | GET `/admin/me`; PATCH `/admin/users/{id}/status` |
| AI | API Java `AiGateway.translate/transcribe/extract`; không cấp REST inference |

## Migration inventory

| Flyway | Dữ liệu |
| --- | --- |
| `V1__foundation.sql` | Bảng foundation và dòng kiểm tra nền |
| `V2__identity_auth_audit.sql` | User, Auth, Audit; account, settings, session, bcrypt credential và refresh hash |
| `V3__quota_and_budget.sql` | Windows, reservation, reservation items và usage ledger |
| `V4__storage_objects.sql` | File metadata, owner, object key, checksum, trạng thái và index dọn |

Các hash V1–V4 khớp bản trước review. Phase 2.8 không thêm migration. Mã Flyway xác minh DB rỗng, từ V1 và từ V3, giữ dòng foundation, kiểm các index và kiểu timestamp, rồi `validate` và chạy lại không có migration mới. [Flyway validate](https://documentation.red-gate.com/flyway/reference/commands/validate)

## Sẵn sàng và việc tiếp theo

- Phase 3 có thể dùng auth, user, usage và Storage API sau phê duyệt. Giữ quy ước ownership, transaction và migration incremental; ghi yêu cầu glossary/TM chưa chốt trước khi bổ sung schema.
- Trước mở cho người dùng thật, ưu tiên rate limit auth/upload, audit lifecycle, retention/backup, xác minh provider thật kèm quota/cost và TLS. Trước Live, chạy ma trận thiết bị Windows với consent và chuẩn hóa hợp đồng 16kHz qua WSS xác thực.
