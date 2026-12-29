# 02.08 — Luồng Core Backend và câu hỏi bảo vệ

## Luồng từ client đến dữ liệu

Khi SPA gọi `/api/v1`, Vite hoặc Nginx forward request cùng origin đến Spring MVC. SecurityFilterChain kiểm tra method/path và status phiên. JWT cung cấp account ID và session ID; Auth dùng hai ID để tra phiên còn hiệu lực và lấy role mới nhất từ User. Controller lấy owner từ principal, xác thực DTO, rồi gọi service của module sở hữu. [AuthSecurity](../../backend/src/main/java/com/transio/auth/AuthSecurity.java) · [CurrentUserController](../../backend/src/main/java/com/transio/user/CurrentUserController.java)

Đăng ký ghi account, settings và bcrypt credential trong một giao dịch. Login tạo session và cặp token. Refresh giữ khóa trước khi đổi token đã dùng; logout hoặc khóa account chặn request kế tiếp. User sở hữu profile và JSONB preferences. Storage tạo bản staging để kiểm tra file, ghi metadata PENDING trước upload, rồi chuyển READY. Khi tải, chỉ trả object READY theo owner và stream qua API. Khi xóa, cập nhật trạng thái trước khi xóa byte. [AuthenticationService](../../backend/src/main/java/com/transio/auth/AuthenticationService.java) · [StorageService](../../backend/src/main/java/com/transio/storage/StorageService.java)

Nghiệp vụ gọi AI qua API Java. Registry chọn capability/model, Gateway reserve quota trước thao tác provider, đặt timeout và khi kết thúc ghi một ledger theo dispatch ID. Phần không chắc chắn giữ ở RECONCILE. ACK audio cục bộ vào Phase 2.7 chỉ là phép thử prototype; giao thức WSS tương lai chưa có. Ca tích hợp Phase 2.8 dùng cùng UUID từ đăng ký, sau đó kiểm tra profile/settings, Gateway/Quota và file, rồi rotate và revoke session. [AiGateway](../../backend/src/main/java/com/transio/ai/AiGateway.java) · [FoundationIntegrationTest](../../backend/src/test/java/com/transio/FoundationIntegrationTest.java)

## Câu hỏi bảo vệ

1. **Spring Modulith xác minh điều gì?** `ArchitectureTest` kiểm dependency khai báo, vòng lặp và truy cập package nội bộ. Case API/DB và tính đúng business cần bộ kiểm thử khác.
2. **Tại sao Auth giữ repository phiên riêng?** `auth` sở hữu vòng đời credential/session. `user` chỉ trả snapshot và API khóa account qua `AccountDirectory`.
3. **Đăng ký giữa chừng lỗi có để lại account không có mật khẩu không?** `AuthenticationService.register` chạy với transaction bao trùm cả account/settings và credential. Lỗi khiến thay đổi chưa commit bị rollback.
4. **Role đăng ký lấy từ đâu?** `AccountDirectory.createUser` đặt USER. Role OWNER được khởi tạo từ cấu hình backend và index duy nhất bảo vệ ở PostgreSQL.
5. **JWT còn hạn nhưng phiên bị revoke sẽ ra sao?** Jwt decoder xác minh token trước, và converter trong `AuthSecurity` còn tra session. Phiên bị thu hồi trả 401.
6. **Tại sao bcrypt và refresh hash xử lý khác nhau?** Mật khẩu do người dùng chọn cần bcrypt chậm với salt. Refresh token là 32 byte ngẫu nhiên, hệ thống định danh bằng hash SHA-256 và không lưu plaintext.
7. **Hai request refresh đồng thời xảy ra gì?** Khi lấy khóa tuần tự, request đầu consume token, request sau thấy token đã dùng và thu hồi phiên. Client cần gom refresh thành một lần đang chạy.
8. **Vì sao CORS không cấp và CSRF filter tắt?** UI phát request cùng origin, API dùng Bearer header và không tạo cookie auth. Chuyển sang cookie sẽ thay đổi mô hình CSRF.
9. **Nếu User gửi thêm role/status vào PATCH profile?** Mapper dành riêng User từ chối trường lạ và controller chỉ có DTO `fullName`; đổi trạng thái đi qua route Admin.
10. **Quota chặn concurrent request thế nào?** JDBC cập nhật window có điều kiện `used + held + requested <= limit`. PostgreSQL khóa hàng và kiểm điều kiện trong transaction.
11. **Vì sao giữ quota trước dispatch?** Khi quota/budget thiếu hoặc thông tin giá không đủ, phải dừng trước thao tác có khả năng tính phí. Gateway có test provider nhận 0 lần gọi khi DB accounting lỗi.
12. **Sửa lỗi gì cho hai báo cáo token riêng nhau?** Quota đọc token đã ghi dưới khóa reservation để tổng hợp với phần mới. Counter dùng cùng dữ kiện với ledger, đóng reservation đúng lúc.
13. **Vì sao Redis lỗi mà quota còn chạy?** Cửa sổ, hold, debit và ledger nằm ở PostgreSQL. Redis có health riêng; test dùng Redis không kết nối được và vẫn xác minh số dư.
14. **Ai quyết định retry/fallback?** Registry cố định order. Gateway chỉ thử lại lỗi transient trong giới hạn và khi adapter kết luận replay an toàn, non-billable; route fallback có policy riêng.
15. **Nếu provider gửi kết quả dịch thiếu segment?** Gateway kiểm số lượng, định danh và giữ thứ tự request; dữ liệu không khớp trở thành INVALID_RESPONSE.
16. **Cost không rõ có bằng 0 không?** Quota để phần chưa rõ ở RECONCILE. `NOT_BILLABLE` là trạng thái riêng, còn cost report có thể null.
17. **Metadata file và blob ở đâu?** `storage.objects` giữ owner/key/hash/state. MinIO chứa byte. Filename hiển thị không dùng cho key vật lý.
18. **Vì sao download trả 404 với file của người khác?** SQL dùng cả file ID, owner, trạng thái READY và hạn dùng. 404 tránh xác nhận sự tồn tại của file bên ngoài quyền.
19. **Làm cách nào xử lý MinIO ghi thành công và DB update lỗi?** Compensation chỉ đổi PENDING sang DELETE_PENDING khi còn phù hợp rồi xóa blob. Nếu DB không sẵn sàng, worker xử lý khi hết hạn.
20. **Cách xác nhận Flyway không thay lịch sử Phase 1?** Bài test tạo DB trống, DB V1 và DB V3 riêng, chạy từng đường nâng cấp, validate và migrate lần nữa để chứng minh không thêm thay đổi.
21. **Tại sao Nginx cần route riêng cho Swagger?** Đường dẫn tài liệu từng đi qua SPA fallback và trả 200 HTML. Forward đúng namespace để Spring trả status theo profile.
22. **Vì sao trình chạy thử Electron được tách khỏi ASAR?** Main và preload của lab giữ quyền audio riêng. Tính năng thử nghiệm được chủ động build và chạy, còn installer chỉ lấy renderer/main sản phẩm.
23. **Kết quả loopback có xác nhận Teams hay Zoom không?** Phase 2.7 dùng tone do Chromium phát trên đầu phát Windows. Phase 2.8 dùng lại smoke tổng hợp/mic mô phỏng. Ứng dụng họp và mic vật lý cần phiên kiểm thử có consent riêng.
24. **Mức sẵn sàng Phase 3 dựa trên điều gì?** Gate dựa trên đường nâng cấp DB, module boundaries, test fail-closed, thao tác cross-module và các điều kiện chưa xác minh; sẵn sàng phát triển và sẵn sàng vận hành là hai mốc khác nhau.

[Bảng truy vết](../testing/PHASE_2_REQUIREMENTS_TRACEABILITY.md) · [Kiến trúc](../architecture/PHASE_2_ARCHITECTURE_REVIEW.md) · [Security review](../testing/PHASE_2_SECURITY_REVIEW.md)
