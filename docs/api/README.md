# Transio API — xác thực Phase 2.2

Tiền tố REST là `/api/v1`. Client gửi `Authorization: Bearer <accessToken>` vào tuyến yêu cầu đăng nhập. Không gửi token qua URL, query string hoặc cookie.

| Method và path | Dữ liệu vào | Kết quả |
| --- | --- | --- |
| `POST /api/v1/auth/register` | JSON `email`, `fullName`, `password` | `201` và profile `USER`; `409` trùng email; `400` dữ liệu sai. Role trong payload không cấp quyền. |
| `POST /api/v1/auth/login` | JSON `email`, `password` | `200` và cặp token; `401` chung cho email/mật khẩu sai hoặc tài khoản bị khóa. |
| `POST /api/v1/auth/refresh` | JSON `refreshToken`; bỏ access token cũ | `200` và cặp token mới; `401` nếu hết hạn, không hợp lệ, phiên bị thu hồi hoặc replay; `400` nếu body sai cấu trúc. |
| `POST /api/v1/auth/logout` | Access Bearer của phiên cần thu hồi | `204`, thu hồi cả family. Những phiên đăng nhập khác vẫn hoạt động. Nếu access hết hạn, client có thể refresh rồi logout. |
| `GET /api/v1/auth/me` | Access Bearer | `200` và profile; `401` nếu xác thực hoặc phiên không hợp lệ. |
| `GET /api/v1/admin/me` | Access Bearer của owner | `200` và profile role `ADMIN`; `401` nếu chưa xác thực; `403` với user thiếu quyền. |

Profile gồm `id`, `email`, `fullName`, `role`. Email ASCII tối đa 254 ký tự, tra không phân biệt hoa thường. Tên hiển thị tối đa 120 ký tự. Password đăng ký tối thiểu 12 code point và tối đa 72 byte UTF-8. Backend không cắt hoặc trim password. Các tuyến nhận JSON dùng `application/json`. Lỗi xác thực theo Problem Details với thông báo chung. Security filter gửi `WWW-Authenticate: Bearer` khi trả 401. Chuẩn hóa code và request ID toàn sản phẩm thuộc bước API sau.

Login và refresh trả `accessToken`, `refreshToken`, `tokenType` (luôn `Bearer`), `accessExpiresAt` và `refreshExpiresAt` (ISO 8601 UTC). Access là JWT HS256. Refresh là 32 byte ngẫu nhiên mã hóa Base64URL. Mặc định access 15 phút, phiên refresh 30 ngày từ lúc đăng nhập. Rotation giữ mốc hết hạn ban đầu. Phản hồi chứa token có `Cache-Control: no-store`. Swagger ở `local` và `test` công bố scheme `transioBearer`.

## React web và Admin Console

- Dùng cùng origin qua Vite proxy khi phát triển và Nginx khi mô phỏng. Backend không cấp CORS cho origin khác. Lưu cặp token trong bộ nhớ SPA; reload cần đăng nhập lại. Không ghi token vào `localStorage`, `sessionStorage`, IndexedDB hoặc telemetry.
- Không có cookie auth, servlet session hay Basic auth. Browser không tự đính kèm Bearer; endpoint public chỉ nhận JSON. CSRF filter tắt cho hợp đồng này. Nếu thêm lưu phiên bằng cookie, thiết kế cookie `HttpOnly`, `Secure`, `SameSite` và bổ sung bảo vệ CSRF trước khi bật cookie.
- Gom các lần refresh đang chờ vào một request cho mỗi phiên client. Chỉ thay token sau khi nhận đủ cặp. Nếu mất phản hồi sau khi backend đã rotate, gửi lại token cũ có thể thu hồi phiên; quay về đăng nhập. Sau logout xóa cặp token trong bộ nhớ. Nếu server chưa nhận logout vì mất kết nối, phiên phía server vẫn tồn tại đến khi được thu hồi hoặc hết hạn.
- Admin Console dùng cùng hợp đồng login và kiểm tra `GET /api/v1/admin/me`. Backend xác minh role từ DB. XSS vẫn có thể lấy hoặc sử dụng token trong bộ nhớ; giữ origin tin cậy và giới hạn script khi triển khai UI.

## Electron

- Main process gọi cùng API qua HTTPS khi vận hành; HTTP chỉ dùng cho loopback local. Giữ cặp token trong bộ nhớ của main process và tuần tự hóa refresh. Renderer chỉ nhận kết quả thao tác đã định kiểu, chẳng hạn profile và trạng thái đăng nhập.
- Không chuyển token hay signing key qua IPC. Giới hạn bridge theo tác vụ, kiểm tra sender và từ chối redirect ngoài origin cấu hình. Nếu cần giữ phiên qua restart sau này, đánh giá kho thông tin xác thực của hệ điều hành và trường hợp mã hóa không khả dụng. Phase 2.2 chưa thay đổi preload, main process hay UI.

## Quản trị khóa và phiên

Chỉ server nhận khóa HS256. V2 lưu role `OWNER`, ánh xạ thành `ADMIN` ở API. Startup cấp tối đa một OWNER qua cấu hình backend; email đã thuộc USER sẽ gây xung đột. Trạng thái `LOCKED` được kiểm tra khi đăng nhập, refresh và xác thực access. Phase 2.3 bổ sung khóa/mở khóa cho owner và giữ hợp đồng Auth hiện có.

Đổi khóa HS256 vô hiệu access JWT cũ; refresh còn hợp lệ vẫn có thể phát access mới. Thu hồi phiên khi cần vô hiệu cả refresh. Hạn giữ dữ liệu dọn token, giới hạn chống brute-force và xác thực kết nối WebSocket đang hoạt động là phần còn lại trước khi mở rộng sử dụng.

## API người dùng — Phase 2.3

Các endpoint đều dùng Bearer. API `/users/me` xác định chủ sở hữu từ phiên đăng nhập. Client không cần gửi ID người dùng.

| Method và path | Payload | Kết quả |
| --- | --- | --- |
| `GET /api/v1/users/me` | — | `200` với `id`, `email`, `fullName`, `role`, cùng cấu trúc với `/auth/me`. |
| `PATCH /api/v1/users/me` | `{"fullName":"Nguyễn An"}` | `200` với hồ sơ mới. Tên tối đa 120 ký tự theo Bean Validation, không trắng hoặc chứa ký tự điều khiển. Server bỏ khoảng trắng đầu/cuối trước khi lưu. |
| `GET /api/v1/users/me/preferences` | — | `200` với lựa chọn hiệu lực, kể cả tài khoản chưa có hàng settings. |
| `PUT /api/v1/users/me/preferences` | JSON preferences | `200` với lựa chọn mới. PUT thay toàn bộ; thuộc tính bỏ qua hoặc null quay về mặc định. `{}` đặt lại toàn bộ. |
| `PATCH /api/v1/admin/users/{id}/status` | `{"status":"LOCKED"}` hoặc `{"status":"ACTIVE"}` | Chỉ owner. `200` với `id`, `status`. Khi khóa, mọi phiên còn hiệu lực bị thu hồi cùng transaction. Mở khóa cho phép đăng nhập lại; phiên cũ vẫn bị thu hồi. |

Lỗi dùng Problem Details. `400` cho payload sai, thuộc tính ngoài hợp đồng, ngôn ngữ sai hoặc ID quản trị sai định dạng; `401` cho phiên thiếu hoặc không hợp lệ; `403` cho user thường gọi tuyến Admin hoặc gọi tuyến người dùng theo ID chưa được cung cấp; `404` khi owner gửi ID account không tồn tại; `409` khi cố đổi trạng thái tài khoản owner; `415` với media type không hỗ trợ. Response hồ sơ và preferences có `Cache-Control: no-store`.

| Trường preferences | Giá trị và mặc định |
| --- | --- |
| `defaultSourceLanguage`, `defaultTargetLanguage`, `interfaceLanguage` | Mã BCP 47 có ngôn ngữ cụ thể, dài tối đa 63 ký tự, chuẩn hóa kiểu `en-US` hoặc `vi-VN`. Nguồn và đích phải khác sau chuẩn hóa khi cùng được đặt. Field chưa đặt được bỏ khỏi response. Module lưu lựa chọn; catalog ngôn ngữ khả dụng do client hoặc tính năng tương ứng quyết định. |
| `theme` | `SYSTEM` (mặc định), `LIGHT`, `DARK`. |
| `liveMeetingBox` | `alwaysOnTop` boolean (mặc định `true`), `compactMode` boolean (mặc định `false`), `opacityPercent` số nguyên 1–100 (mặc định `100`). |

Ví dụ PowerShell với backend local đã cấu hình theo README. Dùng tài khoản đã đăng ký và giữ token trong phiên terminal hiện tại:

```powershell
$transioBase = 'http://127.0.0.1:8080/api/v1'
$transioLogin = @{
    email = Read-Host 'Email đã đăng ký'
    password = [System.Net.NetworkCredential]::new('', (Read-Host 'Mật khẩu' -AsSecureString)).Password
}
$transioTokens = Invoke-RestMethod "$transioBase/auth/login" -Method Post -ContentType 'application/json' -Body ($transioLogin | ConvertTo-Json -Compress)
Remove-Variable transioLogin
$transioHeaders = @{ Authorization = "Bearer $($transioTokens.accessToken)" }

Invoke-RestMethod "$transioBase/users/me" -Headers $transioHeaders
Invoke-RestMethod "$transioBase/users/me" -Method Patch -Headers $transioHeaders -ContentType 'application/json; charset=utf-8' -Body '{"fullName":"Nguyễn An"}'
Invoke-RestMethod "$transioBase/users/me/preferences" -Method Put -Headers $transioHeaders -ContentType 'application/json' -Body '{
    "defaultSourceLanguage":"en", "defaultTargetLanguage":"vi",
    "interfaceLanguage":"vi-VN", "theme":"DARK",
    "liveMeetingBox":{"alwaysOnTop":true,"compactMode":false,"opacityPercent":85}
}'
Invoke-RestMethod "$transioBase/users/me/preferences" -Headers $transioHeaders
```

Để thử lifecycle, đăng nhập riêng bằng tài khoản owner đã bootstrap. Dùng Bearer của owner và ID user thường với `PATCH /api/v1/admin/users/<id>/status`. Swagger hiển thị các endpoint trong `local` và `test`.

[Thiết lập backend](../../README.md) · [Bài học xác thực](../learning/02-02-authentication-jwt.md) · [Bài học quản lý người dùng](../learning/02-03-user-management.md)

## Usage và quota — Phase 2.5

`GET /api/v1/users/me/usage` nhận access Bearer và trả `200` cùng danh sách metric của chính caller. Mỗi hàng có `metric`, `periodStart`, `periodEnd` theo UTC, `used`, `reserved`, `limit`, `remaining` và `warning`. `limit` và `remaining` null khi metric chưa được đặt trần. Response dùng `Cache-Control: no-store`; thiếu hoặc hết hiệu lực phiên trả `401`.

```powershell
Invoke-RestMethod "$transioBase/users/me/usage" -Headers $transioHeaders
```

[Đơn vị, cấu hình và nhất quán dữ liệu](../architecture/QUOTA_AND_BUDGET.md)

## File riêng tư — Phase 2.6

Gửi `Authorization: Bearer <access-token>` trên mỗi request. API lấy chủ sở hữu từ phiên JWT. Client không truyền owner, key MinIO hoặc trạng thái.

| Phương thức | Route | Kết quả |
| --- | --- | --- |
| POST | `/api/v1/files` | `multipart/form-data`, trường `file`. Trả 201, `Location` và metadata. |
| GET | `/api/v1/files/{id}` | 200 và metadata của file đang sẵn sàng. |
| GET | `/api/v1/files/{id}/content` | 200, stream attachment qua API. |
| DELETE | `/api/v1/files/{id}` | 204 khi đã xóa hoặc xóa lặp. 202 khi đã ẩn và thao tác vật lý còn chờ retry. |

Metadata gồm `id`, `filename`, `contentType`, `sizeBytes`, `sha256` (64 ký tự hex), `createdAt` và `expiresAt` (ISO 8601 UTC hoặc `null` nếu đã gắn với nghiệp vụ). DOCX, SRT và TXT UTF-8 có giới hạn mặc định 20.000.000 byte/file. Lỗi 400 khi tên hoặc nội dung sai, 401 khi JWT không hợp lệ, 404 khi không nằm trong quyền sở hữu hoặc đang ở trạng thái ẩn, 409 khi xóa file đã gắn, 413 khi quá lớn, 415 khi extension ngoài danh sách và 503 khi storage không khả dụng. Lỗi riêng của Storage trả Problem Details với trường `code`.

```powershell
# Đặt biến TRANSIO_ACCESS_TOKEN bằng access token của phiên local đã đăng nhập
$api = 'http://127.0.0.1:8080/api/v1/files'
$hdr = "Authorization: Bearer $env:TRANSIO_ACCESS_TOKEN"
$uploaded = curl.exe -fsS -H $hdr -F 'file=@source.txt' $api | ConvertFrom-Json
curl.exe -fsS -H $hdr "$api/$($uploaded.id)"
curl.exe -fsS -H $hdr -o source-copy.txt "$api/$($uploaded.id)/content"
curl.exe -fsS -H $hdr -X DELETE "$api/$($uploaded.id)"
```

Web và Electron gửi multipart có đúng trường `file`, kiểm tra status và đọc attachment từ backend. Lấy metadata ngay sau upload để biết hạn staging. [Cấu hình và quy trình phục hồi](../architecture/STORAGE_MODULE.md)
