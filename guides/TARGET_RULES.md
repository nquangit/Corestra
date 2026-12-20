# Target rules (đổi đích gửi, Host và SNI)

Mỗi step Flowise gửi tới origin (scheme://host:port) đã capture. **Target rule** đổi nơi Burp thật
sự kết nối, header `Host` và TLS SNI, mà không phải capture lại request. Dùng khi:

- flow capture ở dev nhưng muốn chạy ở prod (hoặc ngược lại);
- step sau phải gửi tới một host hoặc URL do step trước trả về (presigned upload URL, node theo region);
- kết nối thẳng tới IP origin sau CDN mà vẫn giữ Host/SNI là tên miền;
- thử SNI khác Host (domain fronting, định tuyến của CDN, vhost).

Path, header khác (Origin, Referer…) vẫn sửa bằng inject rule như cũ (`FULL_REGEX_REPLACEMENT`,
`HEADER`); target rule chỉ lo **kết nối tới đâu, Host gì, SNI gì**.

## Hai tầng

| Tầng | Ở đâu | Áp cho |
| --- | --- | --- |
| Flow | ⚙ Flow settings → tab **Target** | Mọi step có host khớp **Match**, rule đầu tiên khớp thắng; bỏ step bằng **Exclude steps…** |
| Step | View **Target** trên thanh icon (step đang chọn) | Riêng step đó; **thắng** mọi rule của flow |

Trang Target của Flow settings: bảng rule ở trên, form của rule đang chọn ở dưới. **Exclude steps…**
mở danh sách **Steps using '…'** ngay dưới bảng (mỗi lần tick/bỏ tick lưu luôn, **Done** để đóng).

View Target của step: tick **Override the target for this step** để tạo rule riêng (khởi tạo từ rule
flow đang khớp hoặc origin đã capture) và sửa ngay trong view; bỏ tick sẽ hỏi **Use the flow target
instead?** rồi xoá rule riêng. Rule riêng bị tắt thì step dùng lại rule của flow.

Cả hai form tự lưu: ô text lưu khi rời ô hoặc nhấn Enter, combo/checkbox lưu ngay, chỉ khi rule hợp lệ
(cần tên). Dòng trạng thái báo **Saved · …** hoặc lỗi; preview cập nhật theo.

## Các trường

| Trường | Ý nghĩa |
| --- | --- |
| Match (chỉ tầng flow) | `*` = mọi host; glob không phân biệt hoa thường `*.dev.example.com`; có `:` thì so với `host:port` (`api.dev.example.com:8443`); `re:REGEX` khớp host (hoặc host:port), nhóm `$1`..`$9` dùng được ở các ô dưới |
| Connect to | Trống = giữ origin đã capture. Origin `https://api.example.com[:port]` hoặc URL đầy đủ. Thiếu scheme thì dùng scheme của template |
| Take path + query from the URL | Thay path của template bằng path + query của URL trong Connect to (presigned URL) |
| Host header | **Follow connect host** (mặc định), **Keep original** (Host đã capture), **Custom** |
| SNI | **Burp default** (= host kết nối), **Same as Host header**, **Custom**. Chỉ cho https |

Mọi ô được **render lúc gửi**: `{{var}}`, pipe `{{var | urlOrigin}}`, `{{totp:key}}`, và `$1` của
Match regex. Biến lấy từ chính lần chạy đó, nên giá trị step 3 extract ra dùng được ngay ở step 4.

Transform hỗ trợ tách URL: `urlOrigin`, `urlHost`, `urlPort`, `urlPath` (xem [Transforms](TRANSFORMS.md)).

## Ví dụ

**Dev → prod cả flow** (Flow settings → Target):
`Match = re:^(api|auth)\.dev\.example\.com$`, `Connect to = https://$1.example.com`, Host theo connect host.
Đổi lại về dev: tắt rule.

**Môi trường theo biến**: `Connect to = https://{{prodHost}}`, đặt `prodHost` trong tab Default variables.

**Step 3 tạo URL, step 4 PUT tới đó**: step 3 extract `uploadUrl`; chọn step 4 → view Target → tick **Override the target for this step** →
`Connect to = {{uploadUrl}}`, bật **Take path + query from the URL**.

**Kết nối IP sau CDN**: `Connect to = https://203.0.113.10`, Host **Custom** `shop.example.com`,
SNI **Same as Host header**.

**SNI khác Host**: Host Custom `api.example.com`, SNI Custom `cdn-front.example.net`.

## An toàn và giới hạn

- Render lỗi (thiếu biến, transform lỗi, URL sai, port ngoài 1–65535, giá trị có ký tự điều khiển
  như CR/LF) thì step **dừng trước khi gửi** với lỗi nêu tên biến. Không bao giờ âm thầm gửi về
  origin cũ. Thông báo lỗi không chứa giá trị.
- Target rule chạy **trước** inject rule: một inject rule `HEADER Host` viết tay vẫn thắng.
  Session Handler, Global Retry, Watch nhìn thấy host mới nên chọn đúng session/cooldown của môi trường đích.
- SNI tuỳ chỉnh cần send mode **Montoya**; với **Proxy pipeline** step bị từ chối và báo lỗi (Corestra
  không điều khiển được SNI phía upstream của Burp proxy).
- Global Retry gửi lại một response lỗi sẽ không giữ SNI tuỳ chỉnh (gửi lại qua Burp với SNI mặc định).
- Chưa kiểm chứng SNI tuỳ chỉnh với HTTP/2 trên mọi bản Burp; "Send to Repeater" không mang theo SNI.
- **Manual Testing không áp target rule**: ở đó dùng nút **Target…** của request.
- Áp dụng ở mọi đường chạy flow qua engine: Run / Run step, flow con, flow login/keep-alive của Auth
  Provider, Auto Trigger (step downstream; request live của Burp không bị đổi), Access Flow Target,
  scenario setup, teardown.

## Xem đã gửi đi đâu

- Flow Log: dòng tóm tắt có `Target Target rule "X": https://host:443 · Host … · SNI …`.
- Log: INFO `Step '…' retargeted by …` cho mỗi step đã gửi qua target rule; lỗi render là lỗi của step.

## Lưu trữ

Tầng flow lưu ở `rules.targetRules` (cùng `excludedSteps`), tầng step ở `targetRule` của step. Project
cũ mở bình thường. Export giữ nguyên target rule (không phải bí mật; đừng đặt secret literal vào đó).
