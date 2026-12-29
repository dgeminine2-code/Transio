# Review bảo mật Core Backend — Phase 2.8

## Kiểm soát đã xác minh

| Vùng | Kiểm soát và bằng chứng |
| --- | --- |
| Identity và secret | BCrypt cost 12, chính sách tối đa 72 byte UTF-8, dummy bcrypt khi sai email/mật khẩu. JWT HS256 với khóa Base64 đưa qua môi trường và kiểm tra chữ ký, issuer, audience, thời hạn, loại token. Refresh dùng 32 byte ngẫu nhiên, chỉ hash SHA-256 trong DB. Token và các response thông tin phiên dùng `no-store`; test không cần secret thật. |
| Refresh và role | Refresh giữ khóa account → session và tạo một hậu nhiệm. Replay thu hồi phiên, cả access token cũ bị chặn ở request tiếp theo. DB chỉ cho một OWNER, API ánh xạ thành ADMIN, đăng ký chỉ tạo USER. Admin lock không cho khóa owner; khóa user thu hồi phiên transactionally. |
| Browser và CSRF | React đi cùng origin qua Vite hoặc Nginx. Không cấp CORS; test preflight origin ngoài bị từ chối và không có ACAO. API auth public nhận JSON. Cookie thử không xác thực được; login không cấp cookie. Bearer do client đính header, nên CSRF filter tắt cho hợp đồng này. Nếu thêm cookie auth hoặc origin mới, phải cập nhật thiết kế/test trước khi gọi là an toàn. [Spring Security CORS](https://docs.spring.io/spring-security/reference/servlet/integrations/cors.html) |
| Quyền và dữ liệu | Thao tác profile/preferences lấy từ principal, DTO từ chối trường ngoài whitelist. Storage kiểm tra chủ ở DB, bucket MinIO private được xác minh qua GET ẩn danh trả 403, ID do server sinh và không trả object key hoặc credential cho client. S3 stream tải có attachment và nosniff. |
| AI/Quota | Adapter llama.cpp mặc định tắt, backend chỉ nhận URL loopback cho adapter này. Fixture nằm ở test source, thao tác qua Java API. Timeout/retry giới hạn, chỉ replay lỗi transient khi adapter an toàn và non-billable. Quota từ chối trước dispatch khi hỏng kế toán, thiếu giá, vượt cap hoặc chưa bật paid. Lỗi ngoài được chuẩn hóa; không lưu raw prompt trong ledger. |
| Electron | Context isolation và sandbox bật, Node integration tắt, từ chối điều hướng và quyền mặc định. Production preload chỉ có health IPC. Lab có gesture và consent trước grant, kiểm tra sender/frame/origin, camera bị chặn; output test chỉ có số đo, raw PCM ở RAM. |
| Profile và hạ tầng | Swagger chỉ được cấp cho local/test trong filter chain, profile staging/prod tắt Springdoc. Nginx chuyển các đường dẫn tài liệu sang backend để giữ status. Actuator chỉ public health, ẩn chi tiết mặc định; Nginx đóng các route Actuator khác. Ports simulation chỉ ra loopback. |

## Phát hiện và sửa

| Mức | Phát hiện | Xử lý trong Phase 2.8 |
| --- | --- | --- |
| Trung bình — tính sẵn sàng quota | Khi hai báo cáo chứa input/output token riêng nhau, ledger có đủ bằng chứng sau merge, còn số dư tiếp tục bị giữ ở RECONCILE. Bài tái hiện PostgreSQL trước sửa nhận RECONCILE khi kỳ vọng CLOSED. | Quyết toán đọc số token đã ghi khi giữ khóa reservation, rồi dùng cả hai bằng chứng để cập nhật counter. Bài kiểm thử kiểm tra closed, usage và không còn hold. |
| Thấp — sai tín hiệu kiểm tra profile | Swagger/OpenAPI qua Nginx trả HTTP 200 với HTML SPA. Kết quả dễ bị đọc thành tài liệu đang bật; HTML đo được là SPA. | Proxy đúng namespace Swagger/OpenAPI tới Spring Security/Springdoc. Giới hạn namespace Actuator ở edge. |
| Trung bình — thời gian chờ khi Redis gián đoạn | Khi dừng Redis trong simulation, client chờ Actuator hơn 14 giây và hết hạn. | Đặt timeout kết nối và lệnh Redis mặc định 2 giây. Sau sửa, Actuator trả 503 trong 2,06 giây, usage vẫn 200 và health phục hồi 200 khi Redis trở lại. [Spring Boot Redis properties](https://docs.spring.io/spring-boot/appendix/application-properties/index.html) |

## Giới hạn bảo mật còn lại

- Rate limit đăng ký/login/refresh và chống lạm dụng tổng dung lượng upload chưa triển khai. Access JWT dùng một khóa ký hiện hành; quy trình luân chuyển khóa và quản lý phiên hết hạn cần chốt trước vận hành người dùng thật.
- Audit mới có schema. Không có audit nghiệp vụ hoàn chỉnh cho thao tác quản trị hoặc đối soát hóa đơn. PostgreSQL Outage trước dispatch được mô phỏng; giới hạn outage diễn ra ở nhiều điểm và failover thực chưa được benchmark.
- File validation là kiểm tra nội dung/định dạng và giới hạn tài nguyên; chưa có malware scanner. Bucket provision ngoài Compose phải được xác minh private và cấp quyền theo vận hành. TTL chỉ xử lý file tạm. Purge tài khoản, backup và tombstone vẫn theo Q5.
- Chi phí thực phát sinh ngoài ước tính của provider có thể vượt tiền giữ trước; hệ thống ghi nhận usage báo về và chặn các yêu cầu mới khi đã vượt trần. Không nên bật provider tính phí trước khi có quy trình reconcile, rate limit và điều kiện giá/ràng buộc request.
- HTTPS/WSS, thao tác per-app capture, thiết bị vật lý, ứng dụng họp thật, external STT/OCR và signing của Windows installer chưa được xác minh ở Phase 2.8. Hosted CI không cung cấp kết quả truy cập được cho working tree hiện tại. Không có kết luận bảo mật chuỗi cung ứng toàn diện.
