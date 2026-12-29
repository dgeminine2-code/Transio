# Review kiến trúc Core Backend — Phase 2.8

## Kết cấu đã kiểm tra

| Biên | Trách nhiệm và phụ thuộc |
| --- | --- |
| auth → user | `AuthSecurity` và `AuthenticationService` quản lý credential, JWT, phiên. Dùng `AccountDirectory` để tra/khóa account. Account lock qua event `AccountLocked`, được Auth thu hồi phiên cùng transaction. |
| admin → user | Controller owner-only gọi `UserManagement`. User sở hữu aggregate, preferences và repository. |
| ai → quota | `AiGateway` định tuyến theo capability/provider/model và giữ chỗ trước dispatch. Quota sở hữu JDBC, PostgreSQL và policy; không phụ thuộc AI, không phụ thuộc Redis để quyết định số dư. |
| storage | Giữ MinIO SDK, metadata và máy trạng thái PENDING/READY/DELETE_PENDING/DELETED. Application API nhận owner đã xác minh và hợp đồng `retain/retire` cho nghiệp vụ tương lai. |
| common/config/audit | Health và nền cấu hình. Audit có schema; workflow audit nghiệp vụ/Admin còn riêng. Translation, Document, Live, Glossary và Memory chưa có luồng sản phẩm. |

`ArchitectureTest` gọi `ApplicationModules.of(TransioApplication.class).verify()` để kiểm tra dependency, vòng lặp và truy cập internals. Các FK từ Auth/Quota/Storage tới `usr.accounts` tạo ownership ở mức schema; module không đọc repository của nhau. JPA kiểm tra mapping lúc boot; JDBC giữ SQL rõ ở các state machine có điều kiện. `timestamptz`, `Instant` và session DB UTC được dùng xuyên suốt. [Ownership](../database/MODULE_OWNERSHIP.md) · [Flyway plan](../database/MIGRATION_PLAN.md)

## Luồng request

1. React gọi cùng origin qua Vite/Nginx. Electron foundation dùng IPC health được khóa theo webContents/frame. Prototype audio dùng main/preload riêng và tách khỏi NSIS.
2. Spring Security chọn route, kiểm tra JWT rồi tra session và account hiện hành. Controller nhận principal đã xác thực, ánh xạ DTO và chuyển owner đến service. Redis/MinIO hiện diện trong health; authentication và quota dùng PostgreSQL.
3. Đăng ký ghi account, settings và bcrypt credential trong một giao dịch. Login tạo session; refresh khóa account trước session, consume token cũ rồi tạo token mới trước commit. Logout và account lock thu hồi phiên.
4. Profile dùng Bean Validation và JSON binding nghiêm ngặt. Quota usage lấy snapshot từ JDBC theo owner ở mức REPEATABLE READ.
5. AI là API Java nội bộ. Gateway reserve request, reserve từng dispatch, gọi adapter ngoài transaction, rồi ghi dữ liệu quyết toán. Khi dữ liệu chi phí thiếu, giữ phần chưa xác định ở RECONCILE.
6. Storage kiểm tra tên/định dạng và hash trong staging. Commit PENDING, ghi blob ngoài DB, tra metadata blob rồi cập nhật READY. Download kiểm tra owner/state, stream attachment qua API. DELETE ẩn file trước rồi thực hiện xóa blob, có retry nếu lỗi.

## Review thiết kế và điểm cần theo dõi

- `QuotaService` kết hợp policy, vòng đời request, quyết toán và tổng hợp. Độ phức tạp nằm ở invariant ledger và lock order; giữ SQL ở `QuotaStore`. Chỉ tách tiếp khi CAT/Live dùng chung hai nhánh và có regressions cho chúng.
- DTO profile tương tự giữa Auth và User. Hai output contract đang nhỏ và có mục đích riêng; tái sử dụng ở mức snapshot `AccountDirectory.Account`. Auth filter và MVC advice đều phát Problem Details nhưng ở hai tầng framework. Storage thêm mã lỗi nghiệp vụ.
- Các service write dùng transaction ngắn cho DB. Gateway đặt công việc JDBC lên boundedElastic và MinIO không nằm trong transaction JDBC. Recovery hiện giữ dữ liệu không rõ khi quá hạn; cần quy trình xử lý backlog và đo khóa/độ trễ trước khi vận hành tải lớn.
- Auth đọc trạng thái session và account ở mỗi request, hỗ trợ thu hồi gần thời điểm commit. Request đã qua xác thực hoặc download đang stream có thể hoàn tất. Audit hạ tầng chỉ là bảng. Rate limit và quản lý backup cần chốt trước mở cho người dùng.
- Redis có timeout kết nối và lệnh riêng, mặc định 2 giây. Actuator dùng dependency health để báo sự cố; số dư quota vẫn lấy PostgreSQL. Hai tín hiệu được kiểm tra riêng khi Redis gián đoạn.
- API được version `/api/v1`. Health, OpenAPI và việc giữ các profile cùng lớp route security được xác minh theo môi trường trong [báo cáo kiểm thử](../testing/PHASE_2_TEST_REPORT.md). Local và Compose simulation là môi trường phát triển; HTTPS/WSS thực thuộc bước triển khai được duyệt.
- Q1 đã chọn MinIO, Q3 đã chốt OWNER → ADMIN. Q2/Q4/Q5/Q6/Q7 còn các phần về ảnh OCR, desktop workspace, retention và chính sách quota thực, hoặc glossary/TM. Các quyết định chưa duyệt này không được dùng để bổ sung domain Phase 3 trong review.
