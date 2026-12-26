# Session Handler scope: nhiều host và điều kiện header

Scope quyết định **Session Profile nào được chọn cho một request**. Một profile vẫn dùng một flow login hoặc một linked Auth Profile; scope rule không tự đổi actor.

> **Lưu:** mọi thay đổi trong Session Handler chỉ áp vào traffic live sau khi bấm **Save** (Ctrl+S). Trước đó thanh dưới cùng ghi phần nào chưa lưu và
> nhắc rằng traffic live vẫn dùng bản đã lưu; **Revert** bỏ các thay đổi. Có hiệu lực ngay: công tắc Enabled, **⇄ Session**, các lệnh login, tab
> **State** và thứ tự danh sách.

## 1. Vì sao cấu hình nhiều host trước đây không chạy?

Scope Custom cũ là một danh sách điều kiện nối bằng **AND**. Hai dòng `HOST = api.example.test` và `HOST = admin.example.test` buộc request khớp cả hai host, nên không có request nào khớp nếu dùng hai pattern chính xác khác nhau.

Trường Pattern là **Java regex**, không phải danh sách host phân cách bằng dấu phẩy. `api.example.test,admin.example.test` cũng không biểu diễn hai host thay thế.

Scope mới hỗ trợ:

```text
Có rule riêng:   Shared AND (Rule 1 OR Rule 2 OR Rule 3 ...)
Không có rule:  Shared
Cả hai rỗng:    áp dụng cho mọi request (Custom scope không giới hạn)
```

Mỗi rule là một record logic: tất cả điều kiện trong record phải khớp **cùng một request**. Host của rule này không được ghép với header hay port của rule khác.

## 2. Đọc giao diện Scope và tạo cấu hình đầu tiên

Scope có ba khu vực, không cần tự gán tên nhóm cho từng dòng:

- **Bên trái:** danh sách rule, ví dụ `API`, `Admin`, và **Shared conditions (all rules)** — các điều kiện chung cho mọi rule.
- **Bên phải:** chỉ hiện các điều kiện của nhóm đang chọn. **Add condition** thêm vào đúng nhóm đó; **Remove condition** xóa dòng đang chọn.
- **Configuration preview:** tóm tắt tất cả nhóm đang nhập, hiển thị yêu cầu chung, các lựa chọn thay thế và lỗi cấu hình. Đây là bản xem trước cấu hình, không phải kết quả thử một request. Nếu trạng thái là **Not saved**, runtime vẫn dùng cấu hình hợp lệ đã lưu trước đó.

**Trong một rule, mọi điều kiện đều phải khớp cùng request. Giữa các rule, chỉ cần khớp một rule. Shared conditions luôn phải khớp. Nếu không có rule riêng, chỉ xét Shared conditions.** Khi chọn một dòng, hướng dẫn và ví dụ regex của loại điều kiện đó hiện dưới bảng.

Với cấu hình đơn giản, bạn không cần tạo rule: chọn **CUSTOM**, chọn **Shared conditions (all rules)**, nhấn **Add condition** và nhập điều kiện. Ví dụ `HEADER / X-User / ^Alice$` là đủ để áp dụng profile cho request có `X-User: Alice`, trên mọi host. Thêm HOST/PATH/PORT vào Shared nếu muốn giới hạn thêm; các điều kiện này nối bằng AND.

Nếu Shared và danh sách rule đều rỗng, **Custom scope áp dụng cho mọi request**. Giao diện ghi rõ **ALL requests** trong bản tóm tắt. Muốn chỉ áp dụng cho Target scope của Burp, chọn **BURP_TARGET_SCOPE**.

Ví dụ profile liên kết với Auth Profile Alice, chỉ áp dụng khi request có `X-User: Alice`, cho hai host khác nhau:

1. Trong **Session Handler**, chọn Session Profile của Alice; tạm bỏ Enabled trong lúc nhập cấu hình.
2. Mở tab **Scope**, chọn **CUSTOM**.
3. Nhấn **Add scope rule**. Rule mới được chọn tự động. Thay HOST regex `(?!)` bằng `^api\.example\.test$`. Nhấn **Rename rule** để đặt tên `API`.
4. Nhấn **Add scope rule** lần nữa, đặt HOST regex là `^admin\.example\.test$`, đổi tên rule thành `Admin`.
5. Chọn **Shared conditions (all rules)** ở bên trái. Nhấn **Add condition**, đổi Type thành `HEADER`, Header name thành `X-User`, Regex pattern thành `^Alice$`.
6. Đọc bản tóm tắt: header `X-User` phải là Alice, và host phải khớp API **hoặc** Admin. Kiểm tra trạng thái **Saved**, sau đó bật lại Enabled.

| Nhóm ở bên trái | Điều kiện cần nhập ở bên phải |
| --- | --- |
| Shared conditions (all rules) | HEADER · `X-User` · `^Alice$` |
| API | HOST · `^api\.example\.test$` |
| Admin | HOST · `^admin\.example\.test$` |

Request đến một trong hai host và có đúng header sẽ chọn profile Alice. Header vắng mặt, có giá trị Bob hoặc host khác sẽ không khớp profile này.

**Rename rule** đổi tên toàn bộ nhóm, không phải từng dòng; tên trống, trùng tên rule khác và tên dành riêng `Common` sẽ bị từ chối. **Remove rule** xóa cả nhóm. **Move condition to…** chuyển một dòng sang nhóm khác, hữu ích khi chuyển scope cũ. Trong dữ liệu lưu, Shared conditions vẫn dùng tên `Common` để giữ tương thích.

## 3. Mỗi host có port, protocol, path và header riêng

Ví dụ cùng một Session Profile cần được áp dụng trên hai endpoint có dấu hiệu traffic khác nhau:

| Type | Selector | Regex pattern | Scope rule |
| --- | --- | --- | --- |
| HOST | | `^api\.example\.test$` | API |
| PORT | | `^443$` | API |
| PROTOCOL | | `^https$` | API |
| PATH | | `^/api(?:/|$)` | API |
| HEADER | `X-User` | `^tester-api$` | API |
| HOST | | `^admin\.example\.test$` | Admin |
| PORT | | `^8443$` | Admin |
| PROTOCOL | | `^https$` | Admin |
| PATH | | `^/admin(?:/|$)` | Admin |
| HEADER | `X-User` | `^tester-admin$` | Admin |

Tạo từng rule bằng **Add scope rule**, đổi tên bằng **Rename rule**, sau đó chọn rule ở bên trái và nhấn **Add condition** để thêm PORT, PROTOCOL, PATH hoặc HEADER. Bảng ví dụ trên biểu diễn các nhóm cấu hình; giao diện chỉ hiện điều kiện của nhóm đang chọn.

Một request API có header `tester-admin` không khớp bằng cách lấy host từ record API và header từ record Admin. Port, protocol và path cũng phải khớp trong đúng record đó.

Các giá trị `tester-api` và `tester-admin` ở đây chỉ là dấu hiệu để lọc traffic. **Cả hai rule vẫn dùng cùng Auth Profile của Session Profile hiện tại.** Nếu thực sự cần Alice và Bob đăng nhập bằng tài khoản khác nhau, tạo hai Session Profile, mỗi profile liên kết actor tương ứng và dùng điều kiện header phù hợp. Có thể dùng cùng một login flow/Auth Provider được tham số hóa.

## 4. Ý nghĩa từng loại điều kiện

| Type | Dữ liệu được kiểm tra | Ví dụ |
| --- | --- | --- |
| HOST | Host/domain/IP của destination HTTP service | `(?i)^api\.example\.test$` |
| PORT | Port thực tế của destination service | `^(443|8443)$` |
| PROTOCOL | `http` hoặc `https` theo transport | `^https$` |
| PATH | Path của request, không gồm query string | `^/api(?:/|$)` |
| METHOD | HTTP method | `^(GET|POST)$` |
| HEADER | Giá trị của header có tên trong Selector | Selector `X-User`, pattern `^Alice$` |
| BODY | Body dưới dạng text | `"operation"\s*:\s*"read"` |

- Regex dùng `find()`, nên không tự yêu cầu khớp toàn bộ giá trị. Dùng `^…$` cho host, port, method hay giá trị header chính xác. Escape dấu chấm trong domain bằng `\.`; thêm `(?i)` nếu cần match không phân biệt hoa/thường.
- `HOST` có thể là domain hoặc IP; không nhập cả URL `https://...` vào HOST. Muốn lọc virtual host khác destination service, dùng thêm `HEADER` với Selector `Host` và regex phù hợp.
- `PORT` là port máy chủ đích, không phải port listener của Burp Proxy. API HTTPS thông thường dùng 443 dù Burp listener nằm ở `127.0.0.1:8080`.
- Tên header không phân biệt hoa/thường; giá trị vẫn theo regex của bạn. Corestra dùng giá trị của header đầu tiên có tên đó. Header phải tồn tại kể cả khi pattern trống hoặc là `.*`. Header tồn tại nhưng giá trị rỗng có thể khớp `^$`.
- Pattern trống có nghĩa không giới hạn giá trị. Riêng PORT/PROTOCOL vẫn cần metadata thực tế; nếu không biết metadata thì criterion không khớp, không tự đoán 443/https.
- Selector dùng cho HEADER (tên header) và JSON_PATH (JSON path trong body request, ví dụ `$.user.role` hoặc `$.items[?(@.type=='admin')].id`). Với JSON_PATH, regex chạy trên từng giá trị được chọn, chỉ cần một giá trị khớp; pattern trống nghĩa là path tồn tại; body không phải JSON thì không khớp. Không cần tạo criterion cho một thuộc tính mà bạn không muốn giới hạn.
- `GRAPHQL_OPERATION` (hiện là **GraphQL operation**): regex chạy trên nhãn từng operation GraphQL của body, ví dụ `^mutation UpdateUser$`; pattern trống = mọi request GraphQL. Điều kiện này parse body của mọi live request được kiểm tra, nên đặt cùng `HOST`/`PATH` của endpoint GraphQL. Xem [GraphQL và WebSocket](GRAPHQL_WEBSOCKET.md).

## 5. Chuyển scope cũ và kiểm tra cấu hình

Scope cũ được giữ nguyên ý nghĩa AND khi mở lại project. Các dòng cũ hiển thị trong **Shared conditions (all rules)**. Nếu có nhiều HOST ở nhóm này, bản tóm tắt nhắc rằng các host vẫn phải khớp đồng thời.

Để chuyển hai host thành các lựa chọn thay thế, tạo hai rule bằng **Add scope rule** rồi cấu hình HOST của từng rule. Chọn nhóm Shared, xóa các HOST cũ đã được thay thế; giữ lại các yêu cầu chung. Nếu header/path trước đây chỉ dành cho một host, chọn dòng đó và dùng **Move condition to…** để chuyển sang đúng rule. Tạm tắt profile trong lúc chuyển và chỉ bật lại khi bản tóm tắt đúng, trạng thái Saved.

Regex sai hoặc HEADER thiếu Selector sẽ báo **Not saved**, không ghi đè cấu hình hợp lệ trước đó. Hoàn tất các ô rồi kiểm tra trạng thái Saved. Regex được compile khi tạo criterion, không compile lại cho từng request.

Rule mới bắt đầu bằng HOST regex `(?!)`, nghĩa là không khớp gì cho đến khi bạn sửa. Xóa điều kiện cuối của một rule sẽ để lại HOST `(?!)` để nhóm rỗng không vô tình khớp tất cả host.

Xóa rule sẽ xóa cả nhóm khỏi danh sách, không tạo `Empty custom scope` hay condition HOST thay thế. Sau khi xóa rule cuối cùng, profile vẫn áp dụng nếu request khớp mọi Shared condition. Nếu Shared cũng rỗng, Custom scope áp dụng cho mọi request. Bản tóm tắt ghi rõ chế độ đang áp dụng; không có rule match-all mặc định cần giữ hay xóa. Trạng thái được giữ khi lưu/mở project và chuyển qua lại giữa Burp Target scope và Custom.

Các placeholder `Empty custom scope` do bản cũ tự tạo được loại bỏ khi đọc cấu hình; trường cũ `requireMatchingRule` không còn chặn Shared-only scope. Cấu hình còn Shared thì xét Shared, không còn gì thì match-all, thống nhất giữa runtime và giao diện. Các rule do người dùng tạo với điều kiện riêng được giữ nguyên.

Chế độ **BURP_TARGET_SCOPE** tiếp tục dùng Target scope của Burp; bảng Custom không tham gia matching. Các điều kiện Custom vẫn được lưu để bạn chuyển lại.

## 6. Nguồn request: Proxy, Repeater, … và extension khác

**Requests from** (đầu tab **Scope**, áp dụng ở cả hai chế độ scope) chọn traffic live nào profile xử lý: **All Burp tools** (mặc định, profile cũ giữ nguyên) hoặc **Only:** Proxy, Repeater, Intruder, Scanner, Other (Target, Sequencer, Organizer, Burp AI, Recorded login replayer). **Also requests sent by other extensions** là lựa chọn riêng, phải tick rõ: bật nó thì request do extension khác gửi (ví dụ một extension fuzz) được gắn session này. Burp chỉ cho biết request đến từ một extension, không cho biết extension nào, nên hãy giữ scope hẹp (ví dụ header `X-Corestra-User`): request khớp scope của mọi extension đều nhận session, kể cả các công cụ như Autorize cố tình gửi session của user khác. Nguồn không được tick thì profile không khớp, request rơi xuống profile kế tiếp và cuối cùng là General. Dòng đầu của ô Preview nhắc lại lựa chọn này. Request do chính Corestra gửi (Flowise, Manual Testing, Access) không bao giờ bị lọc. Với profile standalone, cột **Tools** trên từng rule injection/extraction vẫn lọc hẹp thêm: rule chỉ cho một tool mà profile đã tắt thì không bao giờ chạy. **Select session** (Ctrl+Alt+S) hiện profile không nhận request Repeater là không chọn được (`not applied to Repeater requests`).

Ví dụ: một extension fuzz nằm trên Corestra gửi request bằng API của Burp, nên Burp báo tool là **Extensions**. Mở Session Profile của user cần dùng, tab **Scope**, tick **Also requests sent by other extensions**, và để request của extension mang header `X-Corestra-User: <tên>` (hoặc giới hạn bằng host/path). Từ đó request của extension được inject session của user này; các extension khác không mang header đó thì không bị ảnh hưởng.

## 7. Kiểm tra trong Burp

1. Gửi request đến host đã cấu hình, đúng port/path và có đúng header `X-User`.
2. Kiểm tra Logger/request gửi đi có session của profile mong muốn.
3. Thử bỏ header, đổi header, đổi host hoặc port; profile đó phải không được chọn.
4. Kiểm tra host thứ hai với đúng bộ điều kiện của rule thứ hai.

Nếu nhiều Session Profile cùng khớp, hệ thống vẫn chọn profile đầu tiên và đưa cảnh báo. Nếu không có custom profile khớp, **General** vẫn có thể được chọn nếu đang bật và scope của General khớp; hãy kiểm tra General khi thấy injection ngoài dự kiến. Các giới hạn tool của injection/extraction rule vẫn áp dụng như trước, sau khi profile đã khớp theo **Requests from**.

Xem thêm [hướng dẫn chung](../USAGE.md), [Keep-alive](KEEP_ALIVE.md) và [session renewal](SESSION_RENEWAL.md).

## PwnFox: mỗi màu container là một user

Nút **PwnFox colours…** (Authentication > Session Handler, cạnh **Send with session…**) gán mỗi màu container của PwnFox (blue, cyan, green, yellow, orange, red, pink, magenta) cho một Auth Profile. Request từ container có màu đã gán (header `X-PwnFox-Color`) dùng Session profile linked của Auth Profile đó (tìm theo liên kết, nên profile bị đổi tên như "admin (2)" vẫn đúng), và không bao giờ rơi về General (user tắt hoặc không có profile linked → Corestra trả 503). Container gửi màu tới mọi site nó mở, nên session chỉ được thêm khi request nằm trong Burp target scope hoặc khớp các điều kiện không phải header của chính profile đó (ví dụ login host); host khác không nhận session (Log ghi WARN một lần cho mỗi host, hộp thoại PwnFox colours… liệt kê các host đã bỏ qua). Nếu request đã có `X-Corestra-User` thì header đó thắng. Màu chưa gán: Log ghi WARN một lần cho mỗi màu, request đi theo scope bình thường. Header `X-PwnFox-Color` luôn bị gỡ trước khi request đi ra. Cài đặt lưu theo project.

## Dùng session đã chọn cho cả auto-trigger flow

Bật **Use the session of the triggering request for the whole run** trong view **Trigger** (thanh icon, mục **As whom**) của request để các bước snapshot cùng dùng session đã chọn. Không cần thêm header chọn actor vào từng snapshot. Origin mặc định giới hạn theo request kích hoạt; session đổi giữa chừng thì flow dừng. Xem [hướng dẫn ràng buộc session cho flow](TRIGGER_SESSION.md).

## Thao tác nhanh: view Sessions trên rail

Biểu tượng chìa khoá ở đầu nhóm Live traffic của rail bên phải ( phím `Ctrl+Alt+U`, đổi được trong Project > Hotkeys; command palette: "Open Sessions") mở view **Sessions**. Sub-tab **Authentication > Session Handler** vẫn là nơi sửa scope, rule và state; view này chỉ để thao tác nhanh khi đang test ở tab khác.

- **Variables in Proxy** (công tắc thứ hai, mặc định tắt): render mọi `{{biến}}` (`{{credentials.…}}`, `{{auth.…}}`, `{{profile.<tên>.…}}` …) trong traffic Proxy tới các host được phép; **Settings…** mở **Project > Variables** để chọn loại biến và host. Xem [Transforms](TRANSFORMS.md).
- **Live session handling** (công tắc trên cùng, lưu theo project, mặc định bật): tắt để tạm dừng mọi thứ Session Handler làm trên traffic live của Burp — inject session, live extract, re-login/resend và Burp session rules ("Corestra: run prerequisite flows"). Request đi qua nguyên vẹn. Flowise, Manual Testing và Access Testing **không** bị ảnh hưởng. Khi đang tạm dừng, biểu tượng trên rail có chấm cam và tooltip ghi "paused"; Log ghi một dòng INFO mỗi lần bật/tắt (từng request bị bỏ qua chỉ ghi ở mức DEBUG).
- **Sessions | Why this session** (công tắc trên thanh trên cùng): trang **Why this session** liệt kê 200 request live gần nhất mà Session Handler đã xem, mới nhất trước (chỉ runtime, không lưu; **Clear** để xoá): giờ, tool, request, session đã dùng (`Nguồn ⇄ Đích` khi bind, `none` khi không có), lý do (`X-Corestra-User: Bob`, `PwnFox green → Bob`, `scope: Host ~ ^api$ · rule 'Admin'`, `General (no other profile matched)`, `Send with session: chosen in the dialog`, `no session profile matches this Proxy request`, `live session handling is paused`) và kết quả (`sent with session`, `stopped: Corestra 503 (…)`, `dropped (…)`, `sent anyway: session not ready (…)`), kèm phía response (`session lost, re-login, resent`). **Show** lọc theo session (hoặc **No session**). Chọn một dòng để xem lý do, các injection rule đã chạy và rule không đổi gì (kèm lý do), request Corestra đã gửi và response trong editor của Burp. Request và response được giữ dạng bản sao tối đa 64 KB mỗi message, tổng 8 MB (cũ nhất bị bỏ trước). Request do chính Corestra gửi (Flowise, Manual Testing, Access, resend) không được liệt kê.
- Mỗi Session profile một dòng, theo thứ tự ưu tiên match: avatar (như danh sách Session Handler; mờ = tắt), tên, trạng thái (`12 min left`, `valid · no expiry`, `expired`, `not authenticated`, `no user` = slot linked chưa có user, `disabled`, `user or provider off` = Auth Profile hoặc Auth Provider của nó đang tắt, `JWT ended · still sent`, `expiry passed · still sent`), dòng phụ ghi Auth Provider (hoặc Standalone) và lần đổi auth gần nhất kèm giờ và trace id để tìm trong Log.
- **⇄** (chỉ profile Linked): bind nhanh sang session của profile khác, cùng luật với dải "⇄ Session" trong Session Handler (một bước, chỉ runtime); ↺ quay về session của chính nó. Profile đang được profile khác dùng hiện "⇄ used by …".
- **▶ Auth ▾**: cùng menu Run Auth Now (Login, Refresh, Validate, Keep-alive, …), chạy nền; mục không chạy được vẫn hiện kèm lý do.
- **Open**: chuyển sang **Authentication > Session Handler** và chọn đúng profile đó.
- **Công tắc** ở mép phải: bật/tắt profile (tắt sẽ hỏi lại, kèm hệ quả). Ô Enabled ở header drawer Auth Provider/Profile cũng là công tắc; tiêu đề drawer có icon kiểu đăng nhập hoặc avatar.
