# Nhập / xuất project và dữ liệu khôi phục

Trang **Project › Import / Export** và **Project › Danger Zone**.

## Xuất

- Combo **Secrets** áp dụng cho mọi phần (Flowise, Manual Testing, Authentication, Access Testing, Session Handler, Watch, settings) và cho cả **Export Flow(s)**:
  - *Full export*: giữ mọi giá trị (token, cookie, credential, key của transform `hmac`). Chỉ dùng trong nơi lưu trữ tin cậy.
  - *Sanitized export*: thay bí mật bằng `<redacted>`; key của `hmac:ALG:KEY` / `hmacBase64:ALG:KEY` (trong chuỗi transform, transform group và pipe `{{x | hmac:…}}`) cũng bị che, thuật toán được giữ.
  - *Exclude secrets*: bỏ hẳn bí mật và auth state.
- File được ghi ra file tạm rồi mới chuyển vào chỗ: ghi lỗi giữa chừng không để lại file dở.

## Nhập

**Import Project** và **Import Flow(s)** (nhận cả file project lẫn file chỉ có flow) mở màn hình xem trước, mỗi phần một dòng:

| Lựa chọn | Tác dụng |
|---|---|
| Keep | Giữ nguyên phần đó |
| Merge | Thêm mục mới, cập nhật mục cùng id |
| Replace | Các mục trong file thành toàn bộ phần đó |

- Mỗi dòng ghi rõ số mục mới / cập nhật / không đổi / bị xoá. Settings khi Merge: giữ send mode, proxy và các công tắc của bạn; gộp transform group, flow group và profile Global Retry theo tên/id.
- Phần không có trong file, hoặc không đọc được, hiện lý do và được giữ nguyên (không còn lặng lẽ dùng giá trị mặc định).
- File đã sanitize: giá trị `<redacted>` (hoặc bị làm rỗng) **không bao giờ** ghi đè giá trị thật của cùng mục ở máy bạn; màn hình xem trước đếm số giá trị được giữ và số giá trị vẫn `<redacted>` (mục mới) để bạn điền lại.
- Flow (Flowise hoặc Manual) trùng id nhưng nội dung khác được thêm thành bản sao với id mới; mọi tham chiếu tới nó trong file (action TRIGGER_FLOW, flow group, flow login/refresh/validate của Auth Provider, flow target của Access, flow login của Session Handler) đi theo bản sao. Flow giống hệt thì bỏ qua.
- Không nhập được khi Access Testing plan hoặc Manual Testing đang chạy.
- Trước khi ghi, Corestra lưu bản sao các phần sắp bị thay đổi: nút **Undo last import** đưa chúng về như trước (thay đổi làm sau đó trong các phần này sẽ mất). Nếu ghi lỗi giữa chừng, dữ liệu cũ được ghi lại ngay.

## Dữ liệu khôi phục (Danger Zone › Recovered data)

Khi Corestra không đọc được dữ liệu đã lưu (ví dụ do bản Corestra mới hơn ghi một giá trị bản này chưa biết), dữ liệu được chuyển sang chỗ riêng thay vì mất. Trường lạ từ bản mới hơn chỉ bị bỏ qua kèm cảnh báo trong Log, không còn gây cách ly cả tài liệu. Mỗi loại giữ bản mới nhất và 5 bản cũ hơn.

Chuột phải một dòng:

- **Restore…**: mở cùng màn hình xem trước nhập cho phần đó (Keep / Merge / Replace).
- **Export to file…**: lưu nguyên văn ra file.
- **Delete**: xoá bản sao (không khôi phục được).

Các loại không thuộc phần nào (lane, mark của Manual Testing, checkpoint trạng thái Auth Profile) chỉ xuất ra file hoặc xoá.
