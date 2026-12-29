# Quyền sở hữu dữ liệu theo module

Mỗi module ghi các bảng do mình sở hữu. Module khác dùng public API hoặc event của module đó. FK liên schema bảo đảm toàn vẹn trong database chung. Repository và JPA entity nằm sau package API công khai. `common` và `config` hỗ trợ kỹ thuật và không sở hữu bảng nghiệp vụ.

| Module Java | Schema / quyền ghi | Trách nhiệm công khai đề xuất |
| --- | --- | --- |
| `user` | `usr.accounts`, `usr.settings` | Đăng ký account, tra trạng thái cho Auth, cập nhật preferences, khóa/mở khóa account và cung cấp metadata quản trị. |
| `auth` | `auth.credentials`, `auth.sessions`, `auth.refresh_tokens` | Xác thực password, phát/rotate token, thu hồi phiên và xác minh principal. Auth gọi User để lấy khóa hàng account khi thực hiện giao dịch xác thực và kiểm tra trạng thái. Kiểm tra trạng thái khiến lệnh khóa account có hiệu lực cả trước khi cleanup phiên. |
| `translation` | Không có bảng riêng | Chuẩn hóa yêu cầu/ngôn ngữ, áp dụng glossary và TM khi luồng sử dụng, tra cache, điều phối nhận diện/dịch văn bản và kết quả provider. |
| `document` | `document.jobs`, `segments`, `attempts`, `exports` | Tạo job, claim/retry/cancel, editor, xuất, xóa file và lịch sử job. Lưu checkpoint nội bộ, gọi Quota cùng transaction và Storage qua API. Nhập transcript đã lưu qua API Live từ V6. |
| `live` | `live.sessions`, `streams`, `lines` | Kiểm tra owner WS/session/stream, pause/reconnect/end, lưu transcript theo lựa chọn. Cung cấp snapshot song ngữ cho Document và metadata cho Admin. |
| `glossary` | `glossary.glossaries`, `revisions`, `terms` | CRUD, tạo revision bất biến, cấp snapshot cho job/stream, công bố thay đổi để vô hiệu cache. |
| `memory` | `memory.entries` | Tra TM theo scope, xem/sửa/xóa/xác nhận và upsert từ CAT. Event thay đổi chứa định danh hoặc revision dùng cho cache. |
| `ai` | `ai.providers` | Capability routing, loại provider, tham chiếu bí mật, health runtime và điều phối lần gọi. Gọi Quota để giữ/chốt chi phí, đọc credential từ cấu hình backend. |
| `quota` | `quota.policies`, `windows`, `reservations`, `usage_logs` | Dự tính/duyệt, reserve/consume/release, đối soát chi phí và báo cáo kỳ. Attribution nhận scalar ID đã xác thực. |
| `storage` | `storage.objects` | Cấp object private, kiểm tra metadata/owner/trạng thái, stream byte và dọn staging/blob. Module nghiệp vụ kiểm tra quyền tài nguyên trước khi gọi Storage. |
| `admin` | Không có bảng riêng | Kiểm tra quyền OWNER, gọi public API của module sở hữu, ghi Audit và tổng hợp DTO metadata đã lọc. |
| `audit` | `audit.events` | Append audit metadata, đọc theo quyền quản trị và dọn theo chính sách đã duyệt. |

Tên rút gọn dùng schema của tên đầy đủ đầu tiên trong cùng dòng. Projection Admin có mã lỗi và số lần retry khi cần, loại bỏ text, filename riêng tư, object key, prompt và thông tin người nói. Ledger gắn provider ID bằng FK vật lý để đối soát. Quota không phụ thuộc Java vào AI.

## Hướng phụ thuộc Java đề xuất

| Module gọi | Module được gọi |
| --- | --- |
| `admin` | `auth`, `user`, `document`, `live`, `quota`, `ai`, `audit` |
| `auth` | `user` |
| `document` | `translation`, `glossary`, `memory`, `quota`, `storage`, `live` (từ V6) |
| `live` | `translation`, `glossary`, `ai`, `quota` |
| `translation` | `glossary`, `memory`, `ai`, `quota` |
| `ai` | `quota` |
| `user`, `glossary`, `memory`, `quota`, `storage`, `audit` | Không gọi ngược module phía trên trong luồng ghi. |

Luồng khóa account là lệnh Admin phối hợp User và Auth trong một transaction. Luồng chuyển transcript bắt đầu ở Document, gọi Live để lấy bản chụp riêng tư thuộc owner, rồi tạo bản CAT. Live không cập nhật ID CAT theo chiều ngược lại. Việc xóa liên đới cần thao tác nghiệp vụ có quyền ở điểm điều phối đã duyệt; FK hỗ trợ dọn an toàn, không dùng trigger ghi xuyên schema.

Phase 2.3 triển khai `AdminUserStatusController → UserManagement` cho lệnh khóa/mở khóa. User phát sự kiện đồng bộ `AccountLocked`; Auth nhận sự kiện và thu hồi phiên bằng repository của mình. Phụ thuộc ở mốc này là Admin → User và Auth → User. Hồ sơ và preferences dùng `/users/me` và API nội bộ `findPreferences`. Những module đưa ra trong thiết kế tổng thể vẫn được triển khai ở mốc tương ứng.

`ApplicationModules.verify()` hiện dùng quy tắc của Phase 1. Khi triển khai, khai báo named interfaces/allowed dependencies phù hợp với hướng trên và kiểm thử truy cập package nội bộ. Quyền DDL chỉ cấp cho vai trò migration khi vận hành thực tế. Runtime dùng chung một DB; kiểm tra owner tại query/service là bắt buộc. Nếu bổ sung RLS sau, cần kiểm thử thiết lập tenant trên connection pool và đường Admin/worker riêng.
