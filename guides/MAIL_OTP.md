# Đọc OTP hoặc magic link từ mail catcher

Nhiều ứng dụng gửi OTP hoặc link đăng nhập qua email. Trong môi trường test có thể cho ứng dụng gửi mail vào một mail catcher chạy local (Mailpit, MailHog) rồi đọc mail bằng HTTP API của nó, ngay trong một flow Flowise. Không cần tính năng mới: chỉ là thêm một step gửi request tới mail catcher và extract bằng regex.

Chỉ dùng với mail catcher của bạn (local hoặc trong lab). Corestra không gọi dịch vụ bên ngoài.

## Mailpit

Mailpit (mặc định UI/API ở `http://localhost:8025`) có các endpoint:

| Việc | Request |
| --- | --- |
| Tìm mail theo người nhận, mới nhất trước | `GET /api/v1/search?query=to:alice@example.test` |
| Đọc một mail (JSON, có trường `Text` và `HTML`) | `GET /api/v1/message/{ID}` |
| Đọc mail mới nhất trong hộp thư | `GET /api/v1/message/latest` |
| Xoá toàn bộ mail | `DELETE /api/v1/messages` |

Trang `http://localhost:8025/api/v1/` của instance có tài liệu API đầy đủ cho đúng phiên bản bạn đang chạy.

## Flow mẫu: login có OTP qua email

1. **Step "Clear mailbox"** (tuỳ chọn): `DELETE http://localhost:8025/api/v1/messages`. Tránh đọc nhầm OTP cũ khi nhiều lần chạy nối tiếp.
2. **Step "Login"**: gửi username/password tới ứng dụng như bình thường. Ứng dụng gửi OTP vào mail catcher.
3. **Step "Find OTP mail"**: `GET http://localhost:8025/api/v1/search?query=to:{{credentials.email}}` (inject query bằng TEMPLATE). Extract REGEX trên response body:
   `"ID":"([^"]+)"` → biến `mailId` (kết quả mới nhất đứng đầu nên match đầu tiên là mail mới nhất).
4. **Step "Read OTP"**: request gốc `GET http://localhost:8025/api/v1/message/latest`; inject rule **FULL_REGEX_REPLACEMENT**, pattern `/message/latest`, giá trị TEMPLATE `/message/{{mailId}}`, để thay ID vào request line. Extract REGEX:
   `"Text":"[^"]*?\b(\d{6})\b` → biến `otp` (sửa regex theo nội dung email thật, ví dụ `code: (\d{6})`).
   Magic link: `(https://app\.example\.test/magic\?token=[A-Za-z0-9_-]+)` rồi transform `jsonUnescape` nếu link nằm trong JSON có escape.
5. **Step "Verify OTP"**: gửi `{{otp}}` tới endpoint xác thực của ứng dụng.

Mail đến có thể trễ vài giây. Thêm vào step "Find OTP mail" một rule Condition/Action: nếu response body không chứa `"ID":"` thì **Sleep** 2 giây rồi **Retry** (tối đa vài lần).

Có thể dùng chính flow này làm login flow của Auth Provider hoặc standalone flow của Session Handler, nên Corestra tự đăng nhập lại kể cả khi ứng dụng yêu cầu OTP email.

## MailHog

MailHog (`http://localhost:8025`) có `GET /api/v2/search?kind=to&query=alice@example.test` (trả `messages` với `id`) và API v1 `GET /api/v1/messages/{id}` (mail kèm nội dung), `DELETE /api/v1/messages` (xoá tất cả). Tài liệu không nói rõ thứ tự kết quả và tên trường chứa nội dung mail, nên hãy gửi thử một request trong Repeater, xem JSON thật rồi viết regex theo đó. MailHog không còn được phát triển; ưu tiên Mailpit.

## Lưu ý

- Regex trên JSON: nội dung mail nằm trong chuỗi JSON nên xuống dòng là `\n`, dấu `"` là `\"`. Viết regex theo dạng đã escape, hoặc extract cả chuỗi rồi dùng transform để bỏ escape.
- Nhiều người dùng song song: tìm theo đúng địa chỉ người nhận (`to:`) thay vì `latest`, để không lấy nhầm OTP của actor khác.
- Không để mail catcher mở ra mạng ngoài: hộp thư chứa OTP và link đăng nhập.
