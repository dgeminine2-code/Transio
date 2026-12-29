# Bài 02.04 — AI Provider Gateway

## Ba mẫu thiết kế trong mã

- **Strategy Pattern.** `TranslationProvider`, `SpeechToTextProvider`, `OcrProvider` định nghĩa các cách thực hiện theo năng lực. `AiProviderRegistry` chọn danh sách strategy theo capability, model và priority.
- **Adapter Pattern.** `LlamaCppTranslationProvider` chuyển batch segment thành chat messages, yêu cầu JSON rồi chuyển kết quả về `AiResponse.Translation`. Caller không cần biết URL, shape JSON hay HTTP status của llama.cpp.
- **Dependency Inversion.** Luồng CAT và Live sau này gọi `AiGateway` với kiểu domain. Hợp đồng ấy tồn tại độc lập với WebClient. Test dùng strategy xác định và WireMock. AI có thể gọi public API của Quota ở mốc sau mà không để Quota phụ thuộc ngược lại hoặc cùng dùng repository AI.

## Luồng gọi thực tế

1. `AiGateway.execute` tạo state mới khi subscribe. Không có route thì trả `NO_PROVIDER`. `dispatch` lấy permit từ `ProviderCircuit` rồi gọi adapter với model của route.
2. Spring WebClient dùng JDK HTTP client có connect timeout. Reactor áp timeout lên toàn bộ lần dispatch. `AiGateway.normalize` tạo lỗi ngắn, lọc lỗi upstream và bỏ body của provider.
3. Với lỗi tạm thời và adapter cho phép lặp, gateway thử lại có backoff giới hạn. `Retry-After` có thể kéo dài thời gian chờ hoặc khiến gateway bỏ retry. Circuit mở sau một số lỗi; một probe sau cooldown quyết định có mở lại đường hay không.
4. **Fallback** là thử một route khác theo policy. **Retry** là thử lại cùng route. Hai hành vi đều bị chặn sau một dispatch không thể lặp an toàn. Adapter loopback hiện không phát sinh hóa đơn API theo lượt.
5. Response dịch phải khớp tất cả ID. `Attempt.finish` ghi metadata một lần cho thành công, lỗi hoặc hủy. Độ trễ dùng `System.nanoTime()`; số input/output token do adapter đọc từ provider, khác với số ký tự caller gửi. Dữ liệu thiếu được giữ trống. Độ trễ dispatch không bao gồm toàn bộ capture, queue và render.

## Câu hỏi bảo vệ

| Câu hỏi | Trả lời dựa trên code |
| --- | --- |
| Làm thế nào để thay provider mà không sửa CAT? | Thêm strategy trong AI, đăng ký route đúng capability và model. CAT vẫn gọi `AiGateway.translate` với `AiRequest.Translation`. |
| Tại sao không retry mọi lỗi 429 hoặc timeout? | `safeToRepeat()` mặc định false. Không thể suy ra upstream chưa nhận request tính phí. Với adapter cho phép, retry còn phụ thuộc số lần tối đa và thời gian `Retry-After`. |
| Circuit breaker bổ sung gì cho retry? | Retry giới hạn gọi lại cho một request. `ProviderCircuit` giữ trạng thái qua nhiều request, chặn lượt mới khi route đang lỗi và chỉ cho một probe sau thời gian chờ. |
| Khi nào fallback xảy ra? | `AiGateway.fallback` xét lỗi và policy. Có mode chỉ lỗi tạm thời và mode thêm output sai. Lỗi xác thực hoặc route có thể tính phí mà chưa chứng minh được việc lặp an toàn sẽ dừng. |
| Làm sao output không gây sửa nhầm segment hoặc chạy hành động? | `LlamaCppTranslationProvider.decode` từ chối tool calls; `AiGateway.validate` so tập ID và trả theo thứ tự đầu vào. Backend chỉ nhận text, không chạy lệnh trong câu trả lời. |
| Hủy một request đã gửi có bảo đảm provider dừng tính tiền không? | Không. Disposal hủy publisher hoặc chờ retry và ngăn dispatch mới. `Attempt.finish` ghi CANCELLED một lần; adapter không tự suy đoán trạng thái bên provider. |
| Tại sao không cộng input tokens từ số ký tự? | Tokenizer phụ thuộc model. `AiUsage.Count` tách nguồn đo và nguồn provider báo. Số ký tự đo bằng code point; token chưa báo thì null. |
| Vì sao mock không thể trở thành fallback khi chạy thường? | Fixture nằm trong `src/test`, không có Spring component mock ở main. Registry từ chối provider ID chưa đăng ký. |
| Làm gì trước khi thêm provider cloud? | Chốt consent/retention, điều kiện thương mại, request idempotency và quy trình reserve/settle với Quota. Thử lỗi timeout, giới hạn và xử lý chi phí chưa biết trước khi cho phép dispatch có phí. |

[Thiết kế và cấu hình](../architecture/AI_PROVIDER_GATEWAY.md) · [So sánh provider](../architecture/AI_PROVIDER_COMPARISON.md)
