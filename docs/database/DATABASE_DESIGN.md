# Thiết kế cơ sở dữ liệu Transio V1.0

**Thiết kế Phase 2.1 · Cập nhật triển khai Phase 2.2 · 2026-12-15**

PostgreSQL 16 lưu trạng thái nghiệp vụ bền vững. Spring Data JPA ánh xạ entity theo module, Flyway quản lý DDL và Hibernate tiếp tục dùng `ddl-auto: validate`. Redis lưu cache và trạng thái tạm có thể tạo lại. MinIO lưu byte của file trong bucket riêng tư.

[ERD](ERD.md) · [Từ điển dữ liệu](DATA_DICTIONARY.md) · [Quyền sở hữu module](MODULE_OWNERSHIP.md) · [Kế hoạch migration](MIGRATION_PLAN.md)

## Hiện trạng và căn cứ

Phase 1 tạo `public.transio_foundation` và dòng `id=1` bằng `V1__foundation.sql`. Phase 2.2 thêm JPA entity/repository cho User/Auth và migration V2. V2 cũng tạo bảng Audit dự kiến; ghi/đọc audit nghiệp vụ thuộc luồng Admin sau. Các phần còn lại bên dưới mô tả thiết kế các mốc tương lai. [SRS v2.0](../srs/SRS_Transio_v2.0%282%29.docx) · [Đặc tả V1](../TRANSIO_V1_SPEC.md) · [Đặc tả UI](../TRANSIO_UI_SPEC.md) · [Tiến độ](../DEVELOPMENT_PROGRESS.md)

| Yêu cầu nguồn | Mô hình đề xuất |
| --- | --- |
| FR-WEB-01, FR-APP-01/07, NFR-09, FR-ADMIN-01 | Account, settings, password credential, phiên đăng nhập và refresh token rotation. Chuyển chế độ và hình học overlay là hành vi client; chỉ preferences được lưu khi cần đồng bộ. |
| FR-WEB-02/04/06/12, BR-04, NFR-11 | Glossary có revision bất biến, thuật ngữ bắt buộc, TM theo chủ sở hữu/ngữ cảnh; Redis có TTL. |
| FR-WEB-03–10, FR-APP-02, BR-03/05/06, NFR-07/08 | Object metadata, job bền vững, segment có version, attempt, file xuất theo bản chụp nội dung. |
| FR-WEB-11/13/14 | Dịch nhanh và gợi ý ngôn ngữ qua API module, dự tính quota qua Quota. Chưa có lịch sử dịch nhanh được xác nhận; văn bản dịch nhanh chỉ xử lý trong request. |
| FR-APP-04–10, NFR-06/09 | Phiên, hai luồng nguồn và các dòng final chỉ lưu khi người dùng chọn. Overlay, partial, âm thanh và trạng thái kết nối tức thời nằm ngoài schema. |
| FR-ADMIN-02–05, BR-02, quy tắc Free-first | Chính sách/cửa sổ quota, giữ chỗ, ledger, cấu hình provider và audit metadata. Admin gọi API module sở hữu dữ liệu. |

## Quyết định và đánh đổi

- **Schema theo module trong một PostgreSQL.** Tên bảng có tiền tố schema và cùng dùng một transaction manager. FK liên schema giữ toàn vẹn ID nhưng ràng buộc thứ tự migration và xóa. Java chỉ tham chiếu UUID, không ánh xạ quan hệ JPA sang entity module khác. Isolation người dùng ở service/query; schema namespace tự nó không phân quyền theo hàng.
- **UUID, thời điểm UTC và trạng thái rõ ràng.** Dùng UUID sinh phía ứng dụng, `timestamptz` với Java `Instant`, UTC trong JVM/session DB và ISO 8601 UTC trên API. Dùng `text CHECK` cho tập trạng thái/đơn vị và khai báo `@Version` ở aggregate chỉnh sửa. Index ghép phục vụ query xác định; kiểm tra kế hoạch với dữ liệu đại diện sau triển khai. [Kiểu thời gian PostgreSQL 16](https://www.postgresql.org/docs/16/datatype-datetime.html)
- **Snapshot thuộc domain.** Job và live stream ghim phiên bản glossary. CAT export ghim version nội dung; nhờ vậy sửa sau khi export không làm thay đổi file đã tạo. Copy-on-write glossary tăng dung lượng theo số revision; đổi lại retry nhìn đúng thuật ngữ. TM ưu tiên bản xác nhận có khóa khớp chính xác. Chưa có căn cứ benchmark cho pgvector hoặc fuzzy matching.
- **Redis có thể mất dữ liệu.** Cache dùng namespace theo user, cặp ngôn ngữ, glossary ID/revision, hash ngữ cảnh/nội dung và revision model/prompt. SRS đề xuất TTL 24 giờ. Tra TM đã xác nhận trong PostgreSQL trước cache; Redis chỉ cache kết quả provider, không cache bản TM do người dùng sửa. Phát vô hiệu cache theo phạm vi sau commit và bảo đảm một cache miss đồng thời không thể ghi trở lại khóa đã vô hiệu, chẳng hạn bằng generation trong khóa. Job/lease, quota và audit lấy từ PostgreSQL.
- **Tiến độ, trạng thái và tiền là các khái niệm khác nhau.** Đếm tiến độ theo segment đã lưu; quota người dùng tính đơn vị thành công theo BR-02; chi phí nhà cung cấp ghi theo lần gọi có thể tính tiền, kể cả lần thất bại phía ứng dụng. Cache/TM hit không sinh chi phí provider, còn ký tự hoàn thành vẫn được tính một lần theo BR-02. Không có giao dịch thanh toán.

## Vòng đời nghiệp vụ

| Aggregate | Trạng thái và điều kiện |
| --- | --- |
| Account / Auth | `ACTIVE ↔ LOCKED`. Khóa tài khoản thu hồi phiên và chặn truy cập đang hoạt động, kể cả WS theo cơ chế xác thực lại/đóng phiên. Refresh token còn hạn chỉ được dùng một lần; rotation gắn token mới vào cùng phiên. Dùng lại token cũ thu hồi cả phiên. Logout thu hồi phiên; access JWT ngắn hạn mang session ID và kiểm tra phiên để thu hồi có hiệu lực. |
| Object | `PENDING → READY → DELETE_PENDING → DELETED`; object hết hạn/hỏng có thể từ `PENDING` sang `DELETE_PENDING`. Chỉ cấp tải từ object `READY` qua kiểm tra quyền nghiệp vụ hiện tại. Xóa byte có thể retry; sự vắng mặt của object được coi là xóa thành công. |
| Glossary / TM | Glossary sửa bằng revision mới, xóa thì ẩn và cấm chọn mới. TM dự thảo chuyển sang xác nhận khi người dùng xác nhận; chỉnh sửa sau xác nhận chỉ giữ trạng thái xác nhận nếu hành động xác nhận rõ ràng. TM xóa thì loại khỏi tra cứu và vô hiệu cache. |
| Document job | `PENDING → PROCESSING → COMPLETED`; lỗi tạm `PROCESSING → RETRYING → PROCESSING`. Hết retry hoặc lỗi vĩnh viễn → `PARTIALLY_COMPLETED` nếu có segment dùng được, còn lại `FAILED`. `PENDING/PROCESSING/RETRYING → CANCELLED`. Retry thủ công mở lượt mới khi có segment lỗi trong `FAILED/PARTIALLY_COMPLETED`; xử lý riêng lỗi trước khi tách được segment, không reset segment đã thành công. `COMPLETED` yêu cầu đủ bản dịch và ít nhất một segment. |
| Segment / attempt / export | Segment `PENDING → TRANSLATING → TRANSLATED` hoặc `FAILED`; retry nội bộ hoặc thủ công đưa phần đủ điều kiện về chờ. Job hủy giữ kết quả thành công, chuyển phần còn lại chưa xử lý sang `CANCELLED`. Attempt `RUNNING → SUCCEEDED/FAILED/ABANDONED`, phân loại lỗi tạm/vĩnh viễn bằng mã. Export `PENDING → READY/FAILED` theo snapshot đồng nhất và chỉ bắt đầu khi mọi segment đã có bản dịch. |
| Live session | `ACTIVE ↔ PAUSED`, `ACTIVE/PAUSED → ENDED`, kể cả kết thúc do timeout. Reconnect tiếp tục session còn hợp lệ. Transcript chuyển `UNDECIDED → SAVED/DISCARDED` sau khi kết thúc; chỉ lưu khi snapshot final đã nhận còn sẵn sàng. Final dùng cùng ID khi gửi lại, partial chỉ thay thế trong bộ đệm. |
| Reservation / provider | `HELD → SETTLED/RELEASED`; settle từng phần, phần dư hoàn khi đóng. Có thể đặt `RECONCILE` khi kết quả chi phí ngoài hệ thống chưa rõ. Provider bật/tắt theo capability; paid chỉ được chọn khi cấu hình đã phê duyệt và có ngân sách trước dispatch. |

## Transaction và tranh chấp

Mặc định `READ COMMITTED` kết hợp khóa hàng, update có điều kiện và unique constraints. Các kết nối provider, Redis, MinIO, streaming và parse file chạy ngoài transaction PostgreSQL. [Khóa hàng và SKIP LOCKED](https://www.postgresql.org/docs/16/sql-select.html)

| Luồng | Phạm vi atomic và xử lý cạnh tranh |
| --- | --- |
| Đăng ký và refresh | Đăng ký account + credential trong cùng transaction qua API User, email chuẩn hóa có unique. Refresh khóa account rồi session/token, đánh dấu tiêu thụ và chèn hậu nhiệm cùng transaction. Khi phát hiện replay, commit thu hồi trước khi trả lỗi; phản hồi refresh bị mất có thể buộc đăng nhập lại. |
| Upload và tạo job | DB tạo object `PENDING`, lưu byte ngoài transaction rồi xác minh size/hash trước khi `READY`. Với một `request_key`, transaction tạo job kiểm tra object/chủ sở hữu, ghim glossary revision, giữ quota và ghi job. Trùng khóa + cùng fingerprint trả job cũ, khác nội dung trả xung đột. Ước tính dùng lúc admission; sau tách segment đối chiếu số ký tự thật, giữ thêm nguyên tử trước dispatch hoặc dừng nếu thiếu quota. |
| Claim, retry, cancel | Worker dùng `FOR UPDATE SKIP LOCKED` trên hàng đến hạn, ghi lease và tăng `claim_epoch`, rồi commit. Worker cũ phải qua fencing theo epoch, trạng thái job và lease trước khi cập nhật. Sau restart đánh dấu attempt treo và thu hồi lease hết hạn. Finalize/cancel cạnh tranh trên khóa job; kết quả commit trước khi hủy được giữ lại. SRS tối đa ba lần retry lỗi tạm; giới hạn lượt retry thủ công cần duyệt. |
| Checkpoint và quota | Khóa job rồi segment, cập nhật kết quả, bộ đếm, ledger ký tự và phần quota consume trong một transaction. Charge key theo job + segment, độc lập attempt. Chốt lỗi/hủy giải phóng phần còn lại trong cùng transaction. Nếu provider đã tiếp nhận request, ghi chi phí theo dispatch ID độc lập kể cả khi kết quả về sau hủy; timeout không có idempotency/reconciliation upstream thì để `RECONCILE`, không gửi lại mù. |
| Sửa CAT, glossary và export | CAT cập nhật theo `version` và tăng `content_version` của job, gọi Memory qua API trong cùng transaction khi lưu bản sửa. Sửa glossary khóa aggregate và cấp revision mới. Export đọc một snapshot trong transaction đọc ngắn (`REPEATABLE READ` hoặc truy vấn nhất quán), dựng file ngoài transaction, đăng ký object/link sau khi được xác minh. Nếu nội dung đã đổi trước khi lấy snapshot thì yêu cầu export lại; không gắn byte vào nhầm version. |
| Live và metering | Xác thực mỗi session/stream theo owner. Khóa session khi đổi pause/resume/end. Chuẩn hóa sequence thành các khoảng xử lý không giao nhau theo stream, khử trùng lặp cả phần range giao nhau trước khi cấp khóa ổn định. Reserve theo lượng nhỏ trước dispatch; debit audio theo phần đã xử lý. Final dùng `(session_id, stream_id, utterance_id)`. Khi người dùng chọn lưu, transaction ghi snapshot final và đánh dấu `SAVED` cùng lúc; retry dùng cùng khóa. |
| Quota và admin | Khóa các cửa sổ liên quan theo ID ổn định, rồi reservation, ghi ledger + cập nhật counters trong cùng transaction. Khóa policy khi đổi hạn mức hoặc mở kỳ mới. Admin giảm hạn mức có thể để mức đã tiêu/đã giữ vượt trần mới, giữ các số đã cam kết và từ chối reserve mới; cần xác nhận hành vi. Thao tác admin thành công ghi audit qua API Audit trong cùng transaction. |

Một service chỉ nắm khóa của aggregate đang thao tác. Thứ tự chung cho luồng có nhiều khóa là account/auth khi cần, aggregate nghiệp vụ, hàng con, rồi policy/window/reservation theo ID; worker dọn quota từ Quota không gọi ngược module nghiệp vụ khi đang giữ khóa. Khi cleanup hết hạn cần xác minh trạng thái công việc trước và sử dụng fencing/điều kiện ở transaction dọn. Giữ chỗ thuộc đúng kỳ đã cấp kể cả khi hoàn tất sau giao kỳ. Việc ghi ledger đúng một lần trong PostgreSQL không bảo đảm nhà cung cấp xử lý request đúng một lần.

## Quyền truy cập, lưu giữ và xóa

| Dữ liệu | Vòng đời lưu giữ đề xuất |
| --- | --- |
| Job, segment, export, file nguồn | Xóa logic job và chặn editor/download ngay tại commit. Hủy/đợi lease còn chạy theo fencing, lên lịch xóa blob và purge metadata/segment/attempt theo chính sách; dùng tombstone để retry. Một object dành cho đúng một lần gắn với job hoặc export, giúp việc xóa không phụ thuộc đếm tham chiếu chéo. Route download qua backend trước khi stream để thu hồi lượt tải mới; byte đã gửi hoặc download đang chạy không thể thu hồi bằng thao tác DB. |
| File staging/failed | Phase 2.6 áp dụng mặc định 24 giờ cho READY chưa gắn và 15 phút cho PENDING. Khi Document gắn object vào job/export, gọi Storage trong cùng transaction để khóa object và gỡ TTL staging. Worker Storage xử lý object hết hạn và trạng thái chờ xóa. Kiểm kê orphan ở chế độ báo cáo. |
| Live audio và transcript | Âm thanh chỉ trong luồng/bộ đệm ngắn hạn. Final chưa opt-in ở bộ đệm ứng dụng có TTL, tách khỏi PostgreSQL và backup bền vững. Mất bộ đệm thì báo không còn bản để lưu. TTL và giới hạn dung lượng chờ phê duyệt. Dòng đã lưu xóa cùng session theo chính sách. Tài liệu CAT tạo từ phiên là bản sao do người dùng chủ động tạo; quy tắc xóa liên đới cần phê duyệt. |
| Glossary và TM | Ẩn glossary ngay khi xóa. Ghim revision lịch sử cho job đang xử lý/retry hợp lệ; giữ snapshot theo chính sách đã chốt trước khi purge. TM là kho do người dùng quản lý riêng, không có FK sang segment sinh ra nó. Xóa tài liệu có kéo theo xóa TM hay không cần phê duyệt. |
| Auth, audit và usage | Dọn hash token hết hạn sau thời gian phát hiện replay. Audit/usage lưu metadata cần cho đối soát; giới hạn quyền truy vấn, TTL, quy trình ẩn danh/xóa chờ phê duyệt. Khóa tài khoản thuộc phạm vi; xóa hẳn tài khoản và tiêu hủy định danh trong bản sao lưu cần một chính sách riêng. |

REST, WebSocket và download lấy `user_id` từ principal, lọc cùng ID trong query và kiểm tra trạng thái hiện tại. ID không thuộc người dùng được trả như không tồn tại ở tuyến sở hữu. FK ghép chặn gắn tham chiếu khác tài khoản. Admin có tuyến riêng chỉ trả mã lỗi, mốc thời gian, trạng thái, số lượng và chi phí; không trả prompt, transcript, nội dung file, token hoặc object key. Quy trình restore phải áp dụng lại danh sách xóa theo chính sách backup đã duyệt.

## Mâu thuẫn và quyết định cần duyệt

| Mã | Điểm cần chốt | Đề xuất trong phạm vi thiết kế |
| --- | --- | --- |
| Q1 | SRS §2/§11 chọn filesystem ở MVP; V1 và Phase 1 dùng MinIO. | Phase 2.6 chốt MinIO private chạy local/simulation cho dữ liệu file và PostgreSQL cho metadata. Filesystem chỉ staging upload. Vận hành dịch vụ thực tế thuộc bước riêng. |
| Q2 | OCR ở V1/UI nhưng SRS Web MVP giới hạn DOCX/SRT/TXT; UI có màn hình History và quick translation, SRS chỉ xác nhận lịch sử job và meeting. | Dùng chung mô hình job/segment/attempt khi OCR được duyệt; chưa thêm bảng OCR hay lịch sử dịch nhanh. Chốt định dạng OCR, scope lịch sử và chính sách lưu. |
| Q3 | SRS ghi Admin; V1/UI yêu cầu private owner-only. | Phase 2.2 lưu tối đa một `OWNER` trong DB và ánh xạ `ADMIN` ở API. Cấu hình backend khởi tạo owner; đăng ký công khai chỉ cấp USER. |
| Q4 | SRS ưu tiên Web MVP trước Desktop gồm Document Workspace; V1 chia CAT Web và Live, còn package SRS `editor/realtime` khác package hiện tại. | Document sở hữu CAT và cung cấp API dùng chung; Live dùng package `live`. Chốt Desktop Document Workspace thuộc mốc phát hành nào, bao gồm định dạng xuất transcript. |
| Q5 | Chính sách lưu, xóa và resume chưa xác nhận. | Duyệt TTL file tạm, bộ đệm transcript, token, audit/usage và backup; xác nhận xóa liên đới glossary/TM/tài liệu chuyển từ meeting, thời gian giữ revision và cách xử lý reconnect khi mất bộ đệm. |
| Q6 | SRS quy định cách tính gốc nhưng chưa chốt chu kỳ/reset, Unicode, làm tròn audio và ngân sách. | Duyệt ký tự tính theo code point hay cách khác, làm tròn ở đâu, chu kỳ/timezone quota theo từng metric, ngưỡng và quy đổi VND, hành vi hạ quota, khóa reconcile và chiến lược xử lý chi phí thực vượt dự toán. |
| Q7 | SRS dùng đường dẫn `/api/...`, V1 dùng `/api/v1`; OCR và text history cũng ảnh hưởng API. | Theo tiền tố version hiện có khi thiết kế API riêng; chưa tạo endpoint. Chốt quy tắc ngôn ngữ/chuẩn hóa thuật ngữ, giới hạn file 20 MB theo byte cụ thể, việc giữ bản TM đã xác nhận qua đổi model và phạm vi retry thủ công trước module liên quan. |

Q3 đã có quyết định cho Phase 2.2. Những điểm còn lại cần phê duyệt trước mốc triển khai tương ứng. Giới hạn SRS 20 MB, 10 job benchmark và các mục tiêu P95 vẫn chờ kiểm thử tải.
