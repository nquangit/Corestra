# Access Testing: thiết lập Auth Provider và actor

Tài liệu này mô tả luồng làm việc hoàn chỉnh từ request đăng nhập đến một Matrix row chạy bằng đúng danh tính người dùng. Các ví dụ dùng tên biến thống nhất: `accessToken`, `refreshToken`, `sessionId`, `csrfToken`, `expiresAt` và `expiresIn`.

Đây là phần xác thực của bộ hướng dẫn. Bắt đầu tại [Access Testing: hướng dẫn đầy đủ](ACCESS_TESTING.md) để xem từng tab, tạo Data Profile, chọn request cần test và chạy Matrix. Các bước chọn flow target được mô tả riêng tại [Flow Targets](ACCESS_FLOW_TARGETS.md).

## 1. Mô hình cần nắm

Corestra tách xác thực thành hai đối tượng:

- **Auth Provider** mô tả cách xác thực: login flow nào được chạy, refresh/validate ra sao và auth state được inject vào target request thế nào.
- **Auth Profile** là một actor cụ thể: Alice, Bob, Maker, Checker, Admin hoặc Anonymous. Profile giữ credentials và auth state riêng của actor đó.

Một provider có thể dùng chung cho nhiều profile. Ví dụ `Retail Web Login` dùng chung cho Alice và Bob, nhưng mỗi profile có `credentials.username`, `credentials.password`, token, cookie và thời điểm hết hạn riêng.

### Profile Anonymous của mỗi provider

Mỗi Auth Provider tự có một Auth Profile **Anonymous - <tên provider>** (role `anonymous`) và Session profile
cùng tên (**luôn bật**, scope theo header `X-Corestra-User: Anonymous - <tên provider>`). Tạo, nhân bản hay đổi
tên provider thì profile này được tạo/đổi tên theo; project cũ được tạo bù khi mở; xoá provider thì xoá luôn.

Profile này làm **ngược** profile thường: không login, không giữ session, và khi gửi request thì **xoá** auth thay
vì chèn: mọi header/cookie/query param mà injection rule của provider ghi (AWS SigV4 → `Authorization`,
`X-Amz-Date`, `X-Amz-Security-Token`, `X-Amz-Content-Sha256`), cộng các tên identity mặc định như khi Access
chạy (`Authorization`, `X-API-Key`, `X-Auth-Token`…, query `access_token`/`api_key`…, cookie có tên kiểu
session/sid/token/auth/jwt/remember và cookie đăng nhập của ASP.NET, SharePoint, WebSphere, SAP, WordPress; cookie
CSRF/XSRF được giữ). Vẫn chạy khi provider bị tắt.

- **Không hiện trong danh sách** Auth Profiles, Session Handler và Sessions, không có công tắc bật/tắt: nó chỉ tác
  động lên request gọi đúng tên nó hoặc profile được bind sang nó.
- Dùng được ở mọi nơi chọn actor: Matrix, lane Manual Testing, Shadow, Watch accounts, Ctrl+Alt+S. Các menu gộp
  chúng vào một mục **Anonymous** rồi mới chọn provider; danh sách thả xuống xếp chúng cuối. Hộp thoại sinh Matrix
  không chọn sẵn chúng: muốn test Anonymous thì chọn thêm. Muốn bỏ auth khỏi traffic của profile khác thì **⇄ bind** profile đó sang Anonymous.
- **Read-only**: không sửa, xoá riêng, nhân bản hay thêm credential; Clear all bỏ qua nó.

### Nhóm user theo công ty

Trường **Group** (không bắt buộc) trong form, hoặc chuột phải → **New group…**, gom user theo công ty. Ví dụ app ngân hàng có khách cá nhân và hai doanh nghiệp: đặt `maker`, `checker` vào `ACME Corp`, cặp khác vào `GLOBEX Ltd`, tài khoản của bạn vào `Personal`.

- Auth Profiles và view **Credentials** xếp user theo nhóm; ai chưa có nhóm vẫn nằm dưới Auth Provider của mình. Chuột phải tiêu đề → **Edit group…** đổi tên nhóm hoặc thêm/bớt người.
- Session Handler và view **Sessions** giữ nguyên thứ tự ưu tiên, chỉ thêm tiêu đề nhóm; một nhóm nằm rải rác có nhiều tiêu đề. **Bring ACME Corp together…** gom lại và hỏi trước, vì thứ tự quyết định session nào nhận request.
- Các popup (`Ctrl+Alt+O`, `Ctrl+Alt+Q`, `Ctrl+Alt+S`, mục **Any profile** của `Ctrl+Alt+V`) có tiêu đề nhóm; chỗ chọn user khác ghi `maker · GLOBEX Ltd`.
- Manual Testing: danh sách **＋** có tiêu đề nhóm, actor hiện là `maker · GLOBEX Ltd`; Watch xếp tài khoản dưới từng công ty. Ở **Generate Matrix…** và **Test this request as other actors…**, tích vào tên công ty là chọn cả công ty. Data Profile đi theo nhóm của chủ sở hữu.
- Nhóm chỉ để nhìn cho khỏi nhầm, **không đổi gì trong request hay verdict**. Hai user trùng tên ở hai nhóm vẫn dùng chung chữ `{{profile.maker…}}`, nên Corestra dừng request đó: muốn dùng biến này thì đặt tên khác nhau. Session profile của user thứ hai tên `maker GLOBEX Ltd`, và `X-Corestra-User` dùng đúng tên đó.

### Archive: cất Auth Provider / Auth Profile không còn dùng

Chuột phải một provider hoặc profile > **Archive** để cất đi mà không xoá. Credential, token, flow và mọi công tắc giữ
nguyên. Archive đi theo cấp:

- Archive **Auth Provider**: mọi Auth Profile của nó (cả Anonymous) và Session profile liên kết đều ẩn theo.
- Archive **Auth Profile**: chỉ Session profile liên kết ẩn theo.
- Session Handler không có Archive riêng; dưới danh sách có dòng cho biết bao nhiêu session đang ẩn.

Mục **Archived (n)** ở cuối tab Auth Providers và Auth Profiles (gập sẵn) liệt kê chúng; chuột phải > **Restore** để đưa
về, bật/tắt như trước khi cất. Profile ghi `with provider X` chỉ ẩn vì provider: Restore provider đó. Profile tự được
archive vẫn nằm trong Archived khi provider được Restore.

Khi đang archived:

- Không login, refresh, keep-alive hay chạy lịch, kể cả bấm tay.
- Traffic live bỏ qua session đó (profile khớp kế tiếp hoặc General được dùng). Request gọi đúng tên nó bằng
  `X-Corestra-User` hoặc màu PwnFox đã gán thì bị chặn với 503 "is archived", không gửi bằng danh tính khác.
- Các danh sách chọn actor không còn nó; chỗ đã chọn từ trước (Matrix row, lane, Watch, Shadow, màu PwnFox) giữ
  nguyên và ghi `(archived)`. Matrix row bị bỏ qua (SKIPPED) khi chạy, chỗ khác báo lý do.

Bản Corestra cũ hơn không biết cờ này: mở project bằng bản cũ thì các mục archived hiện lại và hoạt động bình thường.

Khi chạy một Matrix row, Corestra lấy `Target Auth Profile` của row, khóa theo profile ID, bảo đảm auth state của profile đó, inject state vào target request rồi mới gửi request. Access Testing dùng transport cách ly actor nên Project Session Handler không ghi đè credential của actor đang chọn.

## 2. Chuẩn bị login flow trong Flowise

Ví dụ API đăng nhập:

```http
POST /api/login HTTP/1.1
Host: app.example.test
Content-Type: application/json

{"username":"alice","password":"secret"}
```

Response:

```http
HTTP/1.1 200 OK
Set-Cookie: SESSION=s-abc; Path=/; HttpOnly; Secure

{"access_token":"ey...","refresh_token":"r-123","expires_in":900,"csrf":"c-456"}
```

Thực hiện:

1. Capture request vào Flowise và tạo flow `Auth - Login`.
2. Trong request step, thay credential cố định bằng hai Inject Rule:
   - Target `REQUEST_JSON_PATH`, selector `username`, variable key `credentials.username`.
   - Target `REQUEST_JSON_PATH`, selector `password`, variable key `credentials.password`.
3. Thêm Extract Rule từ response:
   - JSON path `access_token` → `accessToken`.
   - JSON path `refresh_token` → `refreshToken`.
   - JSON path `expires_in` → `expiresIn`.
   - JSON path `csrf` → `csrfToken`.
   - Cookie `SESSION` → `sessionId`.
4. Mở **Execution > Run Context…**, chọn Auth Profile hoặc nhập custom variables `credentials.username=alice` và `credentials.password=...`, rồi **Run Flow**. Kiểm tra extractor trên stored response nếu chưa muốn gửi login.
5. Đảm bảo tên biến không kèm `auth.`. Flow lưu `accessToken`; khi dùng trong Access Testing, scoped template sẽ là `{{auth.accessToken}}`.

Auth flow nhận đồng thời dạng có prefix và dạng tương thích cũ. Nên dùng `credentials.username`, `credentials.password`, `auth.refreshToken` và `env.baseUrl` để tránh nhầm nguồn.

## 3. Refresh và validate flow

### Refresh flow

Tạo flow riêng `Auth - Refresh` nếu ứng dụng có refresh token. Request có thể inject:

```text
auth.refreshToken
auth.sessionId
```

Flow phải extract lại token mới và expiry mới. Nếu server xoay refresh token, extract cả `refreshToken` mới.

**Lần chạy đầu chưa có refresh token**: với policy REFRESH_THEN_LOGIN, Corestra kiểm tra input trước khi gửi refresh. Nếu Inject Rule cần `auth.refreshToken` nhưng profile chưa có key đó, hoặc giá trị rỗng/toàn khoảng trắng, refresh không được gửi; runtime chuyển sang login của đúng profile. Khi login đã extract token, các lần refresh sau mới dùng token của profile đó.

Tên key phải khớp chính xác. Nếu login extract vào `refresh_token`, refresh phải inject `auth.refresh_token`, không phải `auth.refreshToken`. Ví dụ refresh bằng header:

```text
Target: REQUEST_HEADER
Selector: Authorization
Value source: TEMPLATE
Value template: Bearer {{auth.refresh_token}}
Write strategy: OVERWRITE
```

Flow auth kiểm tra tất cả biến mà enabled Inject Rules tham chiếu, gồm VARIABLE và TEMPLATE. Không giữ token/credential gốc trong request mẫu để gửi khi thiếu biến. Nếu extractor ở bước trước không lấy được giá trị cần cho bước sau, request phụ thuộc bị chặn và flow auth thất bại, kể cả step chọn CONTINUE_FLOW. Lỗi transform/JSON injection hoặc regex không match trong flow auth cũng chặn request. Success rule HTTP 200 không được biến lỗi thực thi thành thành công.

Biến do step trước thực sự extract có thể dùng ở step sau trong cùng auth flow bằng tên thuần hoặc `auth.*`. Các output chưa sinh vì chưa chạy login không được coi là state có sẵn chỉ vì Flow Contract liệt kê chúng. Diagnostics giữ lý do refresh bị bỏ qua khi fallback login thành công.

Nếu project đã chạy bằng bản cũ và state có thể được lấy từ token của actor khác, reload extension rồi **Clear State** của linked Session Handler hoặc **Clear Auth State** của Auth Profile bị ảnh hưởng. Sau đó **Run Auth Now** để lấy lại state đúng actor. Cấu hình credentials và tên key vẫn được giữ.

### Validate flow

Tạo flow nhẹ như `GET /api/me` hoặc `GET /session/status`. Flow này không cần extract token mới. Auth Provider dùng success/failure rule trên response cuối để biết session còn hợp lệ hay không.

Không dùng endpoint thay đổi dữ liệu làm validate flow.

## 4. Tạo Auth Provider

Mở **Authentication > Auth Providers > Add**.

Mỗi provider là một thẻ: icon theo kiểu đăng nhập (token, cookie, SigV4, flow; suy ra từ Injection rule), các chip **Login / Refresh / Validate / Keep-alive** (nền xanh có dấu ✓ = đã gán flow, viền nét đứt = chưa), pill Health, TTL, số rule Inject/OK/Fail và avatar các user đang dùng (tối đa 5, phần còn lại ghi `+N`). Công tắc góc phải bật/tắt provider (tắt sẽ hỏi trước, kèm hệ quả); Space cũng bật/tắt thẻ đang chọn. Double-click hoặc Enter mở editor, chuột phải để thêm/nhân bản/xoá. Tooltip chỉ hiện ở chỗ thông tin chưa ghi ra: icon kiểu, chip flow đã gán (tên flow), pill Health (từng lỗi/cảnh báo), nhóm avatar (tên user) và chữ bị cắt; phần còn lại của thẻ không hiện gì. Tối đa sáu role mang sáu màu avatar khác nhau; role mới không làm đổi màu role cũ.

Cách nhanh hơn: chuột phải tab flow login trong **Flowise** > **Create Auth Provider from Flow…**. Hộp thoại tạo Auth Provider mở ra với flow đó đã chọn sẵn làm **Login Flow** và tên provider lấy theo tên flow; chỉ cần điền phần còn lại rồi lưu. Mục này bị tắt khi một Access plan đang chạy.

Body JSON lồng nhau (ví dụ `{"user":{"meta":{}}}`) có `}}` đứng một mình vẫn hợp lệ: Flow Contract chỉ kiểm tra placeholder `{{...}}` thật, nên flow chạy tay được trong Flowise thì cũng lưu được làm login flow.

1. Chọn Login Flow, Refresh Flow và Validate Flow phù hợp.
2. Xem phần **Flow Contract** để kiểm tra input cần thiết và các Auth State key mà flow thực sự extract. Tên extractor chuẩn không có prefix, ví dụ `accessToken`; khi dùng sẽ là `{{auth.accessToken}}`. Cấu hình thiếu flow bắt buộc, flow bị disable hoặc template sai sẽ chặn lưu.
3. Chọn fallback policy:

| Policy | Hành vi khi auth state không còn fresh |
| --- | --- |
| `LOGIN_ONLY` | Chạy login flow. Phù hợp khi không có refresh token. |
| `REFRESH_THEN_LOGIN` | Thử refresh; nếu thất bại thì login. |
| `VALIDATE_THEN_REFRESH_THEN_LOGIN` | Validate trước, sau đó refresh rồi login nếu cần. |
| `MANUAL_ONLY` | Không tự chạy auth flow. |

4. Đặt **Auth State TTL**. TTL chỉ được dùng khi flow không extract expiry. Giá trị mặc định là 300 giây; có thể đặt `180` nếu muốn coi state là stale sau 3 phút. TTL không phải lịch gửi keep-alive. Đặt `0` nếu muốn auth state lập tức stale. Cấu hình duy trì session tại [Keep-alive](KEEP_ALIVE.md).
5. Trong tab Injection, chọn trực tiếp value template được gợi ý từ extractor hoặc bấm **Generate from flow**. Nút này chỉ thêm các gợi ý Bearer/Cookie/CSRF chưa tồn tại và không ghi đè rule hiện có. Provider injection hiện hỗ trợ `HEADER`, `COOKIE`, `QUERY` và `AWS_SIGV4` (chuột phải → **Add AWS SigV4 signing…**, ký theo credential của từng user, xem [AWS SigV4](AWS_SIGV4.md#3b-ký-theo-từng-user-trong-auth-provider)).
6. Thêm success/failure rule. Các loại đang thực thi là `STATUS_CODE`, `HEADER_EXISTS`, `BODY_CONTAINS`, `BODY_NOT_CONTAINS`.
7. Chỉ bật target retry nếu failure rule phân biệt được auth failure với authorization denial của bài test.

Project cũ có extractor như `auth.accessToken` vẫn chạy: Corestra chuẩn hóa thành key `accessToken` khi cập nhật Auth State. Flow Contract sẽ cảnh báo; nút **Fix auth.* extractor names** đổi tên trên các auth flow đang chọn và cập nhật Inject Rule nằm sau extractor. Trường hợp có cả hai tên `accessToken` và `auth.accessToken` sẽ được bỏ qua để tránh thay đổi thứ tự ghi đè ngoài ý muốn.

Thứ tự expiry:

1. `expiresAt` được hiểu là Unix epoch milliseconds.
2. `expiresIn` hoặc `expires_in` được hiểu là số giây tính từ lúc auth flow hoàn tất.
3. Nếu không có các biến trên, Corestra dùng Auth State TTL của provider.
4. Nếu flow extract được JWT (giá trị thô hoặc `Bearer <jwt>`) có claim `exp`, Corestra coi state hết hạn sớm hơn `exp` một chút: 30 giây, hoặc 20% thời gian còn lại với token ngắn; `iat` dùng để bù khi đồng hồ server chạy nhanh. Chỉ tính JWT nằm trong biến mà một injection rule đang bật sử dụng (ví dụ `Bearer {{auth.accessToken}}`); id_token hay CSRF JWT được extract kèm bị bỏ qua. JWT chỉ **rút ngắn** thời hạn ở bước 1–3, không kéo dài; TTL `0` vẫn nghĩa là auth cho mọi target. Token còn dưới 10 giây (đã hết hạn, lệch giờ, server trả lại token cũ) bị bỏ qua nên không gây vòng lặp login. Tắt ở **Project > General** ("Re-authenticate shortly before an extracted JWT expires").

Không dùng `jwtClaim:exp` để extract vào `expiresAt`: `exp` tính bằng giây còn `expiresAt` là mili giây. Bước 4 đã tự đọc `exp`.

## 5. Tạo đúng profile cho từng user/role

Mở **Authentication > Auth Profiles > Add**.

Danh sách profile được nhóm theo Auth Provider (nhóm **Manual** ở cuối). Bấm tiêu đề nhóm để thu gọn/mở; nhóm đã thu gọn hiện pill tóm tắt (`2 valid`, `1 expired`, `1 JWT ended`); chuột phải có **Collapse all groups** / **Expand all groups**. Nút **▦ / ☰** ở góc phải thanh trên cùng (cạnh **+** và **⋯**) đổi giữa dạng thẻ (mặc định) và dạng hàng; Corestra nhớ dạng dùng lần cuối và các nhóm đã thu gọn. Mỗi profile: avatar (chữ viết tắt, màu nhạt theo role; cùng user mang cùng màu ở Session Handler), tên, chip role và `TOTP`, credential nhận diện (username/email/login…), pill trạng thái với thời gian tương đối (`Valid · 12 min left`, `Expired 5 min ago`; giờ đầy đủ trong tooltip của pill; ngoài pill và chữ bị cắt, profile không có tooltip) và công tắc bật/tắt. Ở dạng thẻ, phím ↑/↓ ở mép nhóm nhảy sang nhóm kế. Chuột phải → **Open session profile** mở Session profile của user đó (sub-tab **Session Handler**); ngược lại, chuột phải một Session profile Linked → **Open Auth Profile**.

Ví dụ Alice:

```text
Name: Alice
Role: customer
Provider: Retail Web Login

Credentials:
username = alice
password = alice-password
deviceId = alice-device
```

Tạo Bob thành profile khác:

```text
Name: Bob
Role: customer
Provider: Retail Web Login

Credentials:
username = bob
password = bob-password
deviceId = bob-device
```

Khi chọn hoặc đổi **Provider**, Corestra tự thêm dòng trống cho mỗi credential mà provider đọc: flow login, refresh, validate, keep-alive (kể cả flow được chúng gọi qua If/Then) và rule inject của provider. Biến dùng để tạo mã TOTP vào trang **TOTP**. Dòng đã có giữ nguyên giá trị; đổi sang provider khác chỉ bỏ những dòng Corestra vừa thêm mà vẫn còn trống. Biến có giá trị mặc định trong flow không được thêm. Username/password còn nằm cứng trong request đã capture (chưa có Inject Rule) thì Corestra không biết: tạo Inject Rule đọc `credentials.<key>` trước.

Không đặt token runtime vào Credentials. Credentials là đầu vào ổn định của login flow. Token/cookie do flow extract sẽ được Corestra lưu trong **Auth Variables** của đúng profile.

Trong bảng Credentials, nhập key `username`, không phải `credentials.username`; prefix được runtime thêm khi đưa vào flow. Tương tự, Auth Variables dùng key `accessToken`, không phải `auth.accessToken`. Tên key phân biệt hoa/thường và phải khớp với Inject Rule của flow. Trường Role là nhãn phân loại của Corestra; nó không đổi quyền phía server và không thay việc chọn đúng credentials.

Các tab khác trong profile:

- **Auth Variables**: token/state đã có sẵn hoặc state được flow cập nhật.
- **Headers**: header cố định cho manual auth, ví dụ API key.
- **Cookies**: cookie cố định cho manual auth.

Khi chỉnh một profile đã đăng nhập, Corestra giữ credentials, cached state và expiry hiện tại. Cột `Auth State` cho biết `Not acquired`, `Valid until`, `Expired`, `Expiry unknown` hoặc `Manual`.

Khi đổi provider, nghi ngờ token/cookie bị sai, hoặc muốn buộc login lại, chọn profile rồi bấm **Clear Auth State**. Credentials được giữ nguyên; lần chạy live kế tiếp sẽ acquire state mới theo provider.

### Dùng cùng actor trong Session Handler

Không cần tạo `Login - Alice`, `Login - Bob` và thêm một bản login khác cho Session Handler. Sau khi provider và các profile Alice/Bob đã hoạt động:

Cách nhanh nhất: chuột phải Auth Profile → **Use for live traffic…** (cũng có nút trong drawer của profile, và nút **Live traffic…** trên dòng của nó trong view **Sessions**). Một hộp thoại làm hết: bật Session profile linked của user (tạo nếu chưa có), chọn request nào nhận session — **mọi request trong target scope của Burp**, **request tới các host mà login flow của provider gửi tới**, hoặc **chỉ request có `X-Corestra-User: <tên>`** (mặc định khi mới tạo profile, nên trước đây profile mới vừa tắt vừa chỉ khớp header) — giữ nguyên "Requests from". Nếu Auth Provider chưa có failure rule nào, hộp thoại đề nghị thêm rule "session lost" status 401 (để traffic live tự login lại và gửi lại một lần); 403 không được đề nghị vì thường là từ chối hợp lệ, chỉ tự thêm trong provider khi 403 nghĩa là session hết hạn. **Apply and send test** lưu cài đặt rồi gửi một request chọn từ Proxy history (lọc theo lựa chọn scope) dưới tên user đó, giống traffic live (login khi cần, chạy injection rule), qua đường gửi riêng của Corestra; kết quả ghi rule đã inject, rule không áp dụng, status, kèm request đã gửi và response trong editor của Burp. Session chưa sẵn sàng (login lỗi, đang backoff) thì không gửi và nói lý do.

Hoặc làm tay:

1. Mở **Authentication > Session Handler** và tạo một Session Profile dùng để xác định scope traffic.
2. Chọn **Authentication = Linked Auth Profile**.
3. Chọn Alice, Bob hoặc actor cần dùng trong Burp Proxy/Repeater/Scanner.
4. Cấu hình Scope và Scheduler của Session Handler.

Session Handler gọi chung auth runtime của Authentication. Login/refresh/validate flow, credentials, token, cookie, expiry và provider injection rules đều thuộc actor đã chọn. Linked profile không có tab Injection/Extraction và không giữ rule riêng: chuyển một profile sang **Linked Auth Profile** sẽ xoá rule cục bộ (có hỏi xác nhận), rule cục bộ do bản cũ lưu trên linked profile bị bỏ khi mở project. Muốn inject gì cho từng user thì cấu hình trong Auth Provider / Auth Profile.

**Live extract** (tab của Auth Provider): khi server xoay vòng cookie/token trong response bình thường, thêm rule ở đây
(chuột phải → Add rule / Add header rule / Add JSON path rule; cột **Save to auth.** là tên biến). Rule chạy trên mọi
response Session Handler xử lý cho user linked của provider, sau failure rules, và ghi vào `auth.<key>` của đúng user đó;
injection rule dùng `{{auth.<key>}}` sẽ gửi giá trị mới ở request kế tiếp. Không khớp hoặc rỗng thì giữ giá trị cũ. Response
của request gửi trước lần login lại bị bỏ qua, không ghi đè token mới. Access Testing run không dùng Live extract. CSRF token đổi theo từng trang thì không cần rule: xem
[CSRF token tự cập nhật](SESSION_RENEWAL.md#csrf-token-tự-cập-nhật) (dùng được cả trong Access Testing run).

Placeholder `{{auth.accessToken}}`, `{{auth.header.Authorization}}`, `{{auth.cookie.SESSION}}`, `{{credentials.*}}` vẫn dùng được trực tiếp trong request Repeater gửi qua session.

### Chạy từng bước xác thực theo yêu cầu

**Run Auth Now** chạy chính sách xác thực của provider ngay (validate → refresh → login theo fallback policy), kể cả khi state còn hạn. Nút **▾** cạnh nó (hoặc chuột phải Session profile, hay một dòng trong **Authentication > Auth Profiles**, → **Auth actions…**) chạy riêng từng bước:

- **Login**, **Refresh**, **Validate**, **Keep-alive**: chỉ chạy đúng flow đó, không fallback. Refresh lỗi không tự login; Validate lỗi chỉ báo, không đổi state; Keep-alive thấy phiên hết hạn cũng không tự login (và bỏ qua backoff của scheduler).
- **Auto (provider policy)**: giống Run Auth Now.
- **Expire now**: giữ giá trị nhưng đánh dấu hết hạn, request khớp tiếp theo sẽ xác thực lại (tiện để thử đường re-login).
- **Clear state**: xoá giá trị đã lưu (credentials giữ nguyên).

Bước nào không chạy được vẫn hiện trong menu nhưng bị làm xám, kèm lý do (ví dụ provider chưa có refresh flow, keep-alive chưa bật, chưa có state thì phải login trước). Profile standalone chỉ có login flow; muốn refresh/validate/keep-alive thì liên kết Auth Profile.

### Sửa state bằng tay

Tab **State** liệt kê mọi giá trị đã lưu kèm **Type** (`value` với profile standalone; `variable`, `header`, `cookie` với Auth Profile liên kết) và thời điểm hết hạn. Chuột phải: **Add value…**, **Edit…** (double-click / Enter; đổi key, value hoặc type), **Delete**, **Copy placeholder** (Ctrl+C) / **Copy value** (Ctrl+Shift+C), **Set expiry…** (sau N giây, không hết hạn, hết hạn ngay) và **Undo last edit** (một bước).

- State của profile liên kết chính là state của Auth Profile, nên sửa ở đây thì các lần chạy Access Testing của actor đó cũng thấy.
- Nếu login, refresh hay live extract đổi state trong lúc đang sửa, lần lưu bị từ chối và bảng nạp lại.
- Giá trị sửa tay giữ đến khi lần login, refresh hoặc extract tiếp theo ghi đè.

### Lấy session từ một request của browser

Dùng khi không có (hoặc không muốn viết) login flow: SSO, CAPTCHA, passkey, OTP… Bạn đăng nhập bằng browser, Corestra lấy session đó.

1. Auth Provider cần injection rule nói session nằm ở đâu, ví dụ cookie `sid` = `{{auth.sid}}` hoặc header `Authorization` = `Bearer {{auth.token}}`. Không cần login flow: ở provider mới, đặt **Flows → Fallback** thành **Manual only** (và **Failure & retry** giữ **No retry**), nếu không thì không lưu được.
2. Đăng nhập bằng browser qua Burp, chuột phải **một** request đã đăng nhập (Proxy history, Repeater, Logger…) → **Corestra → Take session for ▸ user**.
3. Hộp thoại hiện từng giá trị mới, giá trị đang lưu, chỗ đọc được, và hạn dùng. **OK** lưu tất cả; Session Handler, Flowise, Access Testing, Shadow replay và WebSocket as actors dùng từ lần gửi kế tiếp. Manual Testing cũng vậy, trừ actor đã ghim session: bấm **▾ → Reset runtime…** trước khi chạy tiếp.

- Corestra đọc ngược các injection rule đang bật (header, cookie, query), cộng với header/cookie mà chính profile đang lưu. Nhờ vậy profile **Manual** cũng dùng được: thêm sẵn tên header/cookie trong **Session Handler → State**.
- Thiếu một giá trị, một chỗ có hai giá trị khác nhau, hoặc giá trị còn là placeholder `{{…}}` thì **không lưu gì cả**, thông báo nêu từng chỗ. Ngoại lệ là giá trị **Live extract** sẽ lấy lại từ response kế tiếp: chỉ cảnh báo, và chưa gửi cho đến lúc đó. Provider không tự login được thì ngoại lệ này chỉ dành cho CSRF token (tên biến, hoặc header/cookie/tham số mà rule gửi nó, có `csrf`/`xsrf`).
- Rule không đọc ngược được (có transform, secret của AWS SigV4, tên trường là template) được nêu tên kèm lý do. Nếu profile chưa có giá trị đó, nhập nó trong **Session Handler → State** rồi lấy lại; nếu đã có, giá trị cũ được giữ và có cảnh báo.
- Giá trị request không mang theo (ví dụ refresh token) được giữ nguyên và ghi rõ trong hộp thoại.
- Cảnh báo "equals the current value of 'Bob'": browser có thể đang đăng nhập bằng Bob, không phải user bạn chọn.
- Cảnh báo "These values are stored already": Session Handler có thể đã chèn session cũ vào chính request này; chọn request sau lần đăng nhập mới.
- Cảnh báo "This request asks for 'Bob'": request có `X-Corestra-User` hoặc màu PwnFox của user khác. Repeater hiện cookie lúc capture, Corestra chỉ thay session khi gửi.
- Cảnh báo về `credentials.…`: request mang credential khác với credential của profile, có thể là request của user khác.

**Hạn dùng.** Provider không có login flow, refresh flow hay keep-alive thì TTL không áp dụng: session dùng đến khi một JWT trong đó qua `exp` hoặc đến khi bạn thay. Hãy thêm failure rule (ví dụ status 401) để Log báo một lần khi target từ chối; session vẫn được giữ vì 401 có thể là từ chối đúng quyền. Khi JWT qua `exp`, request bị dừng với thông báo lấy lại session. Hạn cũ không phải của JWT (ví dụ TTL từ lần validate trước) thì session vẫn được gửi, Log cảnh báo một lần; muốn bỏ hạn đó, chọn **Session Handler → State → Expiry → Never**. Sửa giá trị bằng tay mà không đổi hạn thì hạn được tính lại từ giá trị mới (JWT `exp`, không có thì là không biết; dán một JWT đã hết hạn thì vẫn gửi, để thử server có kiểm tra `exp` không); nhãn trạng thái khi đó ghi **JWT ended**. Hai chỗ không theo quy tắc này: Auto Trigger chọn sẵn Auth Profile không dùng session đã quá hạn lưu (dù là hạn gì), và Access Testing vẫn gửi session của profile **Manual** kể cả khi JWT đã qua `exp`. Provider có keep-alive nhưng không có login flow: keep-alive báo hết hạn thì cũng dừng như vậy. Provider có login hoặc refresh flow mà policy không tự chạy flow nào (ví dụ **Manual only**): hết hạn thì traffic thật và Access Testing vẫn gửi session cũ, còn actor của Manual Testing cần login hoặc lấy lại (hộp thoại ghi rõ). Nếu việc dừng request chặn luôn lần đăng nhập của browser, tạm tắt **Live session handling** trong view **Sessions**.

> **Session dùng chung với browser.** Đăng xuất trên browser là Corestra mất session. Ngược lại, nếu provider có login/refresh flow, lần Corestra login lại hoặc refresh sau đó có thể làm session trên browser hết hiệu lực. Corestra không tự đồng bộ từ browser: đăng nhập lại trên browser thì lấy session lại.

### Tạm dùng session của user khác (bind)

Header debug trên response (mặc định tắt): Project > General > *Debug: add X-Corestra-Session headers to live responses* (preference của Burp, áp cho mọi project). Khi bật, mọi response live mà Session Handler xử lý sẽ có thêm (thấy trong Proxy history, Repeater, Logger): `X-Corestra-Session` (profile có session được dùng, hoặc `none (no session profile matched)`), `X-Corestra-Session-Bound` (`General -> Alice` khi profile được chọn đang bind) và `X-Corestra-Session-Detail` (`tool=…; selected-by=scope|choice; generation=…; rules=N applied, M skipped (tên rule); templates=rendered; relogin=…`). Chỉ response hiển thị trong Burp bị thêm header; request gửi tới target không đổi. Request do Corestra tự gửi (flow, Access run) không có header này.

Danh sách profile: mỗi dòng có avatar (Linked = avatar của Auth Profile, General = quả địa cầu, Standalone = phích cắm, Linked chưa gắn user = vòng nét đứt), dòng dưới ghi nguồn (`Linked · <provider>`, `Standalone`, `Default · matched last`) và pill trạng thái session (khi danh sách quá hẹp, pill thành chấm màu trên avatar). Avatar mờ = tắt; viền xanh dương = đang tắt nhưng chạy nhờ có profile bật bind vào. Profile đang bind có chip cam `→ Alice` ngay sau tên; profile đích không có chip. Rê chuột lên avatar để xem trạng thái bằng chữ (Off, chạy nhờ bind, trạng thái session khi pill bị ẩn), lên chip để xem ý nghĩa; phần còn lại của dòng không có tooltip. Session Anonymous ghi `Linked · <provider>` của nó.

Chọn profile ở chế độ **Linked Auth Profile**, rồi chọn linked profile khác trong dải **⇄ Session** phía trên các tab của editor (hiện ở mọi tab; chuột phải → **Bind to session…** mở đúng ô chọn này), vd. General → Alice. Dải được tô màu khi đang bind; chọn **None** hoặc bấm nút ↺ để quay về. Xem profile đích thì dải hiện **⇄ Used by** kèm nút **Release**. Profile được bind giữ nguyên scope của nó, nên traffic Proxy/Repeater/Flowise/Manual Testing vẫn rơi vào nó như cũ, nhưng mọi xử lý sau đó giống hệt Alice: injection, giá trị `{{auth.*}}`/`{{credentials.*}}`/`{{session.*}}`, login khi cần, re-login khi mất session, cập nhật state. State của General không bị đụng, nên chọn lại **None** là quay về ngay, không cần **Run auth now**.

- **Auth Profile = None — no user** được phép: profile vẫn khớp scope nhưng không làm gì (không login, inject, extract, scheduler; request đi qua nguyên vẹn) cho tới khi bind sang một user — tiện cho một General luôn bật. Tên có chip xám **no user**; làm nguồn bind được, không làm đích được.
- Thứ tự danh sách Session profile là độ ưu tiên: profile bật đầu tiên có scope khớp sẽ thắng, General (luôn ở đầu) là fallback. Kéo thả để sắp xếp, hoặc **Alt+↑/↓** / chuột phải **Move up/down**.
- Nguồn phải ở chế độ Linked Auth Profile, đích phải có Auth Profile; một bước (đích không được bind tiếp, nguồn không được làm đích); nhiều profile có thể cùng trỏ về một đích.
- Linked profile tạo tự động mặc định tắt nhưng vẫn làm đích được (đích được coi là bật, kể cả scheduler/keep-alive, khi có profile đang bật bind vào nó).
- Chỉ giữ khi Burp đang chạy: không lưu vào project, mất khi unload/restart; xoá profile hoặc chuyển sang standalone thì bind tự tháo.
- Khi đang bind, tên profile nguồn có ghi chú đích ở mọi nơi: danh sách Session Handler (`General  → Alice`; profile đích `Alice` không có ghi chú, chỉ dải ⇄ của nó liệt kê ai đang dùng), **Ctrl+Alt+S**, danh sách **Send with session…**, **Ctrl+Alt+H**, **Ctrl+Alt+V**, Manual Testing (chip actor, lựa chọn session).
- Request đã chuẩn bị xong lúc bind/tháo bind vẫn gửi bằng session cũ.
- Session dùng chung: re-login do traffic qua General làm mới state của Auth Profile Alice cho cả Access Testing và Manual Testing.
- Manual Testing không cho chạy hai actor rơi vào cùng một session (vd. actor scoped khi General → Alice cùng actor cố định Alice). Access Testing không bị ảnh hưởng vì không đi qua Session Handler.


TTL và Scheduler có vai trò khác nhau. TTL chỉ đánh dấu Auth State đã cũ và không tự gửi request. Khi Scheduler tắt, request phù hợp sau khi TTL hết sẽ kiểm tra auth theo nhu cầu. Bật Scheduler nếu cần giữ session sống khi idle. Nếu provider chọn **Keep-alive Flow**, scheduler ưu tiên duy trì session hiện tại; nếu không chọn, scheduled run giữ hành vi chạy provider policy cũ. Xem [hướng dẫn Keep-alive](KEEP_ALIVE.md) để cấu hình flow dùng chung nhiều actor, outcome rules riêng và backoff khi lỗi mạng.

Khi muốn đổi user đang dùng cho traffic thủ công, đổi **Shared Auth Profile** thay vì sao chép flow. Nếu vừa tạo actor ở Authentication, bấm **Reload** cạnh danh sách profile.

## 6. Data Profile và bài test nhiều actor

Data Profile mô tả object thuộc về ai. Ví dụ:

```text
Alice account:
ownerAuthProfileId = Alice
accountId = acct-alice-001

Bob account:
ownerAuthProfileId = Bob
accountId = acct-bob-002
```

Một BOLA row điển hình:

```text
Target Auth Profile = Bob
Data Profile = Alice account
Expected = DENY
```

Target template dùng `{{data.accountId}}`. Auth material của request lấy từ Bob, còn object ID lấy từ Alice. Đây là điểm quyết định để kiểm thử đúng hướng ngang.

## 7. Template, Matrix và Dry Run

1. Tạo Access Template hoặc Flow Target.
2. Dùng placeholder rõ scope: `{{auth.accessToken}}`, `{{data.accountId}}`, `{{scenario.transferId}}`.
3. Tạo Matrix row và chọn đúng `Target Auth Profile` cùng `Data Profile`.
4. Bật **Dry Run / Render Only**, chạy từng actor và kiểm tra request render.
5. Xác nhận `Authorization`, `Cookie`, CSRF và object ID thuộc đúng actor/object dự kiến.
6. Chạy một row live trước khi chạy cả plan.
7. Đọc `Run Status` riêng với verdict `OK`, `SUSPICIOUS`, `REVIEW`, `ERROR` hoặc `NOT_RUN`. `ALLOW`/`DENY` là Expected Result của bài test; request gửi thành công không đồng nghĩa quyền truy cập đúng.

## 8. Retry khi target trả auth failure

Phần này áp dụng cho target kiểu **REQUEST_TEMPLATE**. Flow Target chưa tự refresh rồi chạy lại cả flow khi target match auth failure; xem [phạm vi Flow Target](ACCESS_FLOW_TARGETS.md#10-phạm-vi-thực-thi-của-flow-target-hiện-tại).

Target retry dùng **failure rules của Auth Provider**. Ví dụ failure rule `STATUS_CODE = 401` và policy `REFRESH_THEN_LOGIN_AND_RETRY_ONCE`:

1. Target request lần đầu trả 401.
2. Corestra chạy refresh; nếu thất bại thì login.
3. Request được render lại với auth state mới.
4. Corestra gửi lại đúng một lần.

Không dùng `403` làm auth failure rule nếu ứng dụng dùng 403 cho authorization denial. Nếu dùng, một kết quả DENY hợp lệ có thể kích hoạt login/refresh không cần thiết. Rule mới, các mẫu OAuth và đề nghị "session lost" đều mặc định chỉ 401. Ở row DENY hoặc READ_ONLY, một `403` chỉ khớp rule status code được coi là deny đúng như mong đợi, không phải session chết; nếu rule body/header (ví dụ "token expired") cũng khớp thì row vẫn là `REVIEW`.

## 9. Kiểm tra trước khi chạy plan

- Login flow chạy được độc lập và extract đúng biến.
- Mỗi profile có credentials riêng; không copy token Alice sang Bob.
- TTL hoặc expiry đã được cấu hình để tránh login trên mọi target.
- Provider injection không để lại Authorization/Cookie hardcoded trong template.
- Với request độc lập, Dry Run không còn unresolved variable. Với output chỉ sinh sau login/setup/prefix, Dry Run chưa thể mô phỏng response; kiểm tra bằng một live baseline trước khi mở rộng plan.
- Data owner và target actor đúng với mục tiêu của Matrix row.
- Success/failure rule dùng loại đang hỗ trợ.
- Bấm **Validate Access Project** và xử lý lỗi trước khi chạy.

Xem các cấu hình cụ thể tại [AUTH_RECIPES.md](AUTH_RECIPES.md).

Các phần Data Profile, Template và Matrix ở trên chỉ là tóm tắt; xem [hướng dẫn chính](ACCESS_TESTING.md) để thao tác từng ô và [setup/post-check/teardown](ACCESS_ADVANCED.md) cho workflow nhiều bước.
