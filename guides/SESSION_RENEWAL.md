# Session mới nhưng request vẫn trả về trang đăng nhập

Session Handler làm mới authentication và inject những field đã được cấu hình. Nó
không tự tái tạo trang, form hoặc transaction context của ứng dụng sau một lần login.
Một request có cookie mới vẫn có thể chứa hidden field thuộc phiên trước. Riêng CSRF token có thể
tự cập nhật: xem [CSRF token tự cập nhật](#csrf-token-tự-cập-nhật).

## Dấu hiệu nhận biết

- Login lại thành công (cookie/token mới, trang đã đăng nhập), nhưng request action ngay sau
  đó vẫn bị 302 về trang login hoặc trang lỗi.
- Request action mang cookie mới nhưng hidden field (page ID, processor ID, session ID trong
  body hoặc Referer) vẫn lấy từ form được mở **trước** khi renew.
- Có cả POST 200 trả trang login/captcha lẫn POST 200 trả trang đã đăng nhập: HTTP 200 riêng
  lẻ không chứng minh login thành công.

Khi đó request đang trộn authentication mới với form context cũ.

## Kiểm chứng giả thuyết form context

1. Sau khi renew xong, mở lại trang chức năng bằng cùng session mới.
2. Lấy toàn bộ hidden field từ form vừa trả về, ví dụ `sessionId`, `pageId`,
   `processorState`, `processorId` và các field khác ứng dụng yêu cầu.
3. Dùng request kiểm tra phù hợp với các field mới và cùng cặp cookie của session đó.
4. Đối chiếu với request giữ processor ID cũ nhưng dùng cookie mới. Nếu trường hợp
   context mới chạy được, đó là bằng chứng mạnh hơn về ràng buộc form với session.

## Cấu hình flow cho ứng dụng có form context

Giữ hai trách nhiệm riêng để login flow vẫn dùng chung cho nhiều chức năng:

```text
Auth Provider: login/refresh → cookie, token, session ID, đầu vào điều hướng
Setup flow: mở trang chức năng bằng session hiện tại → hidden field mới
Target: inject hidden field từ setup cùng session → gửi action
```

Với **Access Testing**, dùng setup flow của row hoặc prefix trước target step trong
flow target. Setup sử dụng đúng Auth Profile của target; các giá trị form thuộc
`scenario.*`, thay vì dùng một processor ID chung trong auth state. Dùng scenario
mới khi cần; không tái sử dụng scenario lấy từ authentication trước renew.

Với **Proxy/Scanner**, có thể dùng auto-trigger trên step action:

1. Các step trước action mở lại trang cần kiểm tra, không login lại.
2. Extract hidden field từ response của trang mới. Bấm **Suggest** ở step action để Corestra tự tạo
   các rule này ([cách hoạt động](AUTH_RECIPES.md#3-bearer--cookie--csrf)); nếu tự viết regex, chọn Response/Body
   và capture group 1; dùng **Test regex** để kiểm tra đúng giá trị trong form.
3. Step action inject từng hidden field qua `REQUEST_FORM_FIELD`, chiến lược
   `OVERWRITE`, lấy biến do các prerequisite vừa extract.
4. Giới hạn trigger theo host, path, tool và dấu hiệu action trong body. Nhiều
   operation dùng chung một endpoint nên chỉ match path là chưa đủ.
5. Kiểm tra các request setup thực sự dùng session mới và bắt đầu điều hướng từ
   context hiện tại. Request GET đã capture từ trang cũ có thể chứa page ID cũ;
   chỉ thay session ID trong URL vẫn chưa đủ.

Trong **Auto Trigger Flow**, có thể chọn **Auth Profile** để cung cấp credentials
và các biến `auth.*` hiện có cho prerequisite. Chọn profile không tự login, không
tự tạo page/processor context và không tự đồng bộ lựa chọn với Session Handler.
Nếu bật kế thừa session, chọn actor phù hợp với session của request khởi đầu.
Giữ bước mở lại trang để extract context mới; không dùng lại processor ID chỉ vì
cookie/token còn hợp lệ. **Check inputs…** phát hiện key thiếu; input còn thiếu
khi chạy sẽ dừng trước khi gửi bước cần nó. Xem
[Auto Trigger inputs và các trường hợp None](AUTO_TRIGGER_INPUTS.md).

## CSRF token tự cập nhật

Corestra nhớ CSRF token mà session của từng user nhận được và điền vào request kế tiếp của session đó, không
cần setup flow. Áp dụng cho traffic live qua Session Handler và Manual Testing. Mặc định tắt.

**Cài đặt:**

1. Mở drawer Auth Provider → **Live traffic** → **CSRF tokens**, bật **Keep CSRF tokens fresh**.
2. Xem **Token fields**: tên field hoặc header mang token trong request. Tên phổ biến có sẵn (**Add common names**
   thêm lại chúng); app dùng tên riêng thì gõ thêm. Tên field phân biệt hoa thường, tên header thì không.
3. Nhấn Ctrl+S.
4. Dùng đúng session đó mở trang có token, hoặc chạy step trả về token, rồi mới gửi request. Trong Repeater: gửi GET trang
   đó với header `X-Corestra-User: Alice` (hoặc Ctrl+Alt+S để chọn session), rồi gửi POST với cùng header. Corestra
   **không bao giờ** tự mở trang. Token dùng một lần thì mở lại trang trước mỗi lần gửi.

Token được đọc từ `<input>` và `<meta>` trong HTML, JSON, header của response, cookie `XSRF-TOKEN` và `csrftoken`.
Nó được điền vào query, form, JSON, multipart (byte của file giữ nguyên) và header, chỉ khi request **đã có** field đó;
Corestra không thêm field.

**Token nào được chọn:**

1. Token đang có trong request mà session này đã nhận và chưa gửi lần nào: giữ nguyên. Request của trình duyệt (Proxy)
   giữ mọi token mà session này từng nhận.
2. Token của form gửi tới đúng path của request, ưu tiên form có cùng query (`index.php?r=…`) và cùng `_method` (Rails,
   Laravel: form sửa và nút xoá chung một path).
3. Token chung của trang (meta, header, JSON).
4. Token của form khác. Đây là phỏng đoán, nên không dùng cho request của trình duyệt và khi app cấp token riêng cho từng
   form hoặc từng hành động.
5. Cookie `XSRF-TOKEN` hoặc `csrftoken`, với field/header đi cùng cookie đó.

Trong mỗi nhóm, token mới nhất được chọn. Hai trường hợp Corestra tự nhận ra từ các trang đã nhận:

- Cùng một token xuất hiện ở nhiều chỗ: đó là token chung của cả session, nên luôn dùng cái mới nhất.
- Một token quay lại sau khi đã thấy token khác (nonce của WordPress): token dùng lại được, nên giữ nguyên cho tới khi
  chính trang của nó có token mới.

Injection rule của Auth Provider ghi cùng field hoặc cùng cookie sẽ thắng; Auto Trigger chạy sau nên cũng thắng. Trong
traffic live, giá trị viết `{{auth.…}}` cũng được giữ (trong Proxy chỉ được điền khi bật **Variables in Proxy**, nếu không thì gửi nguyên văn); `{{profile.…}}` thì không.

**Cookie đi cùng token:** khi thay token, cookie CSRF có sẵn trong request (`csrftoken`, `XSRF-TOKEN`,
`.AspNetCore.Antiforgery.*`, `__RequestVerificationToken`…) cũng được đổi sang cookie của trang đã cấp token. Request không có
cookie đó thì Corestra không thêm.

**Chưa có token:** field được gửi như bạn viết. **Log** có WARN `CSRF field sent as written: …` kèm lý do; với traffic live,
**Why this session** ghi thêm `1 not applied` và lý do trong phần chi tiết. Khi thay được, Log có INFO
`CSRF token replaced: …`. Request mang đúng token mới nhất nhưng token đó đã gửi một lần thì được giữ nguyên;
**Why this session** ghi `CSRF … kept: already sent once`, nên nếu server từ chối thì mở lại trang.

**Test token sai hoặc token của user khác:** thêm header `X-Corestra-Csrf: keep` vào request. Các field CSRF được gửi đúng như
bạn viết, header này bị xoá trước khi gửi. Không có `keep` thì giá trị sai, và cả payload Intruder/Scanner trong field CSRF, bị
thay bằng token hợp lệ, nên dễ kết luận nhầm là server không kiểm tra token. Vì Burp và Manual Testing vẫn hiện request như
bạn gõ, response có thêm header `X-Corestra-Csrf: replaced _token from /form; …` mỗi khi token bị thay, kể cả token bạn sửa
trong Proxy Intercept. Ở Repeater, Intruder và Manual Testing, header này cũng cho biết vì sao một field được giữ nguyên.
Scanner không có header, hãy xem Log.

**Test thiếu token, token rỗng hoặc gửi hai token:** xoá field, để trống giá trị, hoặc viết field hai lần ở cùng một chỗ (query hoặc body) với giá trị khác
nhau; Corestra không đụng vào.

**Token dùng một lần trong Intruder:** Corestra không tự mở trang, nên từ request thứ hai trở đi token đã dùng rồi, trừ khi
response trả token mới. Trường hợp này dùng Auto Trigger: step GET trang → extract token → gửi
([Auto Trigger inputs](AUTO_TRIGGER_INPUTS.md)). Nếu response có trả token mới, đặt resource pool 1 request đồng thời: chạy
song song thì nhiều request dùng chung một token.

**Giới hạn:**

- Chỉ dùng cho profile Linked có Auth Provider. Không áp dụng cho Flowise, các step do Auto Trigger chạy, Access Testing (kể
  cả **Test this request as other actors…**), Shadow replay, WebSocket và profile Standalone. Ở đó request giữ token của user
  đã capture, nên 403/419 có thể do CSRF chứ không phải do phân quyền.
- Không thấy token nằm trong `<script>`, link (`<a href>`) hoặc thuộc tính `data-*`, do JavaScript tạo ra, hoặc nằm trong path.
  Token trong query của request trình duyệt được giữ nguyên; ở Repeater, token lấy từ link hoặc do JavaScript tạo có thể bị
  thay bằng token cùng tên của trang: dùng `X-Corestra-Csrf: keep`.
- Mỗi form có token riêng nhưng cùng gửi tới một path (WordPress `options.php`) hoặc được script gửi tới path khác, hoặc hai
  app chạy chung một host: gửi lại lần hai thì mở lại đúng trang chứa form trước. Header `X-Corestra-Csrf` cho biết token được lấy từ trang nào.
- Trang HTML trên 5 MB và JSON trên 2 MB không được đọc; lý do được ghi cùng cảnh báo.
- Chỉ nhận token từ chính host nhận request: form ở host khác gửi sang không được dùng.
- Token lưu riêng theo từng host và port (80 và 443 tính là một), và bị quên khi session đổi (login, refresh, **Take session for**, Clear, Expire now, sửa state, keep-alive
  lỗi) hoặc khởi động lại Burp.
- Import file project cũ (trước khi có tính năng này) bằng Merge hoặc Replace sẽ tắt công tắc của các Auth Provider có trong
  file; chọn **Keep** để giữ.

## Tiêu chí login thành công

Cấu hình Auth Provider dựa vào response nghiệp vụ, không chỉ `STATUS_CODE=200`.
Một số ứng dụng trả POST 200 cho cả trang captcha/login lẫn trang đã đăng nhập.
Chọn success/failure rule dựa trên dấu hiệu ổn định của trang đã login, hoặc một
validate flow phù hợp, để tránh đánh dấu phiên chưa đăng nhập là fresh.

Delay sau login hoặc chờ lock lâu hơn không tự làm hidden field cũ trở thành field
hợp lệ của session mới. Cũng không tự retry action khi gặp 302: cần dựng lại context
trước và xác định chính sách gửi lại phù hợp với operation.

## Hết hạn theo JWT `exp`

Khi auth flow (standalone flow của Session Handler hoặc login/refresh của Auth Provider)
extract được JWT nằm trong biến mà injection rule đang dùng, Corestra đặt thời điểm hết hạn của state sớm hơn `exp` khoảng 30 giây
(20% thời gian còn lại với token ngắn) và không bao giờ muộn hơn TTL đã cấu hình. TTL `0`:
profile standalone thì JWT tự quyết định; Auth Provider thì vẫn login cho mỗi target, JWT không đổi điều đó. Scheduler và on-demand auth dùng thời điểm này nên session được
làm mới trước khi token chết. Token còn dưới 10 giây bị bỏ qua để tránh vòng lặp login.
Tắt ở **Project > General**.

Provider không có login flow, refresh flow hay keep-alive (session lấy từ browser, xem [Lấy session từ một request của browser](ACCESS_AUTH_SETUP.md#lấy-session-từ-một-request-của-browser)): TTL không áp dụng, chỉ còn JWT `exp`: qua `exp` thì request dừng với thông báo lấy lại session. Hạn đã lưu từ trước mà không phải của JWT thì session vẫn được gửi, kèm một cảnh báo trong Log.

## Đăng nhập lại khi traffic thật báo mất session

TTL không phát hiện được token bị thu hồi sớm. Session Handler đối chiếu từng response
thật với điều kiện **do bạn cấu hình**; không có điều kiện thì không làm gì.

- **Profile liên kết actor (Linked):** dùng **Failure Rules** đang bật của Auth Provider
  (STATUS_CODE, HEADER_EXISTS, BODY_CONTAINS, BODY_NOT_CONTAINS) và **Target Retry Policy**.
  Các policy `*_AND_RETRY_ONCE` refresh/login rồi có thể gửi lại request lỗi **một lần** bằng
  session mới; Burp nhận response của lần gửi lại. `NO_RETRY` giữ nguyên response.
- **Profile standalone:** tab General → **Live re-login on failure match:** và Failure Rules riêng.
- **Live traffic** (drawer Auth Provider → mục **Re-login & resend**; phần re-login của profile
  standalone) do bạn quyết định:
  - **Re-login on live failure**: Off / Re-login only / Re-login + resend. Off đặt Target retry
    policy về No retry — Access Testing và race run cũng dùng policy này.
  - **Resend after re-login**: bấm chip method để bật/tắt (nút nhanh: Safe methods, All, Never);
    mặc định GET, HEAD, OPTIONS. Không chọn method nào = không bao giờ gửi lại, vẫn login lại và
    Burp nhận response gốc.
  - **Never re-login or resend for these paths**: mỗi dòng một pattern (Regex · không phân biệt hoa
    thường, Contains, Prefix, Advanced regex), so với path kèm query, có ô bật/tắt và nút ⚗ Test
    riêng; **Reset to defaults** trả lại các dòng logout/sign-off/revoke. Gõ path vào **Test path**
    để xem pattern nào khớp. Request khớp không bao giờ kích hoạt re-login và không bao giờ được
    gửi lại; chèn session vào request này sẽ có WARN trong Log.
  - Gửi lại POST hay logout có thể đổi dữ liệu hoặc giết luôn session vừa lấy. Chỉ thêm `POST`
    khi app dùng POST cho request đọc (ví dụ GraphQL). Quy tắc chỉ áp cho traffic sống qua
    Session Handler, không áp cho Access Testing.

Mỗi session chỉ login lại một lần: các response khác còn đang bay của session cũ được gửi lại
bằng session mới mà không login thêm. Login tự động thất bại (login khi cần, re-login, theo lịch) thì
các lần sau chờ 30 giây, rồi 1, 2, 4, tối đa 5 phút, tránh Intruder/Scanner bắn dồn vào endpoint login
(và khóa tài khoản). Re-login "vô ích" cũng tính là thất bại: request gửi lại vẫn khớp failure rule (vd.
rule khớp 403 vốn là "từ chối" bình thường), hoặc quá 5 lần re-login trong một phút. Sau 5 lần thất bại
liên tiếp, profile **tạm dừng** login tự động: view **Sessions** hiện `Login failing · retry in 27 s` hoặc
`Paused after 5 failed logins` (rê chuột để xem lỗi cuối), nút **Retry now** xoá backoff và login ngay,
icon rail có chấm cảnh báo. Login thủ công thành công, Clear state, Expire now, sửa state hay lưu profile
cũng xoá backoff. Trạng thái này chỉ ở runtime.

**Token xoay vòng (Live extract của Auth Provider):**

- Response trả **session token mới** (biến mà login/refresh flow cũng extract và một injection rule đang dùng): TTL của
  provider tính lại từ lúc đó, không vượt quá JWT `exp`. Biến khác (vd. CSRF token) chỉ cập nhật giá trị, không kéo dài
  hạn; TTL `0` vẫn là login mỗi target. App có hạn tuyệt đối (vd. 8 giờ dù vẫn dùng) thì cần failure rule để biết session
  đã mất. Profile standalone giữ như cũ: live extract không kéo dài hạn.
- **Login lại** xoá các biến Live extract của session cũ mà login flow không trả về, nên CSRF token cũ không đi cùng
  session mới. Trong lúc chưa response nào mang giá trị mới, request vẫn được gửi nhưng **không có** field đó (giá trị của
  người bị capture cũng bị gỡ); đây không tính là "chưa sẵn sàng". Biến mà login flow phải trả về mà thiếu thì vẫn chặn.
- Trong login/refresh flow, giá trị một bước trước phải extract mà extract hỏng thì flow dừng, không lấy giá trị cũ trong state.
- Token xoay giữa chừng không còn làm dừng Manual run (session cố định/Ask once) hay các bước sau của Auto Trigger: bước
  kế tiếp dùng token mới. Login lại, sửa state hoặc đổi user giữa chừng vẫn dừng run.
- Request gửi lại sau re-login được dựng từ request gốc: `{{auth.*}}` render lại bằng session mới và rule Append chỉ thêm một
  lần; phần mà handler khác (Auto Trigger, extension khác) đã đổi thì giữ nguyên. Session mới chưa sẵn sàng thì không gửi lại.
- Extract cookie từ response lấy `Set-Cookie` **cuối cùng** của tên đó như trình duyệt; cookie bị xoá (`Max-Age=0`, `Expires`
  trong quá khứ so với `Date` của response) là không có giá trị.

**Khi session chưa sẵn sàng** (Live traffic của Auth Provider hoặc profile standalone): profile có login mà
login khi cần thất bại, đang backoff/tạm dừng và session đã hết hạn, hoặc injection rule thiếu giá trị. Mặc định
**Corestra response**: Burp nhận `HTTP/1.1 503` với `Corestra: session 'Alice' not ready (…)` và header
`X-Corestra-Blocked`, không gì tới target, nên identity cũ/đã capture không bao giờ bị gửi đi. **Drop** bỏ request;
**Send anyway** gửi nguyên trạng (hành vi cũ) kèm WARN. Profile không có login (chỉ inject/extract, vd. General lấy
token từ traffic Proxy) không bao giờ bị chặn. Session còn hạn vẫn được dùng trong lúc re-login đang backoff.

`X-Corestra-User` trỏ tới user không có profile bật thì **không** rơi về General: request nhận 503 của Corestra
(`no session for X-Corestra-User: Bob (session 'Bob' is off …)`) và một WARN ghi giá trị header. Flowise và actor
Manual Testing ở chế độ **Session Handler scope / selection** cũng dừng như vậy: request không được gửi, lần chạy báo lỗi
với đúng lý do đó và có trong Log (step prerequisite của Auto Trigger gọi tên user như vậy thì request live bị dừng).
Hai nơi này cũng dừng khi profile của user đó đang bật nhưng session **chưa sẵn sàng** (login lỗi, Auth Profile hoặc
Provider bị tắt), dù provider chọn gì cho traffic live. Request không ghi tên ai thì không đổi (Flowise vẫn gửi, kèm WARN
nếu session chưa sẵn sàng). Nếu profile được gọi tên đang
tắt, view **Sessions** hiện nút **Enable**. Mọi bản sao của header đều bị gỡ trước khi gửi. Request ghi tên một user chỉ được phục vụ bởi profile của chính user đó, kể cả khi scope của profile khác (vd. Burp target scope) cũng khớp. Nếu chuẩn bị session cho request đó bị lỗi, chính sách "chưa sẵn sàng" được áp dụng (mặc định 503) thay vì gửi kèm identity đã capture.

**Strip captured identity** (Auth Provider → Live traffic, mặc định tắt): trước khi inject session của user liên kết,
gỡ cookie/header/query của identity lúc capture (tên mà rule của provider đặt và tên session thông dụng như
`PHPSESSID`, `token`, `Authorization`, cùng cookie đăng nhập của các nền tảng phổ biến: `.ASPXAUTH`, `.AspNetCore.Cookies`
và các mảnh `C1`, `C2`…, `.AspNet.ApplicationCookie`, `FedAuth`, `rtFa`, `LtpaToken`/`LtpaToken2`, `MYSAPSSO2`,
`wordpress_logged_in_*`, `wordpress_sec_*`; cookie CSRF, load balancer, WAF và tuỳ chọn giao diện được giữ), nên request capture bằng Alice gửi với Bob không còn mang cookie của Alice.
Rule của provider inject vào Body JSON, Body form hay Path (dữ liệu cũ) không có tác dụng ở đâu cả, kể cả Access Testing;
Session Handler ghi một WARN cho mỗi rule như vậy và vẫn gửi bằng các rule còn lại (kể cả Manual Testing và session đã bind). Viết `{{auth.…}}` ngay trong request thay cho nó.

Mọi bước (rule khớp, re-login, auth
flow, gửi lại hay lý do không gửi) ghi vào **Log** dưới trace `L-<message id>` của request. Trang lỗi không bao giờ được dùng làm nguồn cho extraction rule.

Với form có context như mục trên (302 về trang login vì hidden field cũ), chỉ bật gửi lại khi
operation chịu được việc gửi hai lần. Bỏ chip method trong **Live traffic → Resend after re-login** để chỉ
login lại cho request kế tiếp mà không gửi lại. `NO_RETRY` thì không login lại.
