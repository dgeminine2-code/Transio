# Bài 02 — Database Design và Domain Modeling cho Transio

## Từ yêu cầu đến ràng buộc

Chọn một luồng rồi viết bất biến trước khi đặt tên bảng. Ví dụ, BR-02 và TC-04 yêu cầu một segment thành công chỉ trừ quota một lần dù worker restart. `document.segments` giữ kết quả, `quota.usage_logs.effect_key` là unique key ổn định theo segment, và hai lần ghi dùng chung transaction. `attempt_no` tăng qua retry để quan sát lỗi; đưa `attempt_no` vào charge key sẽ phá bất biến.

Tiếp theo, xác định aggregate có quyền quyết định chuyển trạng thái. Document quyết định một job đã hoàn thành hay bị hủy; Storage quyết định object đã sẵn sàng hay cần xóa; Quota quyết định lượng có thể giữ. FK kiểm chứng các ID liên kết. Public API đặt đúng quyền ghi và truyền kết quả qua module.

Cuối cùng, vẽ cardinality từ các trường hợp thực tế. Job khi mới tạo có 0 segment; job COMPLETED có ít nhất một segment và tất cả segment đã có bản dịch. Biểu đồ mô tả cấu trúc, còn ràng buộc theo trạng thái thuộc transaction của Document.

## Các bước trình bày khi bảo vệ

1. Mở ERD và đi từ user → job → segment → attempt; giải thích vì sao attempt không thay đổi kết quả đã được lưu.
2. Vẽ hai worker cùng claim queue, rồi cho một worker hết lease. Chỉ ra bước tăng `claim_epoch` và vì sao worker cũ không được commit kết quả.
3. Mô phỏng user A thử dùng UUID object hoặc glossary của user B. Chỉ vị trí chặn ở API và vị trí composite FK chặn ghi nhầm.
4. Cho ví dụ một phiên meeting reconnect. Phân biệt partial trong bộ đệm, final có ID ổn định, debit audio và quyết định lưu transcript sau khi kết thúc.

## Câu hỏi và câu trả lời gợi ý

| Câu hỏi | Trả lời gợi ý |
| --- | --- |
| Vì sao chọn một database với nhiều schema? | Job/checkpoint, quota và audit cần transaction ACID chung. Schema làm rõ chủ sở hữu, còn API module và test Modulith giữ ranh giới Java. FK liên schema khiến migration và purge cần phối hợp. |
| PK UUID có giúp phân quyền không? | UUID hỗ trợ định danh ổn định giữa service và client. Query vẫn cần `user_id` lấy từ principal. FK ghép ngăn một job của A tham chiếu object của B dù request vượt qua validation. |
| Vì sao không thêm index cho mọi cột? | Index làm tốn ghi và dung lượng. Mô hình ưu tiên `(user_id,status,created_at,id)` cho lịch sử, `(available_at,id)` cho queue và chỉ mục FK dùng để purge. Chốt theo `EXPLAIN` với dữ liệu sát thực tế. |
| `timestamptz` có giữ timezone ban đầu không? | PostgreSQL lưu thời điểm tuyệt đối và hiển thị theo timezone session. Backend dùng UTC và Java `Instant`; timezone gốc chỉ cần cột riêng nếu có yêu cầu nghiệp vụ. |
| Hai request cùng giữ quota thì xử lý thế nào? | Khóa hàng window theo thứ tự ổn định, kiểm tra `used + held + requested <= limit`, rồi ghi reservation và cập nhật counter trong cùng transaction. Trùng operation key thì tra lại kết quả hoặc trả xung đột nếu tham số khác. |
| `SKIP LOCKED` có đủ để chống ghi trùng không? | Nó phân phối claim trong transaction ngắn. Sau khi commit cần lease để phát hiện worker chết, epoch để loại worker cũ và unique effect key để checkpoint/quota có thể retry. |
| Transaction có bảo đảm tính phí đúng một lần ở provider không? | Unique key chỉ bảo đảm một debit logic trong DB. Provider là hệ thống ngoài, có thể nhận yêu cầu rồi mất phản hồi; dùng idempotency upstream nếu có, giữ reservation để đối soát khi kết quả chưa rõ. |
| Tại sao chọn hai loại version trên job và segment? | Version segment phát hiện hai người sửa cùng bản ghi. `content_version` của job đổi khi nội dung CAT đổi và định danh snapshot export qua nhiều segment. Một lần export phải đọc cùng một snapshot. |
| Thay đổi glossary ảnh hưởng job cũ thế nào? | Job ghim revision đã chọn để retry tái lập cùng thuật ngữ. Revision mới có cache key mới. Chi phí là lưu thêm snapshot và cần chính sách purge rõ ràng. |
| Redis mất dữ liệu thì còn gì? | PostgreSQL giữ job, quota, audit và transcript đã lưu. Cache có thể tạo lại. Bộ đệm live chưa lưu có thể mất; UI cần thông báo rõ khi snapshot đã hết hạn hoặc không còn. |
| Tại sao PostgreSQL chỉ lưu metadata file? | Storage có vòng đời upload/download/xóa riêng. PostgreSQL giữ owner, checksum, trạng thái và object key. Ghi blob và DB không cùng transaction nên cần bước xác minh, idempotency và reconciliation. |
| Xóa một phiên đã chuyển sang CAT ảnh hưởng tài liệu ra sao? | Line thuộc session và được dọn theo chính sách đã duyệt. CAT là bản sao riêng với liên kết nguồn tùy chọn. Có thu hồi cả bản sao hay không là quyết định Q5, cần thống nhất trước khi triển khai. |
| Vì sao không sửa migration V1? | Flyway đối chiếu checksum với lịch sử đã áp dụng. Thay đổi schema qua migration mới và thử cả đường nâng cấp từ V1 lẫn cài mới. |
| Có cần pgvector hoặc dịch vụ riêng cho TM ngay không? | Yêu cầu hiện tại là tra bản xác nhận đúng owner, ngôn ngữ, glossary và ngữ cảnh. Index btree theo khóa chính xác đáp ứng mô hình này. Nếu yêu cầu fuzzy search được duyệt và có benchmark, mới đánh giá thêm phương án. |

## Bài tập kiểm chứng thiết kế

- Mô phỏng 500 segment, 490 thành công, worker chết, rồi retry 10 lỗi. Ghi số lượt gọi, số segment thành công và số debit mong đợi.
- Liệt kê thứ tự khóa khi đổi hạn mức đồng thời với reserve. Giải thích tác động khi giảm trần xuống thấp hơn phần đã dùng.
- Viết ma trận quyền cho user A, user B và OWNER khi truy cập tài liệu, transcript, file export và metadata vận hành.
- Mô phỏng xóa job khi export đang ghi MinIO. Xác định điều kiện publish object, cách chặn download và cách thu gom blob mồ côi.

[Thiết kế](../database/DATABASE_DESIGN.md) · [ERD](../database/ERD.md) · [Từ điển](../database/DATA_DICTIONARY.md) · [Kế hoạch migration](../database/MIGRATION_PLAN.md)
