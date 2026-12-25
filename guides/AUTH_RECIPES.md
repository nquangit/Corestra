# Access Testing: công thức xác thực

Các công thức dưới đây giả định login flow đã extract biến vào auth state. `Target` và `Value Template` là hai cột trong **Auth Provider > Injection**.

## 1. Bearer token

Login flow extract:

```text
access_token → accessToken
expires_in   → expiresIn
```

Provider injection:

| Location | Target | Value Template | Mode |
| --- | --- | --- | --- |
| `HEADER` | `Authorization` | `Bearer {{auth.accessToken}}` | `OVERRIDE` |

Nếu response trả chuỗi `Bearer ey...` sẵn, extract token thuần bằng transform `stripPrefix:Bearer ` hoặc dùng template `{{auth.authorizationValue}}` không thêm prefix lần nữa.

## 2. Session cookie

Login response:

```http
Set-Cookie: SESSION=s-abc; Path=/; HttpOnly; Secure
```

Flowise Extract Rule:

```text
Source side: RESPONSE
Type: COOKIE
Selector: SESSION
Variable: sessionId
```

Provider injection:

| Location | Target | Value Template | Mode |
| --- | --- | --- | --- |
| `COOKIE` | `SESSION` | `{{auth.sessionId}}` | `OVERRIDE` |

`COOKIE` injection gộp cookie mới với cookie khác trong template và thay đúng cookie cùng tên.

Với cookie session không trả expiry, đặt Auth State TTL theo thời gian an toàn, ví dụ 180 giây. Điều này ngăn login flow chạy theo tỷ lệ 1:1 với target request.

## 3. Bearer + cookie + CSRF

Login flow extract `accessToken`, `sessionId`, `csrfToken`, `expiresIn`.

Provider injection:

| Location | Target | Value Template | Mode |
| --- | --- | --- | --- |
| `HEADER` | `Authorization` | `Bearer {{auth.accessToken}}` | `OVERRIDE` |
| `COOKIE` | `SESSION` | `{{auth.sessionId}}` | `OVERRIDE` |
| `HEADER` | `X-CSRF-Token` | `{{auth.csrfToken}}` | `OVERRIDE` |

Nếu CSRF gắn với session cookie, luôn extract cả hai từ cùng login/refresh flow để tránh ghép state của hai phiên khác nhau.

Nếu token đổi theo từng trang hoặc form, với traffic live và Manual Testing hãy dùng [CSRF token tự cập nhật](SESSION_RENEWAL.md#csrf-token-tự-cập-nhật) thay cho rule `X-CSRF-Token` ở trên: để cả hai thì rule thắng. Access Testing không dùng tính năng đó nên vẫn cần rule.

### Login bằng form HTML hoặc SSO: để Corestra tự tìm hidden field

Không cần viết regex cho từng hidden field. Capture cả chuỗi login (trang có form → POST login → các redirect), chọn các
request đó rồi gửi vào Flowise trong một lần, hoặc nháy chuột phải tab flow → **Analyze & apply rules…**, hoặc bấm
**Suggest** ở step nhận giá trị. Ngoài JSON, header và cookie, Corestra đọc thêm trong response đã lưu:

| Nguồn | Ví dụ | Rule tạo ra |
| --- | --- | --- |
| `<input name value>`, `<meta name content>` | `csrf_token`, `__VIEWSTATE`, `__EVENTVALIDATION`, `SAMLResponse`, meta `csrf-token` | REGEX trên body, group 2, transform `htmlDecode` |
| Tham số trong URL `action` của form | trang login Keycloak: `session_code`, `execution`, `tab_id` | REGEX trên body, transform `urldecode` |
| Tham số query/fragment của header `Location` | OAuth `code`, `state`; `SAMLRequest`, `RelayState` | REGEX trên headers, transform `urldecode` |
| Cookie URL-encode mà header sau gửi bản đã decode | Laravel `XSRF-TOKEN=abc%3D` → `X-XSRF-TOKEN: abc=` | COOKIE, transform `urldecode`, biến `XSRF-TOKEN_decoded` |

- Chỉ đề xuất giá trị mà request sau **thật sự gửi**; hidden field khác trong trang không hiện ra. Corestra không gửi request nào.
- Rule là rule thường trong tab **Rules**, sửa được. Regex bám theo tên field, không phụ thuộc thứ tự thuộc tính hay kiểu
  dấu nháy. Hai form dùng cùng tên field nhưng khác giá trị (ví dụ `__RequestVerificationToken`): rule được gắn vào form
  theo path của `action`, rồi `id`, rồi `name`, lấy cái đầu tiên mà form kia không có; không có cái nào thì không đề xuất.
  Trang lúc capture chỉ có một form thì rule không gắn vào form đó: nếu lần sau trang có thêm form khác, hãy kiểm tra lại rule.
- ASP.NET nhiều postback: mỗi trang có `__VIEWSTATE` riêng nên có `{{__VIEWSTATE}}`, `{{__VIEWSTATE2}}`…, mỗi step dùng của trang
  đầy đủ gần nhất trước nó. Response UpdatePanel (`|hiddenField|__VIEWSTATE|…`) không được đọc: **Suggest** để dòng khớp theo tên
  ở trạng thái không tick và nêu step đã trả giá trị mới hơn; hãy tự thêm extract rule cho step đó.
- Chữ hoặc URL không có chữ số (`Login`, tên client, `redirect_uri`), số lấy từ trang (`id=100236`, lần sau có thể là
  dòng khác) và, ở field khác tên, mọi giá trị không giống token (ngày, phiên bản) là **LOW**: vẫn liệt kê nhưng không tick, không tự áp.
- Cookie được cấp lại ở response sau (`laravel_session`, `XSRF-TOKEN` xoay) có extract rule riêng cho từng lần (`{{laravel_session2}}`), không còn bị coi là xung đột.
- Chưa đọc: response UpdatePanel của ASP.NET, field gửi trong form multipart, giá trị nằm trong link (`<a href>`), trong JavaScript, trong
  `<select>`/`<textarea>`, field đứng sau một thuộc tính có chứa `<` hoặc `>`, giá trị có khoảng trắng hoặc xuống dòng, và phần trang sau 2 MB đầu. Giá trị dài tối đa 256 K ký tự.

## 4. Hai cookie hoặc nhiều cookie

Tạo một rule cho từng cookie:

```text
COOKIE / SESSIONID / {{auth.sessionId}} / OVERRIDE
COOKIE / ROUTEID   / {{auth.routeId}}   / OVERRIDE
```

Không tạo một rule có target `Cookie` và value chứa toàn bộ chuỗi cookie. Location `COOKIE` yêu cầu target là tên từng cookie.

## 5. API key cố định

Nếu mỗi actor có API key riêng nhưng không cần login flow:

1. Chọn provider `Manual` cho Auth Profile.
2. Trong **Headers**, nhập:

```text
X-API-Key = actor-specific-key
```

Nếu API key cần dùng trong template body/query, đặt thêm trong **Auth Variables**:

```text
apiKey = actor-specific-key
```

Sau đó dùng `{{auth.apiKey}}`.

## 6. Basic authentication

Với header đã encode sẵn, manual profile:

```text
Authorization = Basic dXNlcjpwYXNz
```

Nếu login flow tạo giá trị base64, extract thành `basicCredential` và dùng:

```text
HEADER / Authorization / Basic {{auth.basicCredential}} / OVERRIDE
```

## 7. Token trong query string

```text
QUERY / access_token / {{auth.accessToken}} / OVERRIDE
```

Query injection chỉ URL-encode giá trị mới ghi và tên khi thêm param mới, giữ nguyên các param khác (ví dụ `path=/login.php`). `OVERRIDE` thay giá trị của mọi param trùng tên tại vị trí cũ; `APPEND` thêm một param cùng tên; `SKIP_IF_PRESENT` giữ nguyên request nếu đã có tên đó. Không đặt dấu `?` hoặc `=` trong Target.

## 8. Device ID, nonce hoặc hash trong login

Giá trị riêng theo actor nhưng ổn định nên đặt trong **Credentials**:

```text
deviceId = device-alice
loginHash = precomputed-hash-alice
```

Login flow inject bằng variable key `credentials.deviceId` và `credentials.loginHash`. Nếu hash phải tính lại theo timestamp hoặc nonce, hãy tạo giá trị bằng setup flow hoặc Flowise transform phù hợp; không lưu một hash hết hạn làm credential cố định.

## 9. Refresh token rotation

Refresh flow inject `auth.refreshToken` và extract lại:

```text
accessToken
refreshToken
expiresIn
```

Nếu endpoint refresh nhận token trong `Authorization: Bearer ...`, tạo Inject Rule ở chính request refresh: Target `REQUEST_HEADER`, Selector `Authorization`, Value source `TEMPLATE`, Value template `Bearer {{auth.refreshToken}}`, Write strategy `OVERWRITE`. Dropdown biến và **Insert selected variable** giúp nhập placeholder. Xem [hướng dẫn template và transform](TRANSFORMS.md) để dùng `prefix:Bearer ` hoặc thử chain trong UI.

AuthManager merge extracted variables vào state hiện tại, nên refresh token mới sẽ thay refresh token cũ. Nếu flow không extract refresh token mới, giá trị cũ được giữ.

## 10. Validate bằng endpoint `/me`

Provider:

```text
Fallback: VALIDATE_THEN_REFRESH_THEN_LOGIN
Validate Flow: GET /api/me
Success rule: STATUS_CODE / 200
Failure rule: STATUS_CODE / 401
```

Validate flow nhận auth state của profile. Nó có thể dùng Inject Rule trong chính flow với `auth.accessToken` hoặc `auth.sessionId`.

**Whoami thay cho validate flow (Access pre-run check).** Auth Provider > **Check > Whoami**: nhập request thô (ví dụ `GET /api/me HTTP/1.1` + header) và **Target** (`https://host[:port]`; để trống thì lấy từ URL đầy đủ ở dòng đầu hoặc header `Host`). Request được gửi như actor: áp injection của provider và Auth State của actor, render `{{auth.*}}`/`{{credentials.*}}`. Card "Whoami succeeded" giống success rule; không có card nào thì mọi status 2xx là đạt. Khi provider có whoami, bước kiểm tra actor trước plan Access dùng nó (lỗi thì login lại một lần rồi gửi lại) thay vì validate flow. **▶ Check now as** (chọn Auth Profile) lưu provider, login khi cần, gửi whoami rồi hiện status, lý do và đoạn đầu body (cũng ghi vào Log). Xoá hết nội dung request = tắt whoami.

## 11. Anonymous actor

Tạo manual profile `Anonymous`, không nhập headers/cookies/variables. Dùng profile này cho Matrix row cần xác nhận endpoint có chặn unauthenticated request.

Đảm bảo target template không chứa Authorization hoặc Cookie hardcoded.

## 12. Các trường hợp hiện chưa hỗ trợ trong Auth Provider injection

Provider injection hiện thực thi `HEADER`, `COOKIE`, `QUERY`. Các location `BODY_JSON`, `BODY_FORM`, `PATH` trong dữ liệu cũ sẽ sinh warning và không sửa request.

Khi auth material bắt buộc nằm ở body hoặc path:

- Đưa nó vào Access Template dưới dạng `{{auth.variableName}}`; hoặc
- Dùng Flow Target với Flowise Inject Rule phù hợp.

Auth success/failure rule thực thi `STATUS_CODE`, `HEADER_EXISTS`, `BODY_CONTAINS`, `BODY_NOT_CONTAINS` và `JSON_PATH`. Với `JSON_PATH`: Expression là JSON path trong body response (ví dụ `$.data.access_token`, `$.errors[?(@.code=='TOKEN_EXPIRED')]`); Expected Value để trống nghĩa là path tồn tại với giá trị khác null, nếu điền thì phải có một giá trị khớp đúng bằng nó. `CUSTOM` trong dữ liệu cũ vẫn không được thực thi.

## 13. Chẩn đoán nhanh

| Hiện tượng | Kiểm tra |
| --- | --- |
| Login chạy trước mọi target | Login có extract expiry chưa; Auth State TTL có đang bằng `0` không. |
| Alice dùng token của Bob | Matrix row chọn đúng profile chưa; credentials có tách profile không; template có token hardcoded không. |
| Cookie không xuất hiện | Target của COOKIE phải là tên cookie; biến `auth.*` có tồn tại sau login không. |
| Bearer thành `Bearer Bearer ...` | Token extract đã chứa prefix; bỏ prefix ở template hoặc dùng `stripPrefix:Bearer `. |
| Refresh thành công nhưng target vẫn 401 | Kiểm tra refresh flow có extract token mới và provider injection dùng đúng tên biến không. |
| 403 gây login lại | Bỏ failure rule 403 nếu 403 là authorization denial hợp lệ. |
| Dry Run unresolved `auth.*` | Profile chưa có cached state; chạy auth live một lần hoặc dùng state mẫu khi kiểm tra template. |

## 14. Tạo nhanh từ mẫu OAuth 2.0 / OIDC

**Auth Providers > + > New provider from template…** sinh sẵn provider và các flow Flowise; không gửi request nào cho tới khi login chạy. Điền **Token endpoint**, **Client id**, **Client secret** (để trống với public client), **Scope**, **Audience** (tuỳ chọn), **Client authentication** (`HTTP Basic header` hoặc gửi trong body). Ô **Issuer** + nút **Discover** gửi đúng một GET tới `<issuer>/.well-known/openid-configuration` để điền token/authorization endpoint; endpoint nằm trên host khác host của issuer sẽ hiện cảnh báo ghi rõ hai host (kiểm tra trước khi login).

Mọi mẫu đều tạo: login flow (một request token, các tham số là Inject Rule của Flowise), extractor `access_token → accessToken`, `refresh_token → refreshToken`, `id_token → idToken`, `expires_in → expiresIn` (hạn của Auth State), injection `Authorization: Bearer {{auth.accessToken}}`, success rule "đã extract `accessToken`", failure rule 401 (chỉ tick **Session lost on … also 403** khi API trả 403 cho token hết hạn; nếu không, một 403 từ chối hợp lệ sẽ làm login lại và gửi lại). Client id/secret, scope, audience, redirect URI nằm ở **default variables** của flow (Flow settings > Variables); credential cùng tên trong Auth Profile (`client_id`, `client_secret`, …) sẽ thay giá trị đó cho actor ấy. Sau khi tạo, mọi thứ vẫn sửa được như provider bình thường.

| Mẫu | Flow | Credential của Auth Profile |
| --- | --- | --- |
| Client credentials | Login (`grant_type=client_credentials`) | không cần; hoặc `client_id` / `client_secret` để đăng nhập bằng client khác |
| Resource owner password | Login (`grant_type=password`) + Refresh | `username`, `password` |
| Refresh token (rotating) | Login (`grant_type=refresh_token`) | `refreshToken` = token đầu tiên; mỗi lần login lưu token mới nhất vào Auth State và lần sau dùng token đó (rotation) |
| Authorization code + PKCE | Login + Refresh | chế độ cookie: `idpCookie` (session cookie của IdP); chế độ dán URL: không cần |

Authorization code + PKCE cần thêm **Authorization endpoint**, **Redirect URI** và cách lấy code:
- **IdP session cookie**: bước 1 gửi request authorize (`response_type=code`, `state`, `code_challenge={{pkce.challenge}}`, `S256`) kèm `Cookie: {{idpCookie}}` rồi lấy `code` từ header `Location`; bước 2 đổi code lấy token với `code_verifier={{pkce.verifier}}`. IdP phải redirect thẳng về (đã có session và consent); Corestra không tự follow redirect. Nếu cần đăng nhập IdP trước, capture các bước đó vào trước bước 1 và extract cookie vào biến `idpCookie`.
- **Dán redirect URL**: mỗi lần login hiện hộp thoại chứa authorize URL của lần chạy này; mở URL trong trình duyệt, đăng nhập, rồi dán địa chỉ được chuyển tới (hoặc chỉ code). Nhờ refresh flow, bạn chỉ bị hỏi lại khi refresh thất bại.
