# Kế hoạch Flyway tăng dần

**V1–V4 đã có trong repository.** Các phiên bản tương lai là đề xuất và cần xác nhận thứ tự theo mốc tính năng.

## Điểm bắt đầu

- `backend/src/main/resources/db/migration/V1__foundation.sql` tạo `transio_foundation(id integer PRIMARY KEY, created_at timestamptz NOT NULL DEFAULT now())` và chèn `id=1`. SHA-256 file lúc đọc là `69D295A22354A055743956EFA56B8C6BF14C76414707A3A1B19F9A1FFB4FEB7D`. Đây là hash kiểm tra file, khác checksum của Flyway.
- Giữ nguyên tên, nội dung, phiên bản và bản ghi `flyway_schema_history` hiện có. Duy trì vị trí lịch sử Flyway khi bổ sung các schema. Viết tên bảng mới với schema tường minh để tránh đổi default schema hoặc search path làm Flyway nhìn sang bảng lịch sử khác.
- Phase 1 có Flyway core, hỗ trợ PostgreSQL ở runtime và Testcontainers. `build.gradle` chưa có Gradle Flyway plugin. Dùng Flyway API trong kiểm thử hoặc pipeline khởi động được kiểm soát. [Flyway validate](https://documentation.red-gate.com/flyway/reference/commands/validate)

| Phiên bản dự kiến | Phạm vi và thứ tự | Điều kiện trước khi viết |
| --- | --- | --- |
| `V2__identity_auth_audit.sql` | Đã triển khai tại Phase 2.2. Tạo `usr`, `auth`, `audit`; account/settings trước credential/session/token. PK/FK, email duy nhất, một OWNER, một hậu nhiệm và một token chưa dùng mỗi phiên. | Owner được cấp từ cấu hình backend. Migration không seed password/token/secret. `audit.events` là nền cho luồng audit sau. |
| `V3__quota_and_budget.sql` | Đã triển khai Phase 2.5. Tạo quota window, reservation, reservation items và usage ledger. Policy đọc từ cấu hình và provider dùng định danh runtime. | Storage/AI persistence từ kế hoạch gộp cũ vẫn thuộc mốc riêng. Cần đánh số lại migration tương lai trước khi thêm các FK phụ thuộc. |
| `V4__storage_objects.sql` | Đã triển khai Phase 2.6. Thêm metadata private, ownership và index dọn file. | PostgreSQL 16 lưu metadata; MinIO giữ byte. Q1 áp dụng cho local/simulation. |
| `V5__glossary_and_memory.sql` | Tạo glossary → revision → term, rồi TM; FK theo owner và unique scope có `NULLS NOT DISTINCT`. | Duyệt Q5/Q7 về retention snapshot, chuẩn hóa thuật ngữ, version model/prompt và invalidation. |
| `V6__document_cat.sql` | Tạo job → segment → attempt → export và index queue, lease, lịch sử, purge; FK Storage và Glossary. Chưa có `source_meeting_id`. | Duyệt Q2/Q4/Q7 và giới hạn file/retry, kiểm chứng adapter export theo loại file đã duyệt. |
| `V7__live_meeting_and_cat_link.sql` | Tạo session → stream → final lines. Thêm cột nullable `document.jobs.source_meeting_id`, FK ghép và index; mở điều kiện origin TRANSCRIPT khi tính năng bật. | Duyệt Q4/Q5, định dạng chuyển transcript, TTL bộ đệm và chính sách xóa liên đới. |

## Kỷ luật triển khai sau phê duyệt

1. Chạy trên PostgreSQL 16 trống và DB do chính V1 tạo. Với DB V1, xác minh dòng foundation và lịch sử, rồi migrate đúng thứ tự và validate. Chạy migrate lần nữa và kiểm tra số migration mới bằng 0. Dùng đường chạy migration có kiểm soát trước rollout ứng dụng.
2. Mỗi version ưu tiên DDL giao dịch. Với bảng đã có dữ liệu, dùng expand → backfill theo batch có thể tiếp tục → validate → siết constraint → dọn khi mọi bản ứng dụng cũ đã rời hệ thống. Nếu cần `CREATE INDEX CONCURRENTLY`, tách migration không nằm trong transaction và kiểm tra index invalid sau lỗi. Dùng khi kích thước/khóa thực tế cần.
3. Xác minh DDL và JPA schema validation bằng Testcontainers. Fixture hai user phải cho thấy FK ghép chặn sai owner. Kiểm tra unique email/token, duplicate line, debit idempotency, version sửa cũ, duplicate export và giữ chỗ đồng thời. Thêm bài restart/lease/fencing (TC-04), pause/reconnect (TC-07), audit Admin (TC-08) và xóa blob retry (TC-05).
4. Thử backup/restore PostgreSQL cùng object store trên môi trường local tách biệt trước khi có dữ liệu thật. Với migration lỗi, rollback transaction nếu khả dụng và xử lý nguyên nhân. Khi đã commit, ưu tiên migration sửa tiến về trước hoặc restore từ bản sao đã xác minh theo runbook. Không dùng `repair`, `baseline`, `clean` hay sửa checksum để che lệch lịch sử. Sau restore kiểm tra lại tombstone/xóa trước khi phục vụ download.

## Tiêu chí chấp nhận Phase 2.1

ERD, từ điển, owner và nhóm migration thống nhất tên bảng, FK, trạng thái và điểm chờ duyệt. Kiểm thử DDL/ứng dụng, benchmark và chạy migration thuộc bước sau khi có phê duyệt. [Thiết kế và các quyết định Q1–Q7](DATABASE_DESIGN.md)
