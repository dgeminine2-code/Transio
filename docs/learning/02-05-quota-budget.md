# Bài 02.05 — Quota và bảo vệ ngân sách

## Hai loại giữ chỗ

`AiGateway.execute` giữ quota request nghiệp vụ, ví dụ một batch chữ. Khi dispatch, `AiGateway.dispatch` giữ riêng token và ngân sách provider. Một retry tạo dispatch mới, giữ nguyên request ID nghiệp vụ. `QuotaService.finishRequest` chỉ chốt ký tự/trang/audio của công việc thành công; provider vẫn có thể bị tính phí dù lượt gọi thất bại.

`QuotaStore.hold` dùng một câu UPDATE có điều kiện. Giả sử chỉ còn 10 ký tự và hai request cùng muốn lấy 7. Nếu chỉ SELECT rồi ghi sau, cả hai có thể tưởng còn 10. Với UPDATE điều kiện, PostgreSQL khóa dòng window và đánh giá lại điều kiện sau khi lượt trước commit. Một lượt được giữ 7, lượt sau bị từ chối.

## Transaction và idempotency

- `QuotaService.open` tạo reservation và giữ tất cả metric trong một transaction. Trần budget không đủ thì rollback cả phần giữ token trong cùng admission. `QuotaStore.apply` và `QuotaStore.usage` cùng transaction quyết toán.
- `(user_id, operation_id)` ngăn hai lượt giữ cho cùng request. `dispatch_id` ngăn ghi sổ trùng; khóa hàng reservation giúp hai kết quả đến cùng lúc không cùng debit. Reconcile chỉ xử lý phần chưa chốt và từ chối số liệu mâu thuẫn. Đây là bảo đảm trong PostgreSQL, không phải cam kết upstream chỉ xử lý một lần.
- `AiGateway` dùng cleanup bất đồng bộ của Reactor để quyết toán sau khi hoàn thành, lỗi hoặc hủy. Nếu tiến trình chết trước cleanup, `recoverExpired()` giải phóng khoản chưa chạy và đưa khoản đang chạy vào RECONCILE. Khi lỗi mạng khiến không thể biết chi phí, giữ trần dự trữ đến lúc có bằng chứng.

## BigDecimal, Redis và rate limiting

`QuotaService.price` nhân số lượng với rate VND rồi cộng bằng `BigDecimal`. Phép tính không dùng `float` hoặc `double`; kết quả giữ và chốt làm tròn lên ở sáu chữ số thập phân. Chi phí do provider báo vẫn được lưu là estimate. Token có nguồn `PROVIDER_REPORTED` hoặc nguồn ghi trong hợp đồng; ký tự, trang và thời lượng audio có quy tắc đo riêng. Các số này không thể dùng thay cho hóa đơn đã đối soát.

Redis `INCR` là phép tăng nguyên tử. Khi giới hạn ngắn hạn cần đọc số còn lại, quyết định và cập nhật TTL cùng nhau, một script Lua có thể chạy nguyên tử; dùng nhiều lệnh riêng sẽ để request khác xen vào. Rate limit theo giây/phút bảo vệ tải hệ thống, còn quota/budget bảo vệ số lượng hoặc chi phí theo kỳ dài hơn. Mốc này dùng PostgreSQL cho sổ bền vững; kiểm thử chủ động làm mất Redis và xác minh admission vẫn dùng đúng hạn mức. [Redis Lua](https://redis.io/docs/latest/develop/programmability/eval-intro/)

## Câu hỏi bảo vệ

| Câu hỏi | Trả lời theo mã nguồn |
| --- | --- |
| Hai request giữ đồng thời 7/10 ký tự sẽ ra sao? | `QuotaStore.hold` kiểm tra cap trong chính UPDATE. Test song song thấy một thành công và một `QUOTA_EXCEEDED`. |
| Redis mất kết nối có bỏ kiểm tra quota không? | Không. `QuotaService` dùng JDBC và PostgreSQL. Test đặt Redis ở cổng không có server, rồi vẫn kiểm tra được biên chính xác. |
| Cùng event đến hai lần có trừ phí hai lần không? | `finishDispatch` khóa reservation, kiểm tra trạng thái và bản ghi dispatch. SQL áp unique key. Khi CLOSED, event sau không thay đổi số dư. |
| Vì sao giữ ngân sách khi timeout? | Upstream có thể nhận rồi mất phản hồi. `settle` không release chi phí chưa có căn cứ; chuyển RECONCILE cho lượt có thể tính phí. |
| Giá chưa biết có thể tạm lấy bằng 0 không? | Không. `startDispatch` chặn `UNKNOWN_PRICING` trước provider. Nếu thiếu trần hoặc chưa bật paid, cũng từ chối trước dispatch. |
| Nếu hủy thì tài nguyên nào được hoàn? | `finishRequest` hoàn ký tự/trang/audio chưa xử lý. Dispatch local ghi trạng thái CANCELLED. Dispatch có thể tính phí giữ phần chưa rõ đến khi đối soát. |
| Provider báo chi phí lớn hơn dự tính thì làm gì? | Luôn ghi ước tính thực đã nhận. Số dư không bị che; admission kế tiếp dựa trên `used + held` và sẽ từ chối khi vượt cap. |
| Hiển thị hạn mức người khác bằng cách sửa URL được không? | `UsageController` đọc UUID từ Bearer principal; tuyến chỉ có `/users/me/usage` và không có ID điều khiển bằng query. |
| Vì sao dùng `BigDecimal`? | Tiền cần phép nhân/cộng chính xác theo thập phân. `price` và `money` định nghĩa scale/rule làm tròn giống cột `numeric(30,6)`. |

[Thiết kế, cấu hình và hợp đồng](../architecture/QUOTA_AND_BUDGET.md)
