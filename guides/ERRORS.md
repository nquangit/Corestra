# Tab Errors

Tab **Errors** (nằm trước Project) gom mọi lỗi runtime của Corestra về một chỗ, để lỗi xảy ra
trên traffic live hoặc tác vụ nền không bị lẫn trong output của Burp.

## Những gì được ghi

| Area | Ví dụ |
| --- | --- |
| Flowise / Manual Testing | Flow chạy thất bại (tên flow + lý do, gồm tên step lỗi) |
| Auth | Flow login/setup của Auth Provider hoặc scenario thất bại |
| Auto Trigger | Request live bị chặn vì thiếu input/session, step "stop-at" đã bị xoá |
| Session | Template request còn biến chưa resolve, request bị dừng, re-auth theo lịch thất bại |
| Global Retry | Gửi lại request thất bại |
| Watch | Lỗi probe trước/sau Repeater |
| Hotkeys | Burp từ chối đăng ký phím tắt |
| Storage | Dữ liệu đã lưu không đọc được và được chuyển sang key `*.quarantine` |

Không ghi: thông báo thông tin, và lỗi nhập liệu (vẫn hiện trong hộp thoại như cũ). Lỗi vẫn
được ghi vào extension error output của Burp như trước.

## Cách dùng

- Cột: giờ `HH:mm:ss.SSS`, area, nguồn (flow › step, tên profile/provider), thông điệp, **×N**.
  Lỗi giống hệt nhau liên tiếp gộp thành một dòng, tăng số đếm và cập nhật giờ.
- Lọc theo **Area** hoặc ô **Search**; chọn một dòng để xem toàn văn kèm ngày giờ đầy đủ (và lần
  đầu xuất hiện nếu lặp lại) ở khung bên dưới.
- Tiêu đề tab hiện số lỗi mới từ lần mở tab gần nhất, ví dụ `Errors (3)`.
- Thông điệp lỗi dùng tên (flow, step, profile, provider), không hiện ID; mục đã bị xoá hiện là
  `(deleted)`.

## Giới hạn

Chỉ giữ trong bộ nhớ: tối đa 2.000 dòng mới nhất, mỗi thông điệp tối đa 16 KB, không lưu vào
project và mất khi unload extension. **Clear** xoá toàn bộ.
