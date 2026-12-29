# Module Storage và MinIO

## Phạm vi đã duyệt

SRS Web MVP mô tả filesystem cục bộ. Đặc tả V1, quyết định Phase 1 và yêu cầu Phase 2.6 chọn MinIO S3-compatible chạy cục bộ. Phase 2.6 dùng MinIO làm nơi lưu byte, PostgreSQL 16 làm nơi lưu metadata và Windows/Linux temp làm vùng staging ngắn hạn của request. Cách này giải quyết Q1 cho local và production simulation. Định dạng đầu vào ảnh OCR vẫn thuộc Q2. OCR có thể dùng API nội bộ để đọc nguồn đã được phép khi giai đoạn xử lý tài liệu bắt đầu. Storage chỉ nhận DOCX, SRT, TXT trong giai đoạn này, gồm cả export. [Thiết kế CSDL](../database/DATABASE_DESIGN.md)

## API và quyền truy cập

- JWT Bearer phải còn hiệu lực và tài khoản phải hoạt động. `AuthSecurity` giới hạn method/route. `StorageController` lấy ID chủ sở hữu từ principal và `StorageRepository` ràng buộc UUID file với ID đó trong SQL. UUID file của người khác trả 404. Role Admin dùng API này cũng chịu cùng điều kiện.
- Bucket mặc định `transio-documents` được tạo private. Giữ policy không cấp anonymous access cho bucket đã cấp sẵn, chặn truy cập MinIO từ client khi chạy simulation và cấp credential MinIO từ môi trường backend. [Cấu hình local](../../README.md)
- Download đi qua backend và kiểm tra quyền lại cho mỗi request. Client nhận payload attachment với `nosniff` và `no-store`. Response metadata gồm filename, loại nội dung, kích thước, checksum và thời điểm UTC. Client không nhận bucket, key hay URL MinIO. Download đã bắt đầu có thể tiếp tục đến khi stream đóng.
- Presigned URL là bearer link có thời hạn. Nó buộc client truy cập được hostname của MinIO và vẫn dùng được đến khi hết hạn hoặc object mất đi. Proxy hiện tại giữ MinIO trong mạng Compose, hỗ trợ localhost và dùng quyền JWT hiện hành. Có thể xem xét signed URL khi có yêu cầu phân tải hoặc CDN đã duyệt. [S3 presigned URLs](https://docs.aws.amazon.com/AmazonS3/latest/userguide/using-presigned-url.html)
- `StorageService` là public API nội bộ cho Document/Translation/OCR/export. Gọi `upload(owner, SOURCE|EXPORT, filename, stream)`, `metadata`, `exists` hoặc `download`, đóng stream ở caller. Module nghiệp vụ chịu trách nhiệm kiểm tra quyền tài nguyên cha. Ghi FK ghép `(object_id, user_id)` và gọi `retain` trong cùng giao dịch khi gắn file. Gọi `retire` trong giao dịch tháo liên kết cuối cùng để lên lịch xóa. Phase này chưa có bảng job, OCR hay export. [StorageService.java](../../backend/src/main/java/com/transio/storage/StorageService.java)

## Định dạng, giới hạn và cấu hình

| Mục | Giá trị |
| --- | --- |
| Kích thước mặc định | 20.000.000 byte/file. Cấu hình chấp nhận 1–100.000.000 byte. Request multipart được thêm 65.536 byte cho phần bao. Nginx simulation chặn riêng route upload ở 100.065.536 byte. |
| Filename | Unicode NFC, tối đa 180 ký tự, có extension. Cấm separator/thư mục, ký tự điều khiển hoặc đảo hướng, tên thiết bị Windows và dấu chấm cuối. UUID tạo ở server làm key. |
| DOCX | ZIP có CRC và các XML chính của Word, tối đa 2.048 entry và tổng 64 MiB giải nén. Từ chối tên entry không an toàn, entry trùng, `vbaProject.bin`, DTD và external entity trong XML đã kiểm tra. XML kiểm tra tập trung vào hai phần nhận diện gói. |
| SRT | UTF-8, cue có số, mốc `HH:MM:SS,mmm --> HH:MM:SS,mmm`, thời điểm bắt đầu nhỏ hơn kết thúc và có nội dung. |
| TXT | UTF-8 nghiêm ngặt, từ chối byte sai encoding và ký tự điều khiển ngoài tab/xuống dòng. Cả ba định dạng phải có byte nội dung. |
| Tùy chọn | `STORAGE_BUCKET`, `STORAGE_MAX_BYTES`, `STORAGE_RETENTION` (24h), `STORAGE_PENDING_TTL` (15m, tối thiểu 1m), `STORAGE_RETRY_DELAY` (PT1M), `STORAGE_ORPHAN_SCAN_CRON` (03:00 UTC mỗi ngày). |

MIME do client khai báo chỉ là thông tin giao thức. `UploadInspector` đọc stream có giới hạn, tính SHA-256 trong khi ghi staging, rồi kiểm tra định dạng theo allowlist. Checksum đại diện cho byte đã kiểm tra. S3 ETag có thể mang nghĩa khác khi SDK dùng multipart. Servlet multipart chia HTTP request thành các phần, MinIO SDK có thể chia object thành nhiều part S3 độc lập. Vùng staging cần đủ đĩa cho upload song song và quyền hệ điều hành hạn chế. [UploadInspector.java](../../backend/src/main/java/com/transio/storage/UploadInspector.java) · [OWASP File Upload](https://cheatsheetseries.owasp.org/cheatsheets/File_Upload_Cheat_Sheet.html)

Pha này kiểm tra định dạng và giới hạn tài nguyên. Chưa có scanner malware, sandbox parser, giới hạn dung lượng tổng theo người dùng hoặc xác minh SHA-256 lại khi download. Trình phân tích Phase 4 cần áp dụng giới hạn riêng, đối xử dữ liệu như input không tin cậy, không theo external relationship, không mở tài liệu bằng Office trên backend và không dùng nội dung để quyết định quyền. Không có đường lưu raw audio. 

## Trạng thái, giao dịch và phục hồi

1. Kiểm tra file trước khi ghi row `PENDING`, rồi upload vào `transio-files/v1/{uuid}`. Transaction PostgreSQL được tách khỏi thao tác MinIO. Sau khi ghi, đọc metadata S3 để đối chiếu kích thước và MIME rồi cập nhật có điều kiện sang `READY` và bắt đầu TTL. Byte file chỉ nằm trong MinIO sau khi staging được dọn.
2. Khi upload lỗi, chuyển có điều kiện từ `PENDING` sang `DELETE_PENDING`, xóa object và xác nhận `DELETED`. Nếu DB chưa truy cập được hoặc request bị ngắt, bộ dọn xử lý row khi TTL hết. Nếu lệnh READY đã commit nhưng client không nhận phản hồi, row có thể còn READY đến TTL và cơ chế bù giữ nguyên object. Upload lại tạo UUID mới. 
3. DELETE chuyển row sang `DELETE_PENDING` trước khi gọi MinIO. Chỉ đánh dấu `DELETED` cùng `deleted_at` sau khi blob đã được xóa hoặc không tồn tại. Xóa lại trả 204 cho tombstone của chính chủ. Lỗi ở bước dọn trả 202 và giữ file ẩn. `retain` và xóa đụng cùng hàng nên chỉ một chuyển trạng thái phù hợp thắng. Dọn theo batch 50, dùng khóa hàng `SKIP LOCKED` và retry theo thời điểm. [StorageRepository.java](../../backend/src/main/java/com/transio/storage/StorageRepository.java)
4. `StorageMaintenance` báo số lượng object không được theo dõi dưới prefix riêng, tối đa 100 phát hiện mỗi lượt. Chế độ báo cáo giữ nguyên object chưa xác định. Một upload xong sau timeout hoặc một bản restore lệch thời điểm có thể sinh orphan. [StorageMaintenance.java](../../backend/src/main/java/com/transio/storage/StorageMaintenance.java)

Khi có cảnh báo, kiểm tra health MinIO/PostgreSQL và số row PENDING hết hạn hoặc DELETE_PENDING. Giữ nguyên bucket và volume, phục hồi kết nối và để job retry. Nếu kiểm kê thấy orphan, so khớp bucket/key với metadata và backup trước khi phê duyệt xử lý từng object. Khi READY thiếu blob, khôi phục blob tương ứng từ backup đã xác minh hoặc xử lý bản ghi qua quy trình nghiệp vụ. Sao lưu cần phối hợp mốc PostgreSQL/MinIO. Tombstone và metadata còn giữ để hỗ trợ retry và điều tra. Quy tắc purge cuối cùng gắn với chính sách tài khoản chưa duyệt. Khi tiến trình bị dừng đột ngột, quản trị đĩa temp theo quyền hệ điều hành và chỉ dọn file staging cũ sau khi chắc chắn tiến trình không còn dùng chúng. Kiểm kê object hoàn chỉnh không liệt kê multipart upload chưa hoàn tất; theo dõi và cấu hình lifecycle của bucket riêng nếu vận hành cần.
