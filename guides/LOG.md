# Log

View **Log** (thanh icon bên phải, nhóm Diagnostics, Ctrl+Alt+N) là log runtime duy nhất của Corestra: lỗi, cảnh báo và những gì
Corestra đã tự làm. Không còn gì ghi ra Extensions > Output/Errors của Burp.

## Mức log và chế độ debug

| Mức | Ghi gì |
| --- | --- |
| ERROR | Lỗi: flow chạy thất bại, request bị gửi đi **không có session** vì chèn session lỗi, Manual Testing bị từ chối gửi, scheduler lỗi |
| WARN | Cảnh báo: re-login thất bại, chèn session vào request kiểu logout, gửi lại thất bại, lỗi bị nuốt trên đường traffic |
| INFO | Hành động: failure rule khớp, re-login, gửi lại hoặc lý do không gửi, auth flow chạy (LOGIN/REFRESH/VALIDATE/keep-alive, ai kích hoạt, thời gian), lane Manual Testing bắt đầu/kết thúc, Global Retry gửi lại, Auto Trigger, Watch probe, scheduler, Access run |
| DEBUG | Chi tiết: Session Handler quyết định gì với **từng** request (chọn profile nào, vì sao bỏ qua, rule nào áp, generation, key live-extract), từng step của flow, stack trace |

**Record:** chọn mức thấp nhất được ghi (lưu trong preference của Burp, mặc định **Info**). Bật
**Debug** khi cần tái hiện lỗi rồi tắt đi, vì nó ghi mọi request.

## Khi giao diện Burp bị đứng

Nếu luồng giao diện bị giữ quá 0,5 giây, Log ghi một dòng (area Extension, nguồn **Burp UI**) khi Burp chạy lại:

- **WARN** `UI blocked 1.6 s · ChooserPopup.show (ChooserPopup.java:267)`: do Corestra, kèm tên hàm. Phần chi tiết có stack và khoá
  đang chờ; hãy chép dòng này khi báo lỗi.
- **DEBUG** `UI blocked 1.6 s, not by Corestra`: do Burp hoặc extension khác.

Đứng quá 10 giây thì có thêm một dòng "still blocked"; cùng một hàm lặp lại trong một phút được gộp. Log chỉ nằm trong bộ nhớ: nếu
phải tắt Burp khi đang đứng thì dòng này mất.

## Trace: từ hậu quả lần ra nguyên nhân

Mỗi chuỗi sự kiện có một trace id:

| Trace | Nguồn |
| --- | --- |
| `L-<message id>` | Một request sống của Burp (Proxy, Repeater, …) |
| `M-n` | Một lượt chạy Manual Testing (mọi lane của lượt đó) |
| `F-n` / `A-n` | Lượt chạy Flowise / Access Testing |
| `S-n` | Job của scheduler |
| `T-n` / `W-n` | Auto Trigger / Watch |

Việc do một sự kiện gây ra mang cùng trace: re-login do request `L-4821` kích hoạt, và auth flow
chạy bên trong nó, đều mang `L-4821`. Khi lane Manual Testing fail vì session đổi giữa chừng,
thông báo ghi luôn nguyên nhân, ví dụ
`Authentication changed during this flow …; cause: re-login triggered by REPEATER POST /api/logout (L-4821)`.

Chuột phải một dòng → **Show trace L-4821** lọc ra cả chuỗi; **Copy trace** chép cả chuỗi (cũ
trước, mới sau) thành văn bản để gửi đi. Bấm vào chip trace trên toolbar để bỏ lọc.

## Cách dùng

- Cột: giờ `HH:mm:ss.SSS`, mức, area, nguồn (flow › step, profile, actor), thông điệp, trace,
  **×N** (dòng giống hệt liên tiếp được gộp).
- Lọc bằng **Show** (mức), **Area**, **Search** (tìm cả trong chi tiết và trace) hoặc chip trace.
- Khung dưới hiện chi tiết: tool, method + URL, message id, profile/actor, rule khớp,
  generation, giá trị đã chèn. Giá trị hiện nguyên bản như mọi nơi khác trong UI.
- Chấm trên icon Log báo có ERROR + WARN mới từ lần mở gần nhất; tooltip ghi số lượng. INFO/DEBUG
  không làm tăng số đếm.

## Ví dụ: gói logout "tự bắn"

1. Bật Record = **Info** (mặc định). Chạy lại kịch bản.
2. Thấy dòng ERROR của Manual Testing: `… cause: re-login triggered by REPEATER POST /api/logout (L-4821)`.
3. Chuột phải → **Show trace L-4821**: WARN "Session injected into logout-like request …", INFO
   "Failure rule '401' matched …", INFO "Ignored: … matched the ignore pattern; no re-login"
   (với quy tắc Live resend mặc định).
4. **Copy trace** nếu cần gửi cho người khác.

## Giới hạn

Chỉ giữ trong bộ nhớ: tối đa 5.000 dòng mới nhất, thông điệp tối đa 16 KB, chi tiết tối đa
32 KB; không lưu vào project, mất khi unload extension. **Clear** hỏi lại rồi xoá toàn bộ. Log không ghi
body request/response: xem chúng trong Logger/HTTP history của Burp.
