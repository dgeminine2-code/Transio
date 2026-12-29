# Phase 2.7 — Khả thi thu âm trên Windows

## Phạm vi và cách chạy

Prototype phục vụ FR-APP-03/04/07 và thử trước luồng truyền của FR-APP-09. Phạm vi là overlay độc lập, nguồn mic/âm thanh hệ thống và kiểm tra đường xử lý cục bộ. Dùng `npm.cmd run audio:lab` từ `desktop`. Chọn nguồn, xác nhận phiên thử riêng với nguồn thật, rồi nhấn **Bắt đầu**. Với loopback, nút **Phát tiếng thử 2 giây** phát tín hiệu tổng hợp vào thiết bị phát hiện hành. Nhấn **Dừng** để đóng các track. Các chế độ tự động `npm.cmd run audio:smoke` và `npm.cmd run audio:smoke:mic` lần lượt dùng tín hiệu tổng hợp và thiết bị Chromium mô phỏng. Settings meeting thật, dịch, STT, lịch sử và màn hình Stitch thuộc phạm vi triển khai sau.

`desktop/prototype` có build riêng; NSIS chỉ lấy `dist/**`, `electron/**` và `package.json` của desktop. Phase 2.7 dùng Electron khóa ở **39.8.10**, Chromium runtime **142.0.7444.265**. [Cấu hình installer](../../desktop/electron-builder.yml) · [Electron v39.8.10](https://github.com/electron/electron/releases/tag/v39.8.10)

## Lựa chọn API và giới hạn

| Nguồn | Cơ chế prototype | Biên cần hiểu |
| --- | --- | --- |
| Microphone | `getUserMedia({audio, video:false})`. Danh sách `audioinput`, `deviceId: {exact: …}` khi đã chọn, hoặc thiết bị mặc định. | Chromium/Windows có thể ẩn tên hoặc định danh thiết bị trước khi cấp quyền. OS có thể từ chối hoặc không có thiết bị. Cấp phép riêng cho mic, camera luôn bị từ chối. |
| Âm thanh hệ thống | `getDisplayMedia({video:true,audio:true})`. Main chọn màn hình chính cho video carrier, cấp `audio:'loopback'` trên Windows; renderer dừng video track ngay khi nhận và chỉ xử lý audio. | Loopback lấy audio từ đầu phát Windows, kể cả âm thông báo và ứng dụng khác trên cùng endpoint. Đổi màn hình không chọn được app, speaker hay audio riêng của một cửa sổ. Driver, RDP, chuyển thiết bị và nội dung được bảo vệ cần kiểm tra riêng. |
| Video cửa sổ/app | `desktopCapturer.getSources` hỗ trợ nguồn video `window` hoặc `screen`; session có thể lấy audio từ một `WebFrameMain` do ứng dụng quản lý. | Không có kiểm chứng audio riêng của cửa sổ Teams, Zoom hoặc Discord. Native WASAPI process-loopback là API khác; chỉ cân nhắc sau khi có yêu cầu và kiểm thử bổ sung. |

Electron 39 báo yêu cầu sơ bộ của display capture là `media` với danh sách thiết bị vật lý rỗng. Main chỉ cho bước đó đi tiếp với grant loopback; bước `setDisplayMediaRequestHandler` còn xác minh gesture của Chromium, frame, origin, loại audio/video và màn hình. Mic yêu cầu chính xác một thiết bị audio. Preload bắt click Start thật và xác nhận checkbox trước khi cho phép IPC xin grant một lần. Local content đi qua scheme riêng, CSP hạn chế, sandbox và context isolation. Prototype giữ mặc định từ chối cho quyền khác. Windows Privacy Settings vẫn có thể chặn microphone theo máy/người dùng. [Session Electron 39.8.10](https://raw.githubusercontent.com/electron/electron/v39.8.10/docs/api/session.md) · [Luồng permission trong Electron 39.8.10](https://github.com/electron/electron/blob/v39.8.10/shell/browser/web_contents_permission_helper.cc) · [DesktopCapturer Electron 39.8.10](https://github.com/electron/electron/blob/v39.8.10/docs/api/desktop-capturer.md) · [Microsoft WASAPI loopback](https://learn.microsoft.com/en-us/windows/win32/coreaudio/loopback-recording) · [Microsoft process loopback](https://learn.microsoft.com/en-us/samples/microsoft/windows-classic-samples/applicationloopbackaudio-sample/) · [MediaDevices.getUserMedia](https://developer.mozilla.org/en-US/docs/Web/API/MediaDevices/getUserMedia)

## Đường PCM và phép đo

`MediaStream` cấp track cho `AudioContext`. `AudioWorkletProcessor` xử lý Float32, downmix trung bình các kênh, clamp, đổi PCM16 little-endian mono và gom 20ms theo sample rate thực tế của context. 48kHz tạo 960 mẫu hay 1.920 byte/chunk, tương đương 96.000 byte/giây mỗi nguồn chưa tính overhead. Metadata track và số kênh đầu vào AudioWorklet được ghi riêng vì runtime có thể resample hoặc đổi channel layout. AudioWorklet không đưa âm capture ra loa; chỉ nút phát tone độc lập tạo âm nghe được. [Renderer](../../desktop/prototype/renderer.mjs) · [AudioWorklet](../../desktop/prototype/audio-worklet.js) · [MDN AudioWorklet](https://developer.mozilla.org/en-US/docs/Web/API/AudioWorklet)

Phép đo truyền dùng hai đầu `MessageChannel` ở cùng renderer, chuyển quyền sở hữu buffer bằng transfer list, tối đa 4 chunk đang chờ. Đầu nhận trả ACK sau trễ mô phỏng 25ms. RTT gồm trễ mô phỏng và scheduler; không đại diện cho WebSocket, mạng hay độ trễ từ microphone tới phụ đề. Khi ngắt, dữ liệu đang chờ bị bỏ; AudioWorklet giữ đúng credit, tăng sequence khi bỏ chunk và hiện khoảng cách khi nối lại. Raw PCM chỉ ở RAM và không đi qua IPC main, file, log, API backend hoặc nhà cung cấp. [Local transport](../../desktop/prototype/local-transport.mjs) · [Smoke harness](../../desktop/prototype/smoke.cjs)

## Kết quả Windows thực tế

Windows 11 build 26300, registry báo 26H2. Lượt cuối chạy tuần tự loopback thật trong phiên riêng được đồng ý, mic mô phỏng và tín hiệu tổng hợp. Cả ba đạt. Loopback nhận đúng thành phần 523 Hz sau khi phát tone từ Chromium Electron. Biên độ đo trước khi phát khoảng 0,00000071, tăng lên 0,734 trong phép thử. Audio track còn hoạt động sau khi video track đã được dừng, và đóng khi nhấn Dừng. Lượt trước gặp `NotAllowedError` do chặn yêu cầu `media` sơ bộ của Electron 39; luồng hiện tại đã được chạy lại thành công.

| Nguồn | 20ms, PCM16 mono ở 48kHz | RTT nội bộ trung bình/cao nhất | Đỉnh hàng đợi khi đang nối | CPU / working set renderer |
| --- | --- | --- | --- | --- |
| Tín hiệu nội bộ | 1.920 byte, 104 ACK ở mốc đo | 26,15 / 27,4 ms | 2/4 chunk | 0,86% / 89,1 MiB |
| Mic mô phỏng Chromium | 1.920 byte, 109 ACK ở mốc đo | 26,07 / 27,7 ms | 2/4 chunk | 0,68% / 86,6 MiB |
| Loopback Windows thật | 1.920 byte, 135 ACK ở mốc đo | 26,06 / 32,8 ms | 2/4 chunk | 0,83% / 90,8 MiB |

Số ACK là tổng tích lũy tại thời điểm lấy mẫu, mỗi mode có thời lượng khác nhau. CPU và RAM là mẫu ngắn từ `app.getAppMetrics`, không phải benchmark dài hạn. Loopback lúc hoạt động có working set khoảng 143,3 MiB cho main, 214,7 MiB cho GPU và 78,1 MiB cho Audio Service. Khi chủ động ngắt kênh, ACK dừng; sau khi nối, ACK tiếp tục và có khoảng cách 42 chunk sequence ở lượt loopback, 43 ở mic mô phỏng, 48 ở nguồn tổng hợp. Cả ba kiểm tra được Stop và meter về 0.

| Bối cảnh | Trạng thái xác minh |
| --- | --- |
| Playback từ Chromium trong Electron | Đã phát và nhận tone tổng hợp qua loopback Windows. |
| Edge / Chrome độc lập | Chưa chạy phiên playback riêng. |
| Microphone vật lý và chọn giữa nhiều mic | Chưa thử. Consent phiên này chỉ áp dụng cho loopback thật, còn mic dùng fixture Chromium. |
| Google Meet | Chưa thử phiên họp. |
| Microsoft Teams | Chưa thử bản desktop hoặc web. |
| Zoom | Chưa thử phiên họp. |
| Discord | Chưa thử ứng dụng. |
| Chỉ âm thanh riêng của một cửa sổ/app | Chưa có chế độ xác minh. Loopback thu theo đầu phát, nên không thể dùng kết quả này để suy ra khả năng tách app. |

## Kiến trúc đề xuất cho Phase 5

- Mỗi nguồn có `streamId` riêng. Tái sử dụng capture adapter Electron và xử lý nền qua AudioWorklet. Cần đo hiện tượng vọng âm, nói chồng, chuyển Bluetooth/USB, gián đoạn do thiết bị/OS, CPU và tải song song. Đảm bảo Stop hoặc Pause ngừng thu và gửi.
- Chốt schema frame có version, session, stream, sequence và timestamp monotonic. Thử WSS có xác thực phiên và kiểm tra ownership, giới hạn message/tốc độ, quota trước khi gọi STT, lịch retry/backoff hữu hạn và báo rõ khoảng mất.
- Hợp đồng backend hiện tại `AiRequest.Speech` yêu cầu PCM16 LE mono 16kHz và tối đa 20 giây/mỗi request. Dùng resample có lọc chống răng cưa từ rate AudioContext, rồi gộp chunk theo yêu cầu adapter. Ở 16kHz, 20ms là 320 mẫu / 640 byte. Phase 2.7 chưa nối hợp đồng này, chưa đo WSS hay gửi âm tới STT. [AiRequest.java](../../backend/src/main/java/com/transio/ai/AiRequest.java)
- Đo latency thành các đoạn capture → frame → ACK → STT partial/final → overlay. Chốt chỉ tiêu theo thiết bị và mạng đại diện. Chỉ lưu transcript theo lựa chọn người dùng, tách ra khỏi raw PCM.
