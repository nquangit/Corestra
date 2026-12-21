# Lưu bằng chứng flow vào Burp Organizer

Flow Log của Corestra chỉ nằm trong bộ nhớ và mất khi tắt Burp. Để giữ bằng chứng các case đã test, Corestra chép mỗi request mà một lần chạy **Flowise** hoặc **Manual Testing** đã gửi, kèm response, vào **Burp Organizer** của project. Organizer lưu trong file project, nên dữ liệu còn sau khi mở lại Burp, và **Burp Search** (cùng ô lọc của tab Organizer) tìm được theo Notes.

## Cái gì được ghi

- Chỉ các lần chạy do bạn bấm: nút Run flow / Run step / Run from here trên toolbar Flowise, và mọi lần chạy của Manual Testing (một request, một đoạn, cả flow, mọi actor). Flow con được trigger trong lần chạy đó cũng được ghi.
- Không ghi: flow login của Auth Provider, setup/teardown của Access Testing, flow chạy từ session rule của Burp, Auto Trigger trên traffic live. Render (chưa gửi) không ghi.
- Access Testing: không tự ghi. Muốn lưu evidence của một result thì chuột phải result ở **Results > Add to Organizer** (Notes `[Corestra Access #<key>] <row> · <actor> · run <id>`, key theo id của row; luôn gửi, bất kể công tắc của project).
- Request ghi vào là bản Corestra trao cho Burp: đã render biến, inject rule và session, nhưng **chưa** qua các extension nạp bên dưới Corestra (ví dụ extension mã hoá body). Response là response Corestra nhận được.
- Chỉ ghi khi có response. Request lỗi mạng/timeout không vào Organizer (vẫn có trong Flow Log và Logger).

## Tìm lại theo flow

Montoya API chưa cho extension tạo hay chọn collection, nên mọi item vào **Inbox**. Dòng đầu Notes có thẻ flow:

```
[Corestra Flowise #7c2e91ab] Checkout · Pay as user B · run 3f9a1c2e
```

- `#7c2e91ab` = 8 ký tự hex của SHA-256(`corestra:` + khu vực + `:` + id flow). Đổi tên flow giữ nguyên mã; Duplicate tạo flow id mới nên có mã mới; Flowise và Manual Testing không bao giờ trùng mã.
- Gõ `#7c2e91ab` vào Burp Search hoặc ô lọc của Organizer để thấy mọi lần chạy của flow đó; gõ `run 3f9a1c2e` để thấy một lần chạy. Bạn có thể tự tạo collection trong Organizer rồi kéo các item vào.
- Tool của item là "Extensions"; cột Time của Organizer để trống với item do extension tạo.

## Tắt theo project, theo flow, theo step

- **Project > Sending & evidence > Organizer evidence**: công tắc chung, **mặc định bật**. Lưu trong project (không theo Burp settings), nên mỗi project bật/tắt riêng và đi theo khi export/import project.
- **⚙ Flow settings**, dòng **Organizer log (steps without their own)**: `Full`, `Omit response body`, `Off` cho mọi step chưa đặt riêng.
- Chuột phải step → **Organizer log**: `Same as flow (…)`, `Full`, `Omit response body`, `Off`. Step đặt riêng thắng Flow settings. Step không ở mức Full có nhãn `Org: no body` / `Org: off` trên dòng step.
- `Omit response body` giữ request và header response, bỏ body; Notes có thêm dòng `[response body omitted: 2.4 MB image/png]`. Dùng cho step tải ảnh/file lớn.
- Mức `Off` hay tắt cả project vẫn gửi request như thường; request vẫn hiện trong **Logger** của Burp.

## Dung lượng

File project tăng xấp xỉ bằng số byte thô của request + response (Burp không nén). Ví dụ 1.000 lần chạy × 5 step × 8 KB ≈ 40 MB, cỡ Proxy history của một buổi test. Step trả ảnh/file lớn chạy lặp nhiều lần mới là thứ làm phình file: đặt `Omit response body` hoặc `Off` cho step đó.

## Lưu ý

- Project tạm (temporary project) và Burp Community không có file project: Organizer mất khi đóng Burp.
- Xoá item trong Organizer là việc của bạn; Corestra không đọc lại hay đồng bộ Organizer.
- Notes và request/response hiện nguyên giá trị (token, cookie). Khi chia sẻ file project, coi Organizer như Proxy history.
