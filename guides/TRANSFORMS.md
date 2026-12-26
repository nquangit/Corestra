# Inject template và biến đổi giá trị

## 1. Gắn refresh token vào header Bearer

Trong **Flowise**, chọn request refresh token rồi tạo **Inject Rule**:

| Trường | Giá trị |
| --- | --- |
| Target | `REQUEST_HEADER` |
| Selector | `Authorization` |
| Value source | `TEMPLATE` |
| Value template | `Bearer {{auth.refreshToken}}` |
| Write strategy | `OVERWRITE` |
| Transforms | Để trống |

Bạn có thể nhập `Bearer `, chọn `auth.refreshToken` ở **Variable key**, rồi nhấn **Insert selected variable**. Placeholder được chèn tại con trỏ, hoặc thay phần đang bôi chọn. Dropdown vẫn gợi ý biến từ các extractor trước request, Auth Profiles và Data Profiles; cũng có thể nhập key riêng.

Nếu state chứa `refreshToken = abc123`, header gửi đi là:

```http
Authorization: Bearer abc123
```

Auth Provider chạy refresh flow với state của actor đang sử dụng. Login flow nên extract token thuần vào `refreshToken`; khi tiêu thụ state trong refresh flow, dùng `auth.refreshToken`. Injection của Auth Provider dành cho target request không thay thế việc cấu hình Inject Rule trong request refresh này.

Khi chạy thủ công, chọn actor ở nút **Context ▾** trên toolbar Flowise; profile cần có state `refreshToken`. Hoặc cung cấp biến mẫu `auth.refreshToken=abc123` trong custom variables. Một extractor trước request trong cùng flow cũng có thể cung cấp biến, với đúng tên key của nó.

## 2. Ba nguồn giá trị

| Value source | Cách nhập | Kết quả |
| --- | --- | --- |
| `VARIABLE` | `auth.refreshToken` | Đọc nguyên giá trị của một key; không nhập `{{...}}` |
| `STATIC` | `Bearer fixed-token` | Giữ nguyên văn bản, không render placeholder |
| `TEMPLATE` | `Bearer {{auth.refreshToken}}` | Kết hợp văn bản cố định và giá trị runtime |

Template hỗ trợ nhiều placeholder, ví dụ `{{credentials.username}}:{{data.accountId}}`, và biến không có scope nếu extractor đã tạo đúng key đó, ví dụ `{{token}}`. Key phân biệt hoa/thường. Khoảng trắng bao quanh key trong `{{ auth.refreshToken }}` được bỏ qua; khoảng trắng trong key không hợp lệ.

Không có hàm hay biểu thức trong placeholder, trừ `{{totp:key}}` sinh mã TOTP từ secret trong `key` (xem [TOTP](TOTP.md)) và các giá trị động `{{runtime.*}}` (mục 6). Template không render đệ quy: nếu giá trị biến chứa `{{other}}`, chuỗi đó được giữ nguyên. Muốn đưa dấu `{{...}}` ra nguyên văn, dùng `STATIC`.

Placeholder trống, thiếu dấu đóng, dấu đóng dư hoặc lồng nhau bị từ chối khi lưu/import. Nếu thiếu bất kỳ biến nào lúc chạy, cả rule bị bỏ qua, target được giữ nguyên và log có diagnostic nêu key bị thiếu. Quy tắc này không tự hủy toàn bộ flow; hãy kiểm tra Run Context và log nếu header chưa được thay.

## 3. Transform chạy lúc nào?

- **Extract Rule**: đọc dữ liệu → chạy từng transform → lưu vào biến.
- **Inject Rule**: lấy giá trị từ VARIABLE/STATIC/TEMPLATE → chạy từng transform → ghi vào request.

Đối với ảnh/file binary, chọn **BODY_RAW** để lấy nguyên byte, sau đó thêm các transform theo từng bước. Ví dụ PNG: `base64Encode` → `prefix:data:image/png;base64,`. Extractor không encode sẵn. `base64Encode` dùng byte gốc nếu đầu vào là raw, hoặc byte UTF-8 nếu đầu vào là text. `BODY_TEXT` rồi `base64Encode` chỉ phù hợp với text, không bảo đảm giữ nguyên binary. Xem [hướng dẫn raw body và chuỗi transform](BINARY_BODY.md).

Mỗi dòng là một operation, chạy từ trên xuống. Transforms của inject áp dụng lên **toàn bộ giá trị sau render**, không áp dụng riêng từng placeholder.

Ví dụ giữ token thuần trong Auth State và chỉ thêm Bearer tại inject:

```text
Value source: VARIABLE
Variable key: auth.refreshToken
Transforms: prefix:Bearer <một dấu cách cuối dòng>
```

Phần `<một dấu cách cuối dòng>` ở trên là chú thích; không nhập nguyên văn. Nhấn **Add Bearer prefix** để chèn đúng `prefix:Bearer `, gồm dấu cách cuối dòng. Cách TEMPLATE ở phần 1 dễ nhìn hơn cho trường hợp này.

Raw bytes được giữ trong chuỗi transform đến khi chuyển sang text bằng `base64Encode`, `hexEncode` hoặc `decodeText[:CHARSET]`. Trước bước đó, `substring` cắt theo **vị trí byte**; sau bước đó, nó cắt theo vị trí trong chuỗi Java. Các phép text như `trim`, `prefix`, `replaceRegex` phải đặt sau conversion. `decodeText` mặc định dùng UTF-8, hoặc charset được chỉ định như `decodeText:ISO-8859-1`; dữ liệu không hợp lệ báo lỗi, không tự thay byte bằng ký tự `�`.

Biến execution hiện lưu chuỗi. Vì vậy `BODY_RAW` không có conversion cuối cùng sẽ báo lỗi; Corestra không giả lập binary bằng một chuỗi text. Extract Rule editor kiểm tra thứ tự kiểu dữ liệu trước khi lưu; độ dài và nội dung thực tế được kiểm tra lúc chạy/test.

## 4. Danh sách cú pháp đầy đủ

Tên operation không phân biệt hoa/thường. Các đối số là văn bản nguyên dạng, không đặt trong dấu nháy.

| Cú pháp | Ý nghĩa | Ví dụ input → output |
| --- | --- | --- |
| `trim` | Bỏ khoảng trắng hai đầu | `  abc  ` → `abc` |
| `lowercase` hoặc `lower` | Chuyển chữ thường | `AbC` → `abc` |
| `uppercase` hoặc `upper` | Chuyển chữ hoa | `AbC` → `ABC` |
| `urlEncode` | UTF-8, kiểu form URL encoding | `a b+c` → `a+b%2Bc` |
| `urlDecode` | Giải mã kiểu form; `+` thành dấu cách | `a+b%2Bc` → `a b+c` |
| `base64Encode` | Raw bytes → Base64 chuẩn; text được encode bằng UTF-8 | `abc` → `YWJj` |
| `base64Decode` | Decode Base64 chuẩn thành text UTF-8 | `YWJj` → `abc` |
| `hexEncode` | Raw bytes → hex; text dùng UTF-8 | bytes `00 ff` → `00ff` |
| `decodeText[:CHARSET]` | Raw bytes → text theo charset, mặc định UTF-8, strict | bytes `61 62 63` → `abc` |
| `substring:START` | Lấy từ vị trí START đến hết | `substring:2` trên `abcdef` → `cdef` |
| `substring:START:END` | START bắt đầu từ 0, END không lấy vào | `substring:1:4` trên `abcdef` → `bcd` |
| `prefix:TEXT` | Thêm TEXT vào đầu | `prefix:id-` trên `123` → `id-123` |
| `suffix:TEXT` | Thêm TEXT vào cuối | `suffix:-ok` trên `123` → `123-ok` |
| `stripPrefix:TEXT` | Bỏ một prefix nếu khớp đúng | `stripPrefix:id-` trên `id-123` → `123` |
| `stripSuffix:TEXT` | Bỏ một suffix nếu khớp đúng | `stripSuffix:-ok` trên `123-ok` → `123` |
| `replaceRegex:PATTERN=>REPLACEMENT` | Java regex, thay mọi match | `replaceRegex:user-(\d+)=>id:$1` trên `user-123` → `id:123` |
| `urlOrigin` / `urlHost` / `urlPort` / `urlPath` | Tách URL tuyệt đối http(s); origin bỏ port mặc định, path giữ `?query`, bỏ fragment | `urlOrigin` trên `https://a.test:443/x?y=1` → `https://a.test`; `urlPath` → `/x?y=1` |
| `totp[:DIGITS[:PERIOD[:ALGORITHM]]]` | Secret Base32 hoặc `otpauth://` URI → mã TOTP hiện tại. **Chỉ dùng ở Inject Rule**; Extract Rule từ chối | `totp`, `totp:8`, `totp::60`, `totp:6:30:SHA256` → `287082` |
| `md5`, `sha1`, `sha256`, `sha512`, `crc32` | Checksum của raw bytes hoặc text UTF-8 → hex chữ thường | `sha256` trên `abc` → `ba7816bf…15ad`; `crc32` trên `abc` → `352441c2` |
| `hmac:ALG:KEY`, `hmacBase64:ALG:KEY` | HMAC (ALG `md5`/`sha1`/`sha256`/`sha384`/`sha512`) của raw bytes hoặc text UTF-8 → hex / Base64. KEY là phần còn lại (được chứa `:`); ở Inject Rule KEY có thể là placeholder | `hmac:sha256:Jefe` trên `what do ya want for nothing?` → `5bdcc146…3843`; `hmac:sha256:{{credentials.api_secret}}` |
| `pkceS256` | PKCE: code_verifier → code_challenge (Base64URL của SHA-256, không padding) | `dBjftJeZ…jXk` → `E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM` |
| `base64UrlEncode`, `base64UrlDecode` | Base64URL (không padding khi encode; decode nhận cả có/không padding) | `?>` → `Pz4` |
| `jwtHeader`, `jwtPayload` | Giải mã phần header / payload của JWT thành JSON, **không** kiểm tra chữ ký | `eyJhbGciOi…` → `{"sub":"alice",…}` |
| `jwtClaim:PATH` | Đọc một claim trong payload; object/array trả JSON | `jwtClaim:sub`, `jwtClaim:realm_access.roles[0]` |
| `qrDecode`, `qrDecode:all` | Đọc QR code từ ảnh (raw bytes PNG/JPEG/GIF/BMP, `data:image/...;base64,...` hoặc Base64 thường) → đúng text trong QR (UTF-8), bất kể nội dung (otpauth, QR thanh toán, URL…). Nhiều QR: lấy cái đầu; `:all` trả mọi QR, mỗi dòng một cái. Không có QR → lỗi `no QR code found`. Raw bytes là text Base64 cũng được nhận. Giới hạn ảnh 10 MB và 4096×2048 pixel (đủ cho ảnh chụp màn hình 4K) | field `{"qr":"data:image/png;base64,iVBOR…"}` → `otpauth://totp/ACME:alice?secret=…`; `base64Decode` → `qrDecode` cũng được |
| `group:NAME` | Chạy transform group `NAME` của project (mục 6) | `group:jwt-payload` |
| `htmlDecode` | Giải mã HTML entity: `&amp; &lt; &gt; &quot; &#39; &apos; &nbsp;`, số thập phân `&#NN;` và hex `&#xHH;`. Entity lạ giữ nguyên. Theo HTML5: `&#0;`, surrogate, giá trị > U+10FFFF thành `�` (U+FFFD); 0x80–0x9F đổi theo windows-1252 (`&#146;` → `’`) | `&lt;b&gt;Tom&#39;s&lt;/b&gt;` → `<b>Tom's</b>` |
| `htmlEncode` | Escape `& < > " '` thành entity | `<a href="x">` → `&lt;a href=&quot;x&quot;&gt;` |
| `jsonEscape` | Escape phần thân của một chuỗi JSON (không kèm dấu nháy hai đầu) | `say "hi"` + xuống dòng → `say \"hi\"\n` |
| `jsonUnescape` | Ngược lại: giải escape thân chuỗi JSON, gồm `\uXXXX` và surrogate pair. Escape sai báo lỗi | `café 😀` → `café 😀` |
| `unicodeUnescape` | Đổi `\uXXXX` và `\xHH` trong text bất kỳ thành ký tự. Một chuỗi `\xHH` liền nhau được giải như byte UTF-8 (không hợp lệ thì mỗi byte là một ký tự Latin-1). `\\` và các backslash khác giữ nguyên | `\u0041\x42\n` → `AB\n`; `\xE2\x80\x99` → `’`; `C:\\x86` giữ nguyên |
| `gunzip` | Giải nén gzip trên **raw bytes** → raw bytes (tối đa 16 MiB) | `base64Decode` → `gunzip` → `decodeText` |
| `inflate`, `inflate:raw` | Giải nén deflate có header zlib (`inflate`) hoặc deflate thô (`inflate:raw`) trên raw bytes → raw bytes (tối đa 16 MiB) | `base64Decode` → `inflate:raw` → `decodeText` |

Giải nén: `gunzip`/`inflate` cần raw bytes, lấy từ `BODY_RAW` hoặc từ `base64Decode`/`base64UrlDecode` đặt **ngay trước**. Kết quả vẫn là raw bytes, nên phải kết thúc bằng `decodeText[:CHARSET]`, `base64Encode` hoặc `hexEncode`. Ví dụ cookie chứa JSON nén gzip rồi Base64: `base64Decode` → `gunzip` → `decodeText`; body response gzip lấy bằng `BODY_RAW`: `gunzip` → `decodeText`; SAMLRequest dạng redirect: `urlDecode` → `base64Decode` → `inflate:raw` → `decodeText`. Dữ liệu hỏng hoặc vượt 16 MiB sau khi giải nén (chống zip bomb) báo lỗi. Nếu `base64Decode` đứng trước một phép text khác thì vẫn ra text UTF-8 như cũ.

Ví dụ text: lấy token trong `<input value="a&amp;b">` bằng REGEX rồi `htmlDecode` → `a&b`; chèn giá trị vào giữa một chuỗi JSON trong body bằng REGEX_REPLACEMENT thì thêm `jsonEscape` để dấu `"` và xuống dòng không làm vỡ JSON; giá trị lấy từ JavaScript dạng `<div>` thì dùng `unicodeUnescape` → `<div>`.

`stripPrefix`/`stripSuffix` phân biệt hoa/thường; không khớp thì giữ nguyên. Substring trên text dùng vị trí ký tự UTF-16 của Java; trên raw body dùng vị trí byte. END có thể bỏ trống (`substring:2:`); index âm, START > END hoặc END vượt độ dài là lỗi.

URL encoding ở đây là kiểu form, không phải encode toàn bộ URL. Query/form injectors đã tự URL-encode giá trị; chỉ thêm `urlEncode` khi endpoint thực sự cần thêm một lớp encoding. `base64Encode`/`base64Decode` là Base64 chuẩn; JWT và PKCE dùng Base64URL (`base64UrlEncode`/`base64UrlDecode`).

Đối số transform trong **Inject Rule** được render placeholder trước khi chạy, nên khóa HMAC có thể lấy từ biến: `hmac:sha256:{{credentials.api_secret}}`. Biến thiếu thì rule bị bỏ qua như template thiếu biến. Lỗi transform HMAC không in khóa ra diagnostic. Ví dụ chữ ký API: rule 1 inject header `X-Timestamp` = `{{runtime.epoch}}`; rule 2 inject header `X-Signature` từ template `{{runtime.epoch}}GET/api/orders` (chế độ TEMPLATE) với transform `hmac:sha256:{{credentials.api_secret}}`. Trong một lần gửi, mọi rule nhận cùng giá trị `{{runtime.epoch}}`, nên timestamp trong header và trong chữ ký khớp nhau.

PKCE: dùng `{{pkce.challenge}}` ở bước authorize (kèm `code_challenge_method=S256`) và `{{pkce.verifier}}` ở bước token. Corestra sinh một code_verifier ngẫu nhiên (43 ký tự Base64URL, 256 bit) cho **mỗi lần chạy flow**: mọi step trong cùng lần chạy nhận cùng verifier; lần login/retry/flow được trigger sau có verifier mới. Dùng được trong flow Flowise, auth flow của Auth Provider và Session Handler, Auto Trigger và Manual Testing (chạy cả authorize lẫn token trong cùng một lần Run). Không dùng được trong request Repeater (mỗi lần gửi là một lần riêng). Cần verifier cố định thì vẫn có thể lưu làm credential và dùng transform `pkceS256`.

Regex dùng cú pháp Java. `$1`, `$2` là capture group trong replacement; separator là `=>` đầu tiên. Trong UI nhập `\d`, không phải `\\d` như trong Java string. Đối số prefix/suffix không giải mã escape: `\s` sẽ là hai ký tự nguyên văn.

Khoảng trắng **cuối dòng** trong đối số được giữ nguyên khi lưu và chạy. `prefix:Bearer ` khác `prefix:Bearer`; `stripPrefix:Bearer ` bỏ cả dấu cách. Dấu nháy cũng là ký tự nguyên văn: `prefix:"Bearer "` sẽ thêm cả dấu nháy. Những dấu cách đầu dòng dùng để căn lề được bỏ qua.

## 5. Thử trước khi chạy

Trong cả Extract Rule và Inject Rule, nhấn **Syntax & test…**:

1. Xem danh sách operation và cú pháp.
2. Nhập **Sample input**.
3. Nhấn **Test current transforms** để chạy chain đang có trong rule editor.
4. Xem **Transformed output**, độ dài kết quả hoặc lỗi cụ thể.

Tester chỉ dùng mẫu bạn nhập, không gửi HTTP request và không đăng nhập. Khi test inject dùng TEMPLATE, sample là giá trị **sau render**, ví dụ `Bearer abc123`.

## 6. Transform group và giá trị động

### Transform group

Một chuỗi transform dùng lặp lại ở nhiều rule (ví dụ `stripPrefix:Bearer ` → `base64Decode` → `replaceRegex:...`) có thể lưu một lần cho cả project:

1. Trong rule editor, viết các dòng transform như bình thường.
2. Nhấn **Groups ▾ > Save these lines as group…**, đặt tên (chữ, số, `.`, `_`, `-`).
3. Các dòng được gom thành group; rule hiện tại chỉ còn một dòng `group:NAME`.
4. Ở rule khác: **Groups ▾ > Insert group**, hoặc gõ `group:NAME`. Dùng được cả trong ô Transforms của Session Handler và trong Manual Testing (`{{key|group:NAME}}`).

Sửa group thì mọi rule dùng nó đổi theo. Quản lý ở **Groups ▾ > Manage groups…** hoặc **Project > Transform groups** (chuột phải: tạo, sửa kèm tester, nhân bản, copy reference, xóa). Group có thể gọi group khác (tối đa 5 tầng, không cho vòng lặp). Group không tồn tại làm rule lỗi, thông báo có tên group. `totp` nằm trong group vẫn bị Extract Rule từ chối.

Group lưu trong Burp project và đi kèm **Export Project**, không đi kèm export từng flow. Rule tham chiếu group theo tên, nên đổi tên hoặc xóa group sẽ làm các tham chiếu cũ lỗi.

### Giá trị động `{{runtime.*}}`

Sinh ra đúng lúc gửi request. Dùng được trong Inject template của Flowise, request của Manual Testing, template Access Testing, và request Repeater gửi qua session.

| Placeholder | Giá trị |
| --- | --- |
| `{{runtime.uuid}}` | UUID v4 ngẫu nhiên |
| `{{runtime.timestamp}}` / `{{runtime.epoch}}` | Epoch mili giây / giây |
| `{{runtime.isoTime}}` | Thời gian UTC dạng ISO-8601 |
| `{{runtime.nonce}}` | 16 byte ngẫu nhiên, Base64URL |
| `{{runtime.randomAlnum}}`, `{{runtime.randomAlnum.N}}` | N chữ/số ngẫu nhiên (mặc định 16) |
| `{{runtime.randomHex.N}}`, `{{runtime.randomDigits.N}}` | N ký tự hex / chữ số (N ≤ 256) |
| `{{runtime.randomInt.MIN.MAX}}` | Số nguyên trong khoảng MIN..MAX |

Cùng một placeholder lặp lại trong một request nhận cùng một giá trị (UUID ở header và body khớp nhau). Cần giá trị khác nhau thì thêm nhãn: `{{runtime.uuid.a}}`, `{{runtime.uuid.b}}`. Ví dụ email không trùng cho setup flow: `user+{{runtime.randomAlnum.6}}@example.test`. Trong Repeater, **Ctrl+Alt+V** liệt kê sẵn các giá trị này.

### Biến của một profile cụ thể `{{profile.*}}`

`{{profile.<tên>.<key>}}` đọc thẳng giá trị đang lưu của profile có tên đó, dù request đang dùng session nào (hoặc không dùng session nào). Một request có thể lấy giá trị của nhiều user cùng lúc.

| Viết | Đọc từ |
| --- | --- |
| `{{profile.alice.auth.token}}`, `{{profile.alice.auth.header.X-Csrf}}`, `{{profile.alice.auth.cookie.sid}}` | state của Auth Profile "Alice" |
| `{{profile.alice.credentials.password}}`, `{{totp:profile.alice.credentials.otp}}` | credentials của Auth Profile "Alice" |
| `{{profile.alice-card.data.cardId}}` | Data Profile "Alice card" |
| `{{profile.api.session.token}}` | Session Profile standalone "api" |

- **Tên**: viết thường, bỏ dấu, mọi ký tự khác chữ và số thành `-` (`Alice (VIP)` → `alice-vip`). Đổi tên profile thì phải sửa placeholder. Hai profile cùng loại trùng tên thì báo lỗi, Corestra không tự chọn.
- **Chỉ đọc**: không tự đăng nhập và không ghi ngược. Session đã hết hạn vẫn được dùng, kèm một dòng WARN trong **Log**.
- **Thiếu giá trị thì không gửi**: Flowise và Manual Testing dừng step; Repeater, Intruder và Proxy nhận response `503` của Corestra ghi rõ lý do.
- Pipe transform dùng như bình thường: `{{profile.alice.auth.token|urlEncode}}`.
- **Ctrl+Alt+V** trong Repeater > **Any profile** liệt kê sẵn; ô chọn biến của Inject Rule có nhóm *Profile (any session)*.

Nơi áp dụng (**Project > Variables**, lưu theo project):

| Nơi | Mặc định |
| --- | --- |
| Flowise (Inject Rule, Target Rule), Manual Testing, Inject Rule của Auto Trigger | Luôn bật |
| Repeater, Intruder | Bật; không cần session nào khớp |
| Proxy | **Tắt**. Khi bật, chỉ điền cho host trong Burp target scope hoặc trong danh sách host bạn nhập |
| Access Testing, flow đăng nhập của Auth Provider | Không hỗ trợ; step dừng và báo lỗi |

**Proxy: một công tắc tổng.** **Render variables in Proxy traffic** quyết định mọi `{{biến}}` trong request của Proxy, không chỉ `{{profile.…}}`: tắt (mặc định) thì tất cả được gửi nguyên văn. Khi bật, chọn tiếp bên dưới:

- **Render**: loại nào được điền: **Profile**, **Credentials**, **Auth**, **Session**, **Runtime** (mặc định là tất cả). `{{totp:credentials.otp}}` tính là Credentials. `{{profile.alice.credentials.password}}` cần cả Profile lẫn Credentials.
- **Only for**: Burp target scope, hoặc danh sách host.

Injection rule không bị ảnh hưởng: session của profile khớp vẫn được gắn vào request Proxy. Trừ `{{profile.…}}`, các biến khác vẫn cần một session xử lý request đó.

Proxy dành cho app, script hoặc tool gửi qua Burp. Mọi trang web hay app đi qua proxy đều có thể tự viết placeholder để xin giá trị, nên hãy giữ danh sách host thật hẹp. Placeholder bị mã hoá thành `%7B%7B…%7D%7D` trong URL hoặc form vẫn được nhận ra và giá trị được mã hoá phần trăm khi điền. Proxy history hiển thị request gốc với placeholder; xem request thật đã gửi ở **Logger**.

View **Sessions** trên rail có công tắc nhanh **Variables in Proxy**, và báo khi Proxy vừa gặp một placeholder mà không điền, kèm lý do. Tắt **Live session handling** cũng dừng điền trong Repeater, Intruder và Proxy. Import project (Replace) luôn đưa phần Proxy về tắt.

### Pipe transform ngay trong placeholder

Viết transform ngay trong placeholder bằng dấu `|`, áp dụng theo thứ tự sau khi lấy giá trị. Dùng được ở mọi nơi có placeholder: request Repeater gửi qua session, Manual Testing, Inject template của Flowise và template Access Testing.

| Viết | Gửi đi |
| --- | --- |
| `{{runtime.randomHex.16\|uppercase}}` | `9F3A0C1BD27E4A55` |
| `{{credentials.password\|urlEncode}}` | `P%40ss%21` |
| `{{session.token\|prefix:Bearer }}` | `Bearer eyJ…` |
| `{{runtime.uuid\|sha256\|substring:0:12}}` | 12 ký tự đầu của SHA-256 |
| `{{credentials.user\|group:SignedUser}}` | chạy transform group của project |

- Mọi transform trong bảng cú pháp ở mục 4 đều dùng được, kể cả `group:NAME`.
- Khoảng trắng quanh tên transform được bỏ qua; tham số giữ nguyên khoảng trắng (`prefix:Bearer ` có dấu cách cuối). Cần ký tự `|` trong tham số thì viết `\|`.
- Placeholder lặp lại vẫn dùng chung một giá trị gốc rồi mới transform, nên `{{runtime.uuid}}` và `{{runtime.uuid|uppercase}}` trong cùng request là cùng một UUID.
- Transform sai tên hoặc lỗi được xử lý như biến thiếu: Repeater để nguyên placeholder trong request và ghi "left unresolved" vào **Extensions > Corestra > Output**; Flowise và Manual Testing dừng, báo lỗi theo tên biến; Access báo `TRANSFORM_FAILED` và chặn template. Thông báo lỗi không chứa giá trị.

### Ép kiểu JSON: `number`, `bool`, `json`

Placeholder chiếm trọn một chuỗi JSON và kết thúc bằng một trong ba transform này sẽ được gửi **không có nháy kép**. Template vẫn là JSON hợp lệ (chế độ Pretty của Burp hiển thị bình thường), còn request gửi đi mang đúng kiểu dữ liệu.

| Viết trong template | Gửi đi |
| --- | --- |
| `"userId": "{{data.id\|number}}"` | `"userId": 1024` |
| `"admin": "{{data.admin\|bool}}"` | `"admin": true` |
| `"filter": "{{data.f\|json}}"` | `"filter": {"a":[1]}` |
| `"id": "{{data.raw\|substring:0:4\|number}}"` | kết hợp được với transform khác |

- Giá trị được kiểm tra trước khi gửi: `number` phải là số JSON, `bool` chỉ nhận `true`/`false`, `json` phải parse được. Sai thì báo lỗi và không gửi (Repeater để nguyên placeholder như biến thiếu).
- Ở nơi khác (query, header, giữa một chuỗi dài) ba transform này chỉ kiểm tra rồi trả nguyên giá trị.
- Rule JSON path có transform chain kết thúc bằng `number`/`bool`/`json` ghi đúng kiểu đó, kể cả khi field đang là chuỗi hoặc chưa có. Không có ép kiểu thì rule giữ kiểu của giá trị cũ.
- Chuyển flow sang Manual Testing: Corestra tự chọn ép kiểu theo field gốc (số → `|number`, boolean → `|bool`, object/mảng → `|json`, chuỗi → `|jsonEscape`).
- Suggest/Analyze của Flowise hiện mỗi gợi ý dạng *giá trị hiện tại → `{{biến}}` = giá trị mới* và tự thêm ép kiểu khi field là số/boolean.

Nếu một transform lỗi (unknown operation, regex/Base64 sai, substring vượt giới hạn…), toàn bộ extract/inject rule bị bỏ qua với diagnostic chỉ rõ operation và vị trí. Giá trị trung gian không được inject/lưu vào biến. Một chain đúng cú pháp vẫn có thể lỗi với dữ liệu runtime có độ dài hoặc định dạng khác mẫu.

Để tránh `Bearer Bearer ...`, giữ token thuần trong state hoặc bỏ một prefix bằng `stripPrefix:Bearer ` trước khi thêm prefix mới. Thứ tự ví dụ:

```text
trim
stripPrefix:Bearer 
prefix:Bearer 
```

Hai dòng cuối trong ví dụ có một dấu cách sau `Bearer`.

Trong **Syntax & test…**, chọn **Sample type: Raw bytes (hex)** để nhập mẫu byte như `89 50 4e 47 00 ff` và kiểm tra chuỗi transform. Chọn **Text** khi muốn kiểm tra các transform text như trước. **Test extraction** trong Extract Rule dùng response đã lưu, nên phù hợp để kiểm tra trực tiếp dữ liệu ảnh.
