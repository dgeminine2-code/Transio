# Bài 02.03 — Quản lý người dùng

## DTO và Entity

`CurrentUserController.ProfileUpdate` chỉ nhận tên hiển thị. `Profile` phản hồi bốn trường công khai của tài khoản đang đăng nhập. Bên trong module, `UserAccount` còn có khóa email chuẩn hóa, trạng thái, version và timestamp. `UserSettings` giữ JSONB và version của preferences. Handler ánh xạ dữ liệu đã cho phép; không copy payload vào entity và không serialize entity ra HTTP. Password, refresh token và thông tin phiên nằm trong Auth.

## Bean Validation và hợp đồng JSON

`CurrentUserController.read` dùng cấu hình Jackson riêng để từ chối key lạ ở mọi cấp và ép kiểu tự động không phù hợp. Sau khi bind vào DTO, `Validator` chạy `@NotBlank`, `@Size`, `@Pattern` cho tên và `@Valid`/giới hạn số cho Live Box. `UserPreferences` chuyển mã BCP 47 về dạng chuẩn và kiểm tra hai chiều nguồn/đích. Một payload sai trả 400 với nội dung lỗi chung. Cấu hình riêng giúp Auth giữ hành vi JSON đã công bố. [Spring MVC Validation](https://docs.spring.io/spring-framework/reference/web/webmvc/mvc-controller/ann-validation.html)

## JPA, quyền sở hữu và transaction

- `usr.settings.user_id` vừa là PK vừa là FK sang `usr.accounts.id`, nên account có tối đa một settings row. JPA dùng UUID tường minh và repository trong User, không cần `@OneToOne` hoặc load graph khi đọc hồ sơ. Hàng JSON `{}` từ Phase 2.2 vẫn đọc được với mặc định hiện tại.
- `CurrentUserController` lấy UUID qua `Principal.getName()` từ Spring Security. Cả hai repository đều thao tác ID đó. URL và request body self-service không có trường xác định chủ sở hữu. `GET /auth/me` tiếp tục trả cùng cấu trúc và thấy tên mới vì Auth đọc account hiện hành ở mỗi request.
- `UserManagement.rename`, `replacePreferences` và `changeStatus` giữ khóa hàng account trong transaction. Khóa cả khi chưa có settings row để hai request không cùng tạo hàng. PUT là thay toàn bộ và request hợp lệ được commit sau sẽ thắng; không có cập nhật từng key ngầm. Entity tiếp tục dùng `@Version`. [Spring Data JPA Locking](https://docs.spring.io/spring-data/jpa/reference/jpa/locking.html)
- `AdminUserStatusController` chỉ nhận lệnh khóa/mở khóa qua tuyến owner. `UserManagement.changeStatus` kiểm tra `ROLE_ADMIN` ở mức method, từ chối đổi trạng thái của owner và phát `AccountLocked` đồng bộ khi chuyển sang LOCKED. `AccountLockListener` trong Auth yêu cầu transaction đang có và thu hồi các phiên còn hiệu lực. Cùng một transaction ghi trạng thái và thu hồi; khi mở khóa, phiên cũ vẫn hỏng và user cần đăng nhập lại.

## Quyền riêng tư và API module

Web và Electron dùng cùng DTO và Bearer contract của Phase 2.2. `AccountDirectory` vẫn là API của User mà Auth gọi để xác minh account. `UserManagement.findPreferences(UUID)` trả snapshot preferences đã định kiểu cho module nội bộ đã kiểm tra quyền của mình. Admin vào User qua API public; Auth chỉ nghe sự kiện public và ghi bảng phiên của Auth. User không phụ thuộc ngược vào Auth. Các API hồ sơ gửi `Cache-Control: no-store` và chỉ chứa dữ liệu thiết yếu. Email đăng nhập, role và status nằm ngoài payload self-service. Tự xóa account và retention vẫn cần chính sách được duyệt.

## Câu hỏi bảo vệ

| Câu hỏi | Trả lời dựa trên code |
| --- | --- |
| User A truyền ID của B có thể thay đổi dữ liệu B không? | `CurrentUserController.id` dùng principal đã xác thực. Các request self-service không có target ID. Route trực tiếp tới hồ sơ theo UUID không được cấp quyền; trường ID trong JSON bị từ chối. |
| Vì sao Bean Validation chưa đủ để chặn mass assignment? | Bean Validation kiểm tra dữ liệu đã bind. Mapper riêng bật `FAIL_ON_UNKNOWN_PROPERTIES` trước bước validation, còn `ProfileUpdate` chỉ có `fullName`. User service chỉ gọi setter nghiệp vụ `UserAccount.rename`. |
| Vì sao `usr.settings` không map bằng `@OneToOne`? | PK/FK chung đã giữ cardinality 0..1. `UserManagement` đọc có chủ đích theo ID, tránh kéo entity hoặc thiết lập fetch/cascade không cần cho request này. |
| Hai lần PUT đến khi chưa có settings row thì sao? | `replacePreferences` khóa account trước khi tra hoặc tạo settings. Lần thứ hai đợi transaction trước; constraint PK là lớp bảo vệ dữ liệu. Toàn bộ preference được thay theo thứ tự commit. |
| API làm gì với dữ liệu settings tạo từ Phase 2.2? | `UserPreferences` áp mặc định khi đọc `{}`; nếu chưa có row, `findPreferences` trả cùng mặc định. GET không tạo hàng. PUT mới lưu thay đổi. |
| Sau mở khóa, JWT cũ có chạy lại không? | Không. `AccountLockListener` đã đặt `revoked_at` cùng transaction khi khóa. Filter ở Auth kiểm tra session trên mỗi Bearer; mở khóa chỉ đổi trạng thái account. |
| Vì sao User không gọi repository của Auth khi khóa? | User phát `AccountLocked` là sự kiện public; listener và câu lệnh thu hồi nằm trong Auth. `ApplicationModules.verify()` kiểm tra hướng phụ thuộc đã khai báo. |
| API chặn cả khóa owner bằng cách nào? | Tuyến và service yêu cầu `ADMIN`. Sau khi tìm và khóa dòng đích, `UserManagement.changeStatus` từ chối role OWNER để tránh khóa tài khoản quản trị duy nhất. |

[Hợp đồng API và ví dụ PowerShell](../api/README.md) · [Từ điển dữ liệu](../database/DATA_DICTIONARY.md)
