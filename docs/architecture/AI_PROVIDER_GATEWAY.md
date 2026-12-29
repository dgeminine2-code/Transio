# AI Provider Gateway — Phase 2.4

## Năng lực và ranh giới

Các module nghiệp vụ gọi `AiGateway` và nhận kết quả domain qua `Mono`. AI sở hữu registry, cấu hình model, HTTP, retry và chuẩn hóa lỗi. Strategy cho phép nhiều provider cùng một năng lực. Adapter `LlamaCppTranslationProvider` chuyển dữ liệu domain thành hợp đồng HTTP cục bộ. Dependency Inversion đặt hợp đồng ở gateway, vì vậy CAT/Live không phụ thuộc model hay API nhà cung cấp.

| Năng lực | Hợp đồng và adapter hiện tại |
| --- | --- |
| Translation | `AiRequest.Translation` có request ID, cặp ngôn ngữ và batch tối đa 32 segment, tối đa 16.000 code point. Gateway xác minh đủ ID gốc, mỗi ID đúng một lần và trả theo thứ tự gửi. Có adapter llama.cpp loopback. Glossary, TM, parser và CAT job thuộc mốc nghiệp vụ sau. |
| Speech-to-text | `AiRequest.Speech` nhận một chunk PCM16 LE mono 16 kHz, tối đa 20 giây, kèm tùy chọn ngôn ngữ. `AiResponse.Transcript` là text; chuỗi rỗng có thể biểu thị im lặng. Mới có fixture test. Capture, partial/final, khôi phục stream và dịch trực tiếp thuộc module Live sau. |
| OCR | `AiRequest.Ocr` nhận một ảnh trang PNG/JPEG tối đa 8 MiB và tùy chọn ngôn ngữ. Caller Document chịu trách nhiệm xác minh nội dung ảnh trước khi chuyển sang AI. Mới có fixture test; SRS chưa chốt OCR trong Web MVP. |

Embeddings chưa có yêu cầu đã duyệt. Gateway vẫn không có HTTP endpoint inference công khai và không bật provider cloud. Từ Phase 2.5, caller phải truyền UUID chủ sở hữu và gateway giữ quota trước khi gọi adapter. Mock dịch và các kịch bản STT/OCR ở `src/test`. [Hợp đồng quota](QUOTA_AND_BUDGET.md)

## Định tuyến và cấu hình

`AiProviderRegistry` khớp ID provider với đúng capability, sắp priority tăng dần, rồi theo ID/model cho trường hợp hòa. Startup từ chối provider hoặc capability không hỗ trợ, route trùng, model không hợp lệ khi bật, hoặc retry/circuit ngoài giới hạn. Startup không yêu cầu dịch vụ bên ngoài đang chạy. `AiGateway.availability` kiểm tra các route đã bật; adapter kiểm tra `/health` rồi xác nhận alias ở `/v1/models`. Đường gọi chính bỏ qua circuit đang mở theo chính sách fallback, tránh gọi thêm hai request probe cho mỗi inference.

```powershell
$env:TRANSIO_LLAMA_ENABLED = 'true'
$env:TRANSIO_LLAMA_BASE_URL = 'http://127.0.0.1:8081'
$env:TRANSIO_LLAMA_MODEL = 'transio-local'
```

Ví dụ cho backend chạy native qua IntelliJ hoặc PowerShell. Cần tự chuẩn bị một bản `llama-server` tương thích và một model GGUF đã duyệt. Chạy server trên loopback với `--host 127.0.0.1 --port 8081 --alias transio-local -m <model.gguf>`. Không sử dụng tên model từ request client. Chỉ đặt biến bật khi muốn dispatch; mặc định feature tắt và một capability chưa có route trả `NO_PROVIDER`. Local adapter không nhận key; không thay loopback bằng tunnel hoặc proxy ra ngoài. [llama.cpp server API](https://github.com/ggml-org/llama.cpp/tree/master/tools/server)

| Thuộc tính dưới `transio.ai` | Mặc định / quy tắc |
| --- | --- |
| `routes` | Tối đa 8 route đang bật mỗi capability. Mỗi phần tử có `provider`, `capability`, `model`, `priority`, `enabled`. |
| `connect-timeout`, `request-timeout` | 2 giây kết nối, 10 giây cho từng lần dispatch hoặc probe. Caller có thể đặt deadline chặt hơn cho luồng Live tương lai. |
| `max-retries`, `retry-backoff`, `max-backoff` | 1 retry mặc định, cho phép 0–3 retry chung cho mỗi lượt gateway. Backoff gấp đôi từ 200 ms, trần 2 giây. |
| `circuit-failure-threshold`, `circuit-cooldown` | 3 lỗi tạm thời, 30 giây. Mỗi route/model có breaker riêng. Hết chờ cho một lượt thử; kết quả đến muộn từ thế hệ cũ không đóng breaker mới. |
| `fallback` | `NONE`, `TRANSIENT` mặc định, hoặc `TRANSIENT_OR_INVALID_RESPONSE`. Tùy chọn cuối cho phép đổi route khi output sai, vẫn không retry output sai trên cùng route. |

## Resilience và tránh gửi trùng

- `TIMEOUT`, `UNAVAILABLE` và `RATE_LIMITED` là lỗi tạm thời. Với route được phép lặp, gateway áp dụng backoff và tôn trọng `Retry-After` dạng số giây hoặc HTTP date. Nếu gợi ý vượt ngân sách chờ, không retry sớm. Circuit giới hạn các lần gọi tiếp theo.
- Chỉ adapter cục bộ không tính phí theo request hiện bật `safeToRepeat`. Adapter mới mặc định từ chối cả retry lẫn fallback sau dispatch lỗi khi chưa chứng minh an toàn. Failover có thể đi tiếp khi circuit mở trước dispatch. Việc hủy HTTP dừng chờ và ngăn retry mới; không suy ra inference đã dừng ở quy trình bên ngoài.
- `REJECTED`, `AUTHENTICATION_FAILED`, lỗi nội bộ và payload sai không retry cùng route. SRS cho phép thử lại lỗi schema có giới hạn trong CAT; đợt này tôn trọng yêu cầu gateway không retry lỗi output sai và chỉ cho phép fallback riêng khi cấu hình rõ. Job-level retry trong tương lai cần quyết định riêng.
- Mỗi lần subscribe tạo một lượt gọi logic. `requestId` tiện đối soát và `dispatchId` riêng cho mỗi lần gửi; chúng không phải idempotency bền vững của provider. Caller không được subscribe/replay mù khi đã dispatch một provider có tính phí.

## Metadata, Quota và quyền riêng tư

`AiUsage` chứa provider/model/capability, request/dispatch/attempt ID, trạng thái và độ trễ theo đồng hồ đơn điệu. Token từ HTTP được ghi `PROVIDER_REPORTED`; gateway đo code point và số trang đã xử lý khi thành công, độ dài chunk audio đo từ số mẫu. Loại `ESTIMATED` và `EstimatedCost` dành cho giá ước tính. Trường không biết để trống; chi phí máy local không được ghi là hóa đơn bằng 0.

Gateway trả audit trail trong kết quả hoặc lỗi. Phase 2.5 dùng public API Quota để reserve và chốt theo idempotency key; event metadata phát sau khi ghi sổ thành công. Hủy lượt đang chạy ghi `CANCELLED`; hủy trong backoff không phát dispatch mới. Provider có khả năng tính phí được xử lý thận trọng và chuyển đối soát khi không rõ upstream đã tính tiền hay chưa. Quota không phải import AI hoặc truy cập repository của AI.

llama.cpp nhận text và ID segment qua loopback, không nhận file gốc, audio, key hệ thống hoặc thông tin account. Document chọn segment và chịu trách nhiệm quyền sở hữu. Header xác thực cloud tương lai phải lấy từ môi trường hoặc secret store backend. Gateway không log prompt, tài liệu, audio, nội dung dịch hay body lỗi. Output là dữ liệu để kiểm tra, không được gọi tool, thực thi mã hoặc truy cập tài nguyên. Nhà cung cấp cloud cần chốt cơ sở gửi dữ liệu, điều khoản, consent Live và retention trước khi tích hợp.

[So sánh provider](AI_PROVIDER_COMPARISON.md) · [Bài học và câu hỏi bảo vệ](../learning/02-04-ai-provider-gateway.md)
