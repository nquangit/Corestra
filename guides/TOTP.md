# TOTP (mã 2FA theo thời gian)

Corestra sinh mã TOTP (RFC 6238) ngay lúc gửi request, từ secret lưu trong Auth Profile hoặc bất kỳ biến nào. Không gọi dịch vụ ngoài.

## 1. Lưu secret

Trong **Authentication > Auth Profiles**, mở profile → tab **TOTP** → chuột phải **Add TOTP secret**:

| Cột | Giá trị |
| --- | --- |
| Key | ví dụ `otp` |
| Secret | Base32 (`JBSW Y3DP EHPK 3PXP`, không phân biệt hoa/thường, bỏ qua khoảng trắng/`-`/`=`) hoặc nguyên URI `otpauth://totp/...?secret=...&digits=8&period=30&algorithm=SHA256` từ QR code |
| Current code | Mã hiện tại + số giây còn lại; chỉ tính khi tab đang mở |

Copy nhanh: chọn dòng rồi **Ctrl+C** (hoặc chuột phải **Copy code**) để copy mã hiện tại; **Ctrl+Shift+C** (chuột phải **Copy placeholder**) copy `{{totp:credentials.<key>}}`. Trên macOS dùng Cmd. Mã được tính lại đúng lúc copy (không bao giờ copy secret); thông báo nhỏ cạnh con trỏ cho biết còn bao nhiêu giây, và nếu chỉ còn ≤3 giây thì mã vẫn được copy kèm cảnh báo.

Nhập từ QR code: chuột phải **Import QR image…** (PNG/JPEG/GIF/BMP), hoặc chọn bảng rồi **Ctrl+V** khi clipboard đang có ảnh chụp màn hình QR. Nội dung QR được đưa vào cột Secret của dòng đang chọn (không chọn dòng nào thì thêm dòng mới, key lấy theo issuer). Secret Base32 trần trong QR cũng được nhận. Nội dung khác (ví dụ QR thanh toán, link) được hiện nguyên văn trong ô chọn-để-copy kèm cảnh báo "không phải TOTP secret" và **không bao giờ được lưu**; dòng đang chọn giữ nguyên secret cũ. Đọc QR bất kỳ trong flow thì dùng transform `qrDecode`.

Dưới bảng có phần **inspector** cho dòng đang chọn: issuer, account, số chữ số, chu kỳ, thuật toán đọc từ URI; secret Base32 trần thì hiện "Base32 secret"; secret sai thì hiện lỗi. Inspector không bao giờ hiện secret.

Khi lưu, secret mới/sửa được chuẩn hoá thành URI `otpauth://` và nằm trong credentials của profile (`credentials.otp`). Secret sai định dạng bị từ chối ngay khi lưu; giá trị cũ không bị sửa thì được giữ nguyên. Export đã sanitize luôn redact mọi giá trị `otpauth://` và các key như `otp`, `totp`, `otpSecret`, `mfaSecret` (cả trong Data Profile).

Mặc định: 6 chữ số, chu kỳ 30 giây, SHA1. Hỗ trợ 6–8 chữ số, SHA1/SHA256/SHA512. `otpauth://hotp` (theo counter) không được hỗ trợ.

Lấy secret tự động trong flow: nếu response bước bật MFA trả QR dạng ảnh hoặc field Base64/`data:image/png;base64,...`, thêm Extract Rule đọc field đó với transform `qrDecode` (hoặc `base64Decode` → `qrDecode`) rồi lưu vào biến, ví dụ `credentials.otp`. `qrDecode` trả đúng text trong QR, không kiểm tra có phải otpauth hay không.

## 2. Dùng mã: ba cách tương đương

**a. Placeholder `{{totp:key}}`** (gọn nhất), trong Inject Rule kiểu `TEMPLATE`:

```text
Value template: {{totp:credentials.otp}}
```

`{{totp:key}}` đọc secret từ biến mà nơi đó nhìn thấy:

| Nơi dùng | Secret lấy từ | Ví dụ |
| --- | --- | --- |
| Auth Provider login/refresh flow (Flowise) | tab TOTP / Credentials của Auth Profile | `{{totp:credentials.otp}}` |
| Flowise / Manual Testing | biến runtime, Run Context, Auth Profile được chọn | `{{totp:credentials.otp}}`, `{{totp:otp}}` |
| Access Testing template | Data Profile hoặc env (không phải credentials) | `{{totp:data.otpSecret}}` |
| Session Handler injection | giá trị trong session state | `{{totp:session.otp}}` |

Trường hợp 2FA thường gặp là bước login: đặt inject rule `{{totp:credentials.otp}}` trong login flow của Auth Provider. Secret trong tab TOTP **không** hiện ra ở scope `auth.*` của Access Testing hay Session Handler. Watch chưa hỗ trợ `{{totp:...}}`.

**b. Transform `totp`** trên Inject Rule:

```text
Value source: VARIABLE
Variable key: credentials.otp
Transforms:   totp
```

Ghi đè tham số: `totp:8` (8 chữ số), `totp::60` (chu kỳ 60 s), `totp:6:30:SHA256`. Ô trống giữ giá trị từ URI/mặc định. Manual Testing: `{{otp|totp}}`.

**c. Profile TOTP** (mục 1) chỉ là nơi lưu và xem trước; request luôn dùng a hoặc b.

## 3. Lấy mã nhanh khi test tay

Nhấn **Ctrl+Alt+O** ở bất kỳ cửa sổ nào của Burp (Repeater, Proxy, dialog, tab Corestra…) hoặc chuột phải → **Corestra → Copy TOTP code**. Popup hiện ngay tại con trỏ, liệt kê mọi secret TOTP của các Auth Profile dạng `Profile (role) · key`, kèm mã hiện tại và số giây còn lại, tự cập nhật mỗi giây.

- Gõ để lọc, ↑↓ để chọn, **Enter** hoặc click: mã được tính lại đúng lúc chọn và copy vào clipboard; thông báo nhỏ cho biết còn bao nhiêu giây (≤3 giây thì vẫn copy kèm cảnh báo).
- Submenu chuột phải hiển thị mã tại lúc mở menu (khi click vẫn tính lại), cuối menu có **Live picker…** mở popup tự cập nhật.
- Đổi phím tắt ở **Project > Extension** (ô *TOTP codes*), để trống để tắt. Phím này hoạt động trong mọi cửa sổ Burp, không chỉ message editor.

Muốn gửi mã trong request ở Repeater mà không copy tay: viết `{{totp:credentials.otp}}` vào request và gửi qua session (xem [Send with session](SEND_WITH_SESSION.md), mục *Viết template ngay trong Repeater*).

## 4. Giới hạn cố ý

- **Không dùng `totp` trong Extract Rule** (Flowise lẫn Session Handler): biến extract được lưu lại, mã sẽ hết hạn trước khi dùng. Editor từ chối lưu; rule cũ/import có `totp` sẽ báo lỗi lúc chạy.
- **Mỗi mã chỉ dùng được một lần** (RFC 6238 §5.2: server từ chối mã đã dùng). Gửi Repeater chục lần trong cùng 30 giây, hoặc Session Handler vừa login lại bằng mã đó, thì chỉ lần đầu thành công. Vì vậy, khi mã của secret đã được gửi (hoặc copy bằng Ctrl+Alt+O) trong cửa sổ hiện tại, Corestra chờ sang mã kế tiếp rồi mới gửi (Repeater sẽ chờ tối đa ~30 giây), ghi chú ở **Extensions > Corestra > Output**. Race run của Access Testing và các màn preview không chờ. Muốn cố tình gửi lại cùng một mã (test OTP replay), tắt **Project > Extension > TOTP: wait for a fresh code…**.
- Mã được tính tại thời điểm render request. Nếu đồng hồ máy chạy Burp lệch với server, mã sẽ bị từ chối dù secret đúng. Cách xử lý: đồng bộ giờ hệ thống, hoặc bật **Project > Extension > TOTP: correct for target clock skew…** (mặc định tắt). Khi bật, Corestra đọc thụ động header `Date` của mọi response mà Burp nhận (không gửi thêm request nào). Độ lệch được tính riêng cho từng host, lấy median của 5 mẫu gần nhất, mỗi mẫu có hiệu lực 30 phút. Response từ cache (có header `Age`) và độ lệch trên 10 phút bị bỏ qua. Khi một host lệch từ 5 giây trở lên, mã gửi tới host đó được tính theo giờ server. Cơ chế chờ mã mới ở trên cũng chạy theo giờ đã chỉnh này. **Extensions > Corestra > Output** ghi một dòng khi độ lệch của một host bắt đầu được áp dụng hoặc thay đổi. Preview, transform tester và Ctrl+Alt+O không biết host đích nên vẫn dùng giờ máy. Chỉ nên bật khi thật sự bị lệch giờ: nếu các backend sau load balancer lệch giờ nhau, hoặc header `Date` sai trong khi đồng hồ của server kiểm tra TOTP vẫn đúng, thì việc chỉnh giờ lại làm hỏng những mã đang đúng.
- Log/diagnostic chỉ nêu tên biến, không bao giờ in secret.
