# Shadow replay: gửi lại live traffic dưới tên actor khác

View **Shadow** (thanh icon bên phải, icon hai người) gửi lại các request bạn duyệt qua Burp dưới tên các actor khác rồi đặt response cạnh nhau, giống Autorize nhưng dùng Auth Profile của Corestra. Mặc định tính năng **tắt**.

## 1. Cài đặt (tab Settings)

| Mục | Ý nghĩa |
| --- | --- |
| Replay as | Các Auth Profile dùng để gửi lại (tối đa 12, theo thứ tự cột). Profile **Anonymous** của một Auth Provider gửi request sau khi xoá auth, thêm bằng nút **Add Anonymous ▾** |
| Traffic from | Tool nguồn. Mặc định chỉ **Proxy** |
| Scope | **Burp's target scope** hoặc danh sách host (`*.example.com` khớp cả `example.com` và mọi subdomain) |
| Methods | Mặc định GET, HEAD, OPTIONS. Tick POST/PUT/PATCH/DELETE sẽ hỏi lại: mỗi request của method đó bị gửi lại một lần cho **mỗi** actor và có thể tạo/sửa/xoá dữ liệu |
| Skip extensions / content types | Bỏ qua static asset theo đuôi file và theo prefix `Content-Type` của response |
| Compare | Ignore rule khi so body (định dạng của Manual Testing Compare; built-in luôn áp dụng: timestamp, request id, CSRF) |
| Throttle | Cùng method + path template + body chỉ gửi lại một lần trong cửa sổ (id trong path và giá trị query không tính); kích thước hàng đợi (đầy thì bỏ request mới và đếm); số request chạy cùng lúc; thời gian chờ giữa hai lần gửi tới cùng host |

Nhấn **Save** (hoặc Ctrl+S). Khi còn thay đổi chưa lưu, view hiện **Not saved**; **Revert** bỏ thay đổi. Sau đó bật công tắc **Shadow replay** và duyệt ứng dụng.

## 2. Mỗi lần gửi lại làm gì

1. Đăng nhập actor nếu state thiếu hoặc hết hạn (giống Access Testing, `AuthManager.ensureAuth`). Đăng nhập lỗi → ô của actor là `!` kèm lý do.
2. Xoá identity đã bắt được: các tên header/cookie/query mà provider sẽ set, các tên trong state của actor và các tên phổ biến (`Authorization`, `X-Api-Key`, cookie session…). Xoá luôn `X-Corestra-User` và `X-PwnFox-Color`.
3. Áp auth của actor: rule của provider, header/cookie thủ công, AWS SigV4 ký sau cùng. Anonymous chỉ xoá. Nếu body đổi (vd. xoá `access_token` trong form), `Content-Length` được tính lại.
4. Gửi thẳng qua Burp (không qua Proxy Pipeline), đánh dấu là traffic của Corestra: Session Handler, Auto Trigger, Watch và chính Shadow không xử lý lại; Logger hiện là traffic Extensions.

Token CSRF trong request vẫn là của user gốc: khi bật POST/PUT/PATCH/DELETE, 403/419 có thể do CSRF chứ không phải do phân quyền.

Live traffic không bao giờ bị sửa hay làm chậm: handler của Shadow đăng ký sau cùng, chỉ đọc exchange cuối rồi đưa vào hàng đợi.

## 3. Đọc kết quả (tab Results)

Mỗi dòng là một request gốc (mới nhất ở trên): method, URL, status · length gốc, rồi một cột cho mỗi actor:

| Ký hiệu | Nghĩa |
| --- | --- |
| `=` | Cùng status và body bằng nhau sau ignore rule |
| `≈` | Cùng nhóm status (2xx, 4xx…), body khác |
| `≠` | Khác nhóm status |
| `!` | Không gửi được (lý do ở tooltip và dòng chi tiết) |
| `…` | Đang chờ |

**Không có verdict tự động** và không tạo Burp issue: `=` ở một user lẽ ra không được xem dữ liệu là chỗ bạn cần kiểm tra. Bộ lọc: host, actor, **Only same as original**. Chọn dòng để xem request/response gốc và của actor đang chọn cạnh nhau trong editor của Burp. Chuột phải: **Send to Repeater…** (bản gốc hoặc request của bất kỳ actor nào), **Send to Manual Testing…**, **Remove**, **Clear all**.

Thanh trên cùng hiện số request đang chờ, đang chạy, đã gửi lại và đã bỏ; **Pause/Resume** tạm dừng (request vẫn nằm trong hàng đợi). Số trên icon = số dòng mới kể từ lần cuối bạn mở view.

## 4. Giới hạn

- Chỉ trong bộ nhớ: tối đa 1.000 dòng và 64 MB, dòng cũ nhất bị xoá trước; mỗi body lưu tối đa 256 KB (cột length vẫn là kích thước đầy đủ). Kết quả không lưu vào project; cài đặt lưu cùng project settings (export/import mang theo; import luôn để Shadow ở trạng thái tắt và preview cảnh báo khi file bật method ngoài GET/HEAD/OPTIONS hoặc tool ngoài Proxy).
- Request HTTP/2 được gửi lại với dòng request `HTTP/2` như Flowise; hãy kiểm tra trong Logger nếu target chỉ nhận HTTP/2.
- Mỗi lần gửi lại là một request thật tới target: giữ method an toàn trừ khi bạn chắc chắn.
- Response `401` kèm `WWW-Authenticate: Basic`/`NTLM`/`Negotiate` (hay gặp khi gửi lại dưới Anonymous) làm Burp bật hộp thoại "Authentication required" và luồng gửi đứng chờ tới khi đóng hộp thoại (Shadow kẹt ở "running N"). Trước khi replay dưới actor khác, bỏ tick **Burp > Settings > Network > HTTP > Platform authentication > Prompt for credentials on platform authentication failure**, hoặc chọn không hỏi lại cho host đó. Montoya không có tuỳ chọn theo request để tắt hộp thoại này.
