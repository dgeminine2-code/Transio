# Phase 2.7 — Khả thi overlay Electron

Prototype phát triển mở `BrowserWindow` native Window riêng có thể đổi vị trí và kích thước. Thanh tiêu đề kéo bằng `-webkit-app-region: drag`; nút đóng nằm ở vùng `no-drag`. Logic overlay nhận tập hành động cố định ở main. Hiển thị Start/Stop và chỉ báo audio ở phần còn thấy trong compact. Các màn hình Stitch desktop là tham chiếu cho giao diện Phase 5; prototype có UI kỹ thuật riêng. [Main process](../../desktop/prototype/main.cjs) · [Cấu trúc và CSS](../../desktop/prototype/index.html) · [Ảnh Stitch đã xuất](../../design/stitch/desktop/live-meeting-box/README.md)

| Hành vi | Cách thực hiện và biên |
| --- | --- |
| Always-on-top | `setAlwaysOnTop`, đọc lại bằng `isAlwaysOnTop`. Phù hợp cửa sổ Windows thông thường hoặc borderless theo z-order. Không cam kết vượt secure desktop, UAC, game hoặc trình chiếu độc quyền fullscreen. |
| Kéo và resize | Frameless, vùng kéo trong thanh tiêu đề, bật native resize, có kích thước tối thiểu. Cần đo kéo thực, HiDPI và nhiều màn hình trước khi chốt hành vi. |
| Opacity | Hai mức 100% và 75% do main set; trạng thái được lấy từ API native. |
| Compact | 420 × 240, giữ bounds trước khi thu gọn; controls thu/dừng, meter và công tắc overlay vẫn hiển thị. |
| Xuyên chuột | `setIgnoreMouseEvents(true)` và tự bật lại sau 8 giây. Ctrl+Shift+F12 là đường phục hồi thêm khi đăng ký thành công. Nếu shortcut bị app khác giữ, timer vẫn hoạt động. Timer bị hủy khi cửa sổ đóng. |

Đường phục hồi chạy trong main, nên renderer không cần nhận click để bật lại. Smoke kiểm tra các thiết lập native, trạng thái compact, thực thi timer và nút tương tác sau phục hồi. Phép thử này chưa đo thao tác kéo vật lý, chưa kiểm tra sự kiện click ở cửa sổ bên dưới và chưa chạy phím tắt toàn cục từ một ứng dụng khác. Kiểm tra thủ công các đường này trên Windows 10/11, đa màn hình/scale khác nhau và luôn giữ nút Dừng hoặc shortcut dừng dễ truy cập trong UI Phase 5. [BrowserWindow Electron 39.8.10](https://raw.githubusercontent.com/electron/electron/v39.8.10/docs/api/browser-window.md) · [GlobalShortcut Electron](https://www.electronjs.org/docs/latest/api/global-shortcut)
