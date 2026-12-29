# 02.07 — Electron, audio capture và truyền PCM

## Biên tiến trình

Main process tạo cửa sổ Windows, quyết định có cấp nguồn thu và điều khiển overlay. Renderer hiển thị trạng thái, gọi MediaDevices rồi xử lý âm qua Web Audio. Preload là cầu nối chạy trong world cách ly. Nó chỉ công bố các hàm xin quyền thu một lần, hủy grant, thao tác overlay bằng enum và nghe sự kiện phục hồi chuột. Electron IPC kiểm tra sender và URL main frame. Module âm thanh phát triển tải asset từ scheme riêng và ứng dụng đóng gói có entry riêng. [main.cjs](../../desktop/prototype/main.cjs) · [preload.cjs](../../desktop/prototype/preload.cjs)

## Từ MediaStream đến bộ đệm

MediaStream gom các track có vòng đời riêng, chẳng hạn audio và video carrier. Audio sampling biến tín hiệu theo thời gian thành mẫu rời rạc. 48kHz là 48.000 mẫu mỗi giây mỗi kênh. AudioWorklet chạy thuật toán gọn trên luồng audio, tạo chunk PCM16 mono 20ms rồi chuyển ArrayBuffer. RMS là căn bậc hai trung bình bình phương, dùng đo mức tín hiệu mà không cần hiển thị hay lưu PCM. Credit giới hạn số chunk đang trên đường đến ACK, sequence làm lộ khoảng dữ liệu đã bỏ. [renderer.mjs](../../desktop/prototype/renderer.mjs) · [audio-worklet.js](../../desktop/prototype/audio-worklet.js) · [local-transport.mjs](../../desktop/prototype/local-transport.mjs)

## Câu hỏi bảo vệ

1. **Renderer có thể gọi lệnh tùy ý qua IPC không?** `preload.cjs` công bố đúng các hành động cố định. `handle` trong main xác minh sender/frame/URL, còn mỗi handler kiểm tra số lượng và enum tham số.
2. **Luồng mic khác loopback ra sao?** Renderer dùng `getUserMedia` chọn audio input, còn main cấp `audio:'loopback'` qua đường display của Electron. Với display, renderer dừng video track ngay sau khi nhận và chỉ đưa audio track vào graph.
3. **Vì sao dùng AudioWorklet để chia chunk?** Số mẫu tính từ sample rate của audio graph, nên timer UI không quyết định ranh giới PCM. 20ms ở 48kHz tạo 960 mẫu mono, hai byte mỗi mẫu ở PCM16.
4. **Khi receiver bị chậm hoặc ngắt thì sao?** Sender xử lý tối đa bốn tín chỉ. Khi hết credit worklet vẫn tăng sequence nhưng không enqueue thêm. Khi nối lại, khoảng cách sequence phản ánh chunk đã mất. Transport mẫu chỉ chạy trong cùng renderer.
5. **Tại sao bitrate và số kênh API có thể khác thiết bị?** `getSettings()` mô tả track; AudioContext có rate riêng và Web Audio có thể upmix/downmix. Worklet ghi rõ PCM mono. Cần adapter chuẩn hóa theo hợp đồng STT sau này.
6. **Khi nhấn Dừng, dữ liệu còn phát không?** `stop` dừng tất cả track, đóng AudioContext, đóng MessagePort và hủy timer. Promise xin nguồn trả muộn được phát hiện qua đối tượng capture hiện hành, rồi track trả muộn cũng bị đóng.
7. **Làm sao lấy lại chuột trong overlay xuyên click?** `setIgnoreMouseEvents` được đảo bởi timer main 8 giây. Main đăng ký shortcut khi khả dụng. Hai đường phục hồi không phụ thuộc renderer nhận một cú click.
8. **Loopback thành công có chứng minh Teams/Zoom hoạt động không?** Phép đo chỉ phản ánh endpoint Windows trong phiên thử. Việc bảo đảm audio của từng ứng dụng, tránh thông báo, chọn thiết bị và xử lý fullscreen đều cần ma trận kiểm thử riêng. [Ma trận khả thi](../architecture/AUDIO_CAPTURE_FEASIBILITY.md)
