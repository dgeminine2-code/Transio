# Quota và ngân sách — Phase 2.5

Quota dùng PostgreSQL 16 làm nguồn dữ liệu bền vững. AI gọi public API của `QuotaService` theo chiều AI → Quota. Gateway yêu cầu caller cung cấp UUID của chủ sở hữu đã xác thực. Những luồng CAT/Live tương lai có thể giữ quota trước khi tạo việc qua `reserveRequest`, gọi `activate` khi chạy và quyết toán một phần bằng `finishPartialRequest`. Module khác không cần truy cập bảng nội bộ. Phase 2.5 chưa nối luồng CAT/Live hay màn hình Admin.

## Đơn vị, kỳ và cấu hình

| Metric | Khi giữ và quyết toán |
| --- | --- |
| `REQUESTS` | Giữ một lượt mỗi request nghiệp vụ đã được admission. Request đã bắt đầu tính một lượt dù provider thất bại; retry nội bộ không cộng lượt nghiệp vụ mới. |
| `CHARACTERS` | Dịch giữ theo số code point đầu vào. Tính phần xử lý thành công; khi retry provider chỉ tính một lần ở request nghiệp vụ. |
| `PAGES` | Giữ theo trang; mỗi OCR của gateway là một trang. Chỉ tính trang thành công. Công việc tài liệu nhiều trang có thể dùng public API nội bộ khi triển khai sau. |
| `AUDIO_MILLIS` | Đo audio PCM và làm tròn lên mỗi chunk theo mili giây. Quota nghiệp vụ tính chunk thành công. Ledger giữ thời lượng audio gửi từng dispatch, kể cả thất bại. |
| `TOKENS` | Với trần user đã cấu hình, provider phải khai báo upper bound cho cả input và output trước khi gọi. Chốt số thực provider báo; giữ phần chưa rõ để đối soát nếu có khoản đã giữ. Khi không cấu hình giới hạn, số đã báo vẫn được ghi. |
| `COST_VND` | Trần toàn ứng dụng. Giữ ước tính trên kể cả chi phí input/output, rồi ghi ước tính từ provider hoặc bảng giá khi có đủ số liệu. Ước tính không phải hóa đơn. |

Q6 của thiết kế chưa chốt kỳ và làm tròn. Triển khai dùng hai kỳ cấu hình ngày/tháng theo UTC, khoảng nửa mở `[start,end)`. Mặc định user theo ngày, ngân sách theo tháng; các cap user không được đặt mặc định khi chưa có hạn mức sản phẩm được duyệt. VND dùng `BigDecimal` và `numeric(30,6)`, làm tròn lên ở cuối lần tính bằng `RoundingMode.CEILING`. Chỉ nhận provider estimate bằng VND cho quyết toán hiện tại; dữ liệu ngoại tệ không bị coi là giá VND. [Java BigDecimal](https://docs.oracle.com/en/java/javase/21/docs/api/java.base/java/math/BigDecimal.html)

Ví dụ cấu hình dùng cho backend local, không bật provider tính phí:

```yaml
transio:
  quota:
    user-period: DAY
    budget-period: MONTH
    limits:
      requests: 100
      characters: 10000
      audio-millis: 120000
      pages: 20
    budget-vnd: 0
    warning-percent: 80
    paid-enabled: false
    reservation-ttl: 30m
    recovery-interval: PT1M
```

Mỗi user có thể override từng metric trong `user-limits` với khóa UUID. `limits.tokens` chỉ đặt khi adapter có token bounds đáng tin cậy; llama.cpp hiện chưa chứng minh giới hạn input nên sẽ từ chối lượt gọi khi bật token cap. Thay kỳ khi đang có usage có thể tạo một bucket mới; chốt rollover trước khi thay trong vận hành. Thay giá trị cap áp dụng từ lượt giữ chỗ kế tiếp; khoản đã cam kết vẫn được quyết toán. Nếu chạy nhiều instance, chúng cần cùng cấu hình cap và kỳ.

Đường có thể tính phí mặc định tắt. Để admission cho một adapter có thể tính phí trong tương lai, ngoài opt-in còn cần trần ứng dụng và bảng giá đúng `provider/model/capability`. Mỗi tariff khai báo `request-vnd` (bắt buộc, kể cả 0) và có thể khai báo `input-token-vnd`, `output-token-vnd`, `character-vnd`, `page-vnd`, `audio-millis-vnd`. Thiếu bảng giá hoặc upper bound cho đơn vị có giá sẽ từ chối trước HTTP. Provider có thể tính phí không được retry hay fallback sau khi dispatch. Ngưỡng cảnh báo nằm trong `QuotaService.budget()` và xét `used + reserved`; phát thông báo Admin chưa thuộc mốc này.

## Transaction, idempotency và phục hồi

1. `QuotaStore.hold` khóa bằng cập nhật có điều kiện `used + held + cost <= limit`. Toàn bộ metric của một admission giữ trong một transaction; nếu một metric vượt trần thì rollback tất cả. Các window được chạm theo tên metric ổn định. Tính tổng trên snapshot cũ ở Java rồi ghi sau sẽ tạo race condition. [PostgreSQL Read Committed](https://www.postgresql.org/docs/16/transaction-iso.html)
2. Request nghiệp vụ giữ chỗ theo `(userId, requestId)`. Dispatch có UUID riêng và hàng usage unique theo dispatch. `QuotaService` khóa reservation khi quyết toán, cập nhật counter và ledger trong cùng transaction. Lặp lệnh sau khi CLOSED không ghi lại. Gateway từ chối một request ID đã admission thay vì gọi lại provider. Điều này không bảo đảm exactly-once tại hệ thống ngoài.
3. Hết hạn trước khi thực thi thì hoàn khoản HELD. Hết hạn sau khi đã bắt đầu thì chuyển RECONCILE và tiếp tục giữ phần chưa rõ. Worker khóa mỗi hàng hết hạn bằng `FOR UPDATE SKIP LOCKED`, xử lý tối đa 100 hàng mỗi lần và không giữ khóa trong HTTP. Profile test gọi trực tiếp logic phục hồi để tránh chạy lịch nền khi Testcontainers dừng. `reconcileDispatch` dành cho backend tin cậy có chứng từ usage/cost; dữ liệu đã quyết toán được giữ, số liệu mâu thuẫn bị từ chối. [PostgreSQL SKIP LOCKED](https://www.postgresql.org/docs/16/sql-select.html)
4. Nếu số chi phí báo sau dispatch vượt dự tính, ledger ghi đủ và admission sau bị chặn. Hard limit giới hạn số đã giữ theo dữ liệu được biết trước. Gateway không kiểm soát hóa đơn từ bên ngoài. Khi DB lỗi, lượt gọi mới không được gửi nếu chưa giữ chỗ; lỗi khi ghi sổ để lại reservation phục hồi. Reactor chạy JDBC trên bounded elastic và dùng cleanup cho thành công, lỗi và cancellation.

Redis có thể thực hiện `INCR` nguyên tử hoặc kiểm tra-và-cập nhật bằng Lua để giới hạn tốc độ ngắn hạn. Chuỗi `GET` rồi `SET` ở hai lệnh riêng vẫn có race; tính nguyên tử trong Redis cũng không gộp được với ledger PostgreSQL. Mốc này không dựa vào Redis để admission và quyết toán, nên mất Redis không làm tăng hạn mức hoặc mở đường gọi tính phí. Rate limit ngắn hạn qua Redis có thể bổ sung độc lập sau. [Redis Lua scripting](https://redis.io/docs/latest/develop/programmability/eval-intro/)

## API và dữ liệu

`GET /api/v1/users/me/usage` yêu cầu Bearer. ID lấy từ principal; query string không đổi được owner. Response là danh sách metric user với `periodStart`, `periodEnd`, `used`, `reserved`, `limit`, `remaining` và `warning`. `null` limit/remaining là chưa cấu hình trần. Response chỉ chứa quota của người gọi và giữ `Cache-Control: no-store`.

`V3__quota_and_budget.sql` tạo window, reservation, reservation items và ledger. `QuotaStore` dùng Spring JDBC cho UPDATE điều kiện, khóa và upsert tường minh trong transaction PostgreSQL dùng chung. Ledger lưu metadata cho báo cáo provider/model/capability, số dispatch, lỗi, latency, token và nguồn token, ký tự, trang, audio và chi phí. Thiếu giá hoặc usage giữ NULL theo dữ liệu hiện có, phân biệt bằng nguồn chi phí khi adapter local không có hóa đơn API. Nội dung prompt, bản dịch, byte audio và tài liệu không đi vào ledger.

[Bài học và câu hỏi bảo vệ](../learning/02-05-quota-budget.md)
