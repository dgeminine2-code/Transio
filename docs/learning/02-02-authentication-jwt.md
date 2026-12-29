# Bài 02.02 — Authentication và JWT trong Transio

## Luồng request qua Spring Security

1. `AuthSecurity.securityFilterChain` mở health, Swagger theo profile và các tuyến public register, login, refresh. Các tuyến còn lại được bảo vệ hoặc từ chối mặc định. `SessionCreationPolicy.STATELESS` giữ Spring Security khỏi dùng servlet session.
2. Resource Server đọc Bearer header và gọi `NimbusJwtDecoder`. Decoder xác minh HS256, issuer `transio`, audience `transio-api`, thời hạn, `nbf` và `token_use=access`.
3. Converter trong `AuthSecurity` lấy `sub/sid`, dùng `SessionsRepository` kiểm tra phiên thuộc đúng user, còn hạn và chưa thu hồi, rồi đọc trạng thái và role từ `AccountDirectory`. Converter tạo principal và quyền Spring từ dữ liệu hiện hành.
4. Spring Security kiểm tra authority trước khi gọi `AuthController`. `/auth/me` đọc principal đã xác thực. `/admin/me` cần `ROLE_ADMIN`. Thiếu xác thực trả 401; có phiên hợp lệ nhưng thiếu quyền trả 403.

Kiểm tra chữ ký rồi xác định user là **authentication**. Quyết định user có vào tuyến quản trị hay không là **authorization**. Quyền sở hữu tài liệu hoặc meeting cần thêm kiểm tra trên chính tài nguyên khi triển khai các module đó. [Spring Security Resource Server 6.5](https://docs.spring.io/spring-security/reference/6.5/servlet/oauth2/resource-server/jwt.html)

## Đăng ký, login và rotation

- `AuthController.register` kiểm tra DTO và `PasswordPolicy`. `AuthenticationService.register` băm password bằng bcrypt cost 12 rồi gọi `AccountDirectory.createUser`. User cấp USER, tạo settings mặc định, và transaction chung lưu cả credential. PostgreSQL chặn email trùng kể cả khi đăng ký đồng thời.
- `AuthenticationService.login` dùng thao tác so khớp bcrypt cả khi email không tồn tại, với hash giả sinh lúc khởi tạo. Sau kiểm tra mật khẩu, Auth khóa hàng account, kiểm tra ACTIVE và tạo session. `AccessTokens.issue` ký JWT ngắn hạn. Refresh ngẫu nhiên do `SecureRandom` sinh, DB lưu SHA-256.
- `AuthenticationService.refresh` tìm ID từ hash, khóa account rồi session. Sau khóa, đọc lại refresh token. Nếu chưa dùng thì cập nhật `used_at` và flush trước khi insert hậu nhiệm. Nếu đã dùng thì ghi `revoked_at` vào session. Service trả kết quả rỗng để transaction commit, sau đó controller trả 401.
- `AuthenticationService.logout` khóa account rồi thu hồi session. Cùng thứ tự khóa giúp logout và refresh phối hợp. Đọc JWT vẫn kiểm tra DB mỗi request để thu hồi có hiệu lực trước hạn JWT.

Password do người dùng chọn nên dùng bcrypt có salt và work factor để làm chậm thử đoán. Refresh có 256 bit ngẫu nhiên nên fingerprint SHA-256 cho phép lookup mà không giữ secret gốc. `PasswordPolicy` kiểm tra giới hạn 72 **byte UTF-8** của bcrypt, kể cả mật khẩu Unicode. [OWASP Password Storage](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html)

## Câu hỏi bảo vệ và phỏng vấn

| Câu hỏi | Trả lời dựa trên mã nguồn |
| --- | --- |
| Còn hạn JWT sau logout thì vì sao bị từ chối? | Converter của `AuthSecurity` gọi `SessionsRepository.existsByIdAndUserIdAndRevokedAtIsNullAndExpiresAtAfter` sau khi chữ ký hợp lệ. Logout đặt `auth.sessions.revoked_at`. |
| Hai request refresh cùng token xử lý ra sao? | Service khóa account và session trước khi đọc token. Request sau thấy `used_at` đã commit, thu hồi family và trả 401. V2 giới hạn một hậu nhiệm và một token chưa dùng mỗi phiên. |
| Vì sao khi replay không ném exception ngay trong service? | Exception runtime thường rollback transaction. Service ghi thu hồi rồi trả `Optional.empty()`; `AuthController` tạo lỗi sau khi transaction đã commit. |
| Payload register có `role: ADMIN` thì sao? | `Registration` chỉ nhận dữ liệu account; `AccountDirectory.createUser` luôn cấp USER. Spring Security đọc role ở DB và ánh xạ OWNER sang ADMIN khi xác thực request. |
| Bootstrap có thăng quyền một email đã có không? | `OwnerInitialization` nhận cấu hình server; `AuthenticationService.initializeOwner` chỉ tạo OWNER mới. User insert với `ON CONFLICT DO NOTHING` và báo xung đột. Index V2 giới hạn một OWNER. |
| Khi nào phải bật bảo vệ CSRF? | Hợp đồng hiện tại dùng Bearer header và JSON, không tạo cookie phiên đăng nhập. Nếu thêm cookie tự đính kèm, cần thiết kế CSRF trước khi bật cookie. XSS cần biện pháp riêng. |
| Vì sao vẫn dùng DB khi đã có JWT? | JWT xác minh chữ ký và thời hạn có thể tự chứa. Session DB giúp thu hồi tức thì và role luôn theo trạng thái mới. Đổi lại DB tham gia mỗi request. |
| Client mất phản hồi refresh thì làm gì? | Một refresh đang chạy cho mỗi phiên. Nếu phản hồi mất sau khi DB commit, token cũ đã bị tiêu thụ. Quay về login để tránh gửi lại và kích hoạt replay. |

[Hợp đồng API cho web, Electron và Admin](../api/README.md) · [Kế hoạch migration](../database/MIGRATION_PLAN.md)
