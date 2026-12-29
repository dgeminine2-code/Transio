# 02.06 — Lưu file riêng tư với MinIO

## Từ request tới object

Object storage lưu byte theo cặp **bucket và object key**. Bucket là không gian quản lý quyền và vòng đời. Object key là định danh dạng chuỗi, dấu gạch chéo tạo prefix để liệt kê. Transio sinh key từ UUID và lưu filename hiển thị ở PostgreSQL. Vì vậy hai người dùng hoặc hai lần upload có thể dùng cùng filename. [StorageService.java](../../backend/src/main/java/com/transio/storage/StorageService.java)

`StorageController` nhận HTTP multipart từ người đã xác thực. `UploadInspector` đọc có giới hạn, kiểm tra nội dung, tạo file staging và tính SHA-256. `StorageService` lưu metadata `PENDING` rồi dùng adapter `MinioObjectStore` ghi byte vào MinIO. Khi MinIO xác nhận thành công, repository đổi sang `READY`. HTTP multipart mang file từ client tới backend. S3 multipart chia phần ở chặng backend tới bucket, và SDK quản lý việc ghép part cho object. [StorageController.java](../../backend/src/main/java/com/transio/storage/StorageController.java) · [MinioObjectStore.java](../../backend/src/main/java/com/transio/storage/MinioObjectStore.java)

Checksum là dấu vân tay của byte đã đọc ở lúc upload. Metadata PostgreSQL lưu tên, MIME đã xác định bằng nội dung, kích thước, chủ sở hữu, vòng đời và checksum nhị phân; API trả SHA-256 dạng hex. ETag S3 chỉ là định danh phiên bản truyền tải trong ngữ cảnh này. Presigned URL cho người giữ URL GET tạm thời. Transio chọn stream với JWT và kiểm tra owner để bucket hoạt động trên mạng nội bộ, đồng thời dùng chung contract cho Web và Electron.

## Vì sao dùng các trạng thái trung gian

PostgreSQL commit riêng với request S3, vì vậy có thể thành công ở một bên và lỗi ở bên kia. Giữ row trước upload giúp bộ dọn biết key cần rà soát. Xóa cập nhật DB trước để chặn truy cập mới, sau đó xóa byte và xác nhận bằng tombstone. File staging hết hạn có thể chuyển sang xóa dưới khóa hàng. File gắn vào nghiệp vụ được bỏ TTL bởi `retain`. [V4__storage_objects.sql](../../backend/src/main/resources/db/migration/V4__storage_objects.sql) · [StorageRepository.java](../../backend/src/main/java/com/transio/storage/StorageRepository.java)

## Câu hỏi bảo vệ

1. **Vì sao UUID file chưa đủ để cho phép tải?** Một UUID có thể bị lộ cùng link hoặc dữ liệu khác. `StorageController` lấy owner từ Bearer principal. `StorageRepository.visible` lọc theo cả ID, owner, READY và TTL.
2. **Tên file người dùng ảnh hưởng đến key ra sao?** `StorageService` sinh prefix cố định cộng UUID. `UploadInspector.safeName` làm chuẩn Unicode và chặn tên có cú pháp đường dẫn hoặc ký tự điều khiển trước khi lưu tên hiển thị.
3. **Kiểm tra DOCX thay vì đọc extension được thực hiện ở đâu?** `UploadInspector.inspectDocx` kiểm soát giới hạn giải nén, CRC, tên entry, rồi đọc hai XML nhận diện Word bằng parser tắt DTD và external entities. Đây là kiểm tra định dạng; kiểm thử có gói hợp lệ, gói thiếu phần và XML có DTD.
4. **Nếu upload đã ghi byte nhưng PostgreSQL lỗi khi chuyển READY thì sao?** `compensate` chuyển có điều kiện row PENDING sang DELETE_PENDING trước khi xóa blob. Nếu không truy cập được DB, cleanup dùng TTL để thu hồi. Điều kiện PENDING bảo vệ một READY đã commit trước khi mất phản hồi.
5. **DELETE idempotent bằng cách nào?** Row đã xóa giữ tombstone, nên yêu cầu lặp của chính chủ trả 204. DELETE_PENDING cho phép retry xóa cùng key; S3 trả object thiếu vẫn được tính là đã xóa.
6. **Hash khác ETag thế nào?** SHA-256 được tính trực tiếp trên stream staging và lưu 32 byte trong DB. ETag do object store cấp và có thể khác digest nội dung, nhất là với multipart.
7. **Tại sao không cấp presigned URL ở mốc này?** URL là bearer link trong thời gian hiệu lực và cần một host MinIO mà máy khách truy cập được. Proxy kiểm tra quyền ở mỗi request, dùng cùng host API cho Windows local và Compose simulation.
8. **Ai xử lý orphan và giới hạn nào còn lại?** `StorageMaintenance` kiểm tra prefix của Storage rồi báo số lượng key thiếu row đang được theo dõi. Quyết định xử lý do người vận hành đối chiếu với backup. Các biên như scanner malware hoặc phục hồi multipart chưa hoàn chỉnh cần quy trình riêng. [StorageIntegrationTest.java](../../backend/src/test/java/com/transio/storage/StorageIntegrationTest.java)
