# GraphQL và WebSocket

Corestra đọc được request GraphQL và mở được WebSocket dưới tên nhiều actor. Không có verdict tự động: bạn tự đọc kết quả.

## 1. Corestra nhận ra request GraphQL thế nào

Một request là GraphQL khi body là:

- JSON `{"query": "...", "operationName": "...", "variables": {...}}`;
- mảng JSON các object như trên (batch);
- body `Content-Type: application/graphql` (chỉ có document);
- hoặc GET không có body với `?query=...&variables=...` (Auto Trigger, Insights).

Persisted query (chỉ có `operationName` + `extensions`, không có `query`) được nhận theo tên.

Mỗi operation được viết thành nhãn:

| Trường hợp | Nhãn |
| --- | --- |
| Có tên | `mutation UpdateUser` |
| Ẩn danh | `query user,viewer` (tên các root field) |
| Persisted query | `operation GetUser` |

Tên operation: `operationName` nếu có, nếu không thì operation có tên đầu tiên trong document. Body hỏng hoặc không phải GraphQL thì coi như không phải GraphQL (không báo lỗi). Document lớn hơn 1 MiB không được đọc.

## 2. Dùng operation để chọn request

- **Session Handler > Scope**: điều kiện **GraphQL operation**, regex chạy trên nhãn của từng operation (chỉ cần một operation khớp). Ví dụ `^mutation (UpdateUser|DeleteUser)$`. Pattern trống = mọi request GraphQL. Lưu ý: điều kiện này parse body của **mọi** live request mà nó được kiểm tra; đặt nó cùng `HOST`/`PATH` trong một rule để chỉ request tới endpoint GraphQL mới phải parse.
- **Flowise > Trigger**: Match on **GraphQL operation**, cùng cú pháp. Batch khớp nếu một operation khớp.
- **Manual Testing > Compare**: cột Step hiện `tên step · mutation UpdateUser`; chi tiết cặp có dòng "GraphQL operation identical/differs" để biết hai actor có gửi cùng operation không.
- **Access Testing > Insights**: có mutation ⇒ state-changing, chỉ query/subscription ⇒ read-only (lý do ghi tên operation). Id trong `variables` được tìm thấy, kể cả khi `variables` là chuỗi JSON hoặc nằm trong query string của GET.

## 3. Template GraphQL trong Access Testing

Chuột phải một template trong **Access Testing > Templates**:

### Split GraphQL batch into one template per operation

Body là mảng batch (≥ 2 operation) → thêm một template cho mỗi operation, ngay sau template gốc, tên `<tên> · mutation X`. Template batch vẫn giữ. Template không phải batch → toast báo, không làm gì.

### GraphQL alias variants…

Kỹ thuật IDOR / bypass rate limit kinh điển của GraphQL: hỏi cùng một root field nhiều lần trong một request, mỗi lần một alias và một giá trị khác.

1. Chọn **Root field** và **Argument** (ví dụ `user` / `id`).
2. Nhập giá trị, mỗi dòng một giá trị; hoặc chọn một key ở **Values from Data Profiles** để điền giá trị của key đó từ mọi Data Profile (id của các user khác).
3. **Add template**.

Kết quả: field gốc giữ nguyên ở đầu (biến `$id` vẫn được dùng), sau đó là `v1: user(id: 7) { name } v2: user(id: 8) { name }`. Số nguyên được viết dạng số, trừ khi argument gốc là chuỗi `"..."`.

Cả hai thao tác giữ `{{placeholder}}` (kể cả placeholder không có ngoặc kép như `{"id": {{data.userId}}}`), HTTP version, header, và không gửi request nào. Template mới được phân loại lại (Insights) và tính lại placeholder.

Giới hạn: alias variants cần field viết trực tiếp trong operation (không lấy từ named fragment) và body chỉ có một operation (batch thì split trước). Body JSON được Jackson ghi lại: cách escape có thể khác, giá trị không đổi.

## 4. Open this WebSocket as actors

1. Chuột phải request upgrade WebSocket (Proxy HTTP history, Repeater…) hoặc một message trong **Proxy > WebSockets history** → **Corestra → Open this WebSocket as actors…**.
2. Drawer mở ra (vẫn giữ khi đổi tab). Tick các actor (Auth Profile đang bật; profile Anonymous mặc định không tick) rồi nhấn **Connect**.
3. Với mỗi actor, request upgrade được chuẩn bị như Shadow replay: login nếu cần, xoá identity đã capture, thêm auth của actor, xoá `X-Corestra-User`. Burp mở một socket bằng đúng request đó (`api.websockets().createWebSocket(HttpRequest)`: gửi cả header và cookie).
4. Gõ message và nhấn **Send to all**: một text message tới mọi socket đang mở. Placeholder trong message được điền bằng giá trị riêng của từng actor (xem bên dưới).
5. Mỗi actor một cột: `→` đã gửi, `←` đã nhận, kèm giờ; frame binary hiện dạng hex. Socket không mở được ghi lý do (login failed, `Burp could not open the WebSocket: connection failed (server answered 403 Forbidden)`…); tooltip ở tiêu đề cột hiện request đã gửi.
6. **Reconnect** đóng rồi mở lại, log cũ được giữ và nối tiếp dưới dòng `reconnected`. Bấm ra ngoài khi socket còn mở chỉ cất tạm drawer; **Close sockets** hoặc nút **Close** mới đóng hết.

### Giá trị riêng của từng actor trong message

Nhiều app đăng nhập bằng message WebSocket đầu tiên. Nếu dán token của một user vào message, mọi socket đều thành user đó và kết quả so sánh sẽ sai. Hãy dùng placeholder:

```json
{"type":"auth","token":"{{auth.token}}"}
```

- Dùng được: `{{auth.*}}`, `{{credentials.*}}`, `{{totp:credentials.otp}}`, `{{runtime.*}}`, `{{profile.<tên>.<key>}}` và pipe transform, ví dụ `{{credentials.name | jsonEscape}}`. `{{profile.*}}` đọc đúng profile được nêu tên nên mọi actor nhận cùng một giá trị.
- **Insert variable…** (hoặc hotkey Insert session variable, mặc định Ctrl+Alt+V khi con trỏ ở ô message) liệt kê các biến của những actor đang tick.
- Giá trị được đọc lúc gửi, nên login lại xong thì lần gửi sau dùng token mới. Gửi message không tự login. Login đã hết hạn thì vẫn gửi, kèm một dòng ghi chú trong cột của actor.
- Mã TOTP đã dùng trong cửa sổ hiện tại sẽ đợi mã kế tiếp (thường tối đa 30 giây), như các đường gửi khác. Các actor được gửi lần lượt, nên những actor dùng chung một secret (hoặc cùng dùng `{{totp:profile.<tên>.…}}`) đợi nối tiếp nhau, mỗi actor một chu kỳ: 3 actor thì tối đa 3 chu kỳ.
- Giá trị có dấu ngoặc kép hoặc xuống dòng sẽ làm hỏng message JSON. Message vẫn được gửi, kèm một dòng ghi chú trong cột của actor; cách sửa: viết `"{{credentials.name | jsonEscape}}"`.
- Key có dấu cách hoặc dấu tiếng Việt dùng được ở đây, ví dụ `{{credentials.mật khẩu}}`; key chứa `|`, `{` hoặc `}` thì không, nên **Insert variable…** không liệt kê.
- Actor thiếu giá trị (kể cả giá trị rỗng), transform lỗi hoặc placeholder viết sai thì **không được gửi**: cột của actor có dòng `not sent: …` nêu placeholder nào và cần làm gì. Các actor khác vẫn được gửi. Dòng trạng thái dưới ô message ghi số actor đã gửi và chưa gửi.
- Profile Anonymous không có `auth.*` hay `credentials.*`, nên message chứa chúng không được gửi cho Anonymous.
- Ô message giữ nguyên template; mỗi cột hiện đúng nội dung đã gửi. Message không có `{{` được gửi y nguyên; `{{...}}` không phải của Corestra (ví dụ `{{7*7}}`) cũng được gửi như đã gõ. Chuỗi bắt đầu bằng `{{auth.`, `{{credentials.`, `{{runtime.`, `{{profile.`, `{{data.`, `{{session.` hoặc `{{totp:` luôn được hiểu là placeholder, nên payload như `{{session.clear()}}` không gửi được từ đây; `data.*` và `session.*` chỉ đọc qua `{{profile.<tên>.…}}`.

Corestra không xử lý riêng giao thức Socket.IO, SignalR hay STOMP: hãy gõ cả frame như app gửi.

Chỉ trong bộ nhớ (tối đa 2.000 message mỗi actor, 64K ký tự mỗi message). Log (area WebSocket): INFO khi mở, WARN khi không mở được.

Giới hạn của Montoya: handler nhận message chỉ gắn được sau khi socket đã mở, nên message server đẩy ngay lúc đó có thể bị lỡ. Chỉ gửi text message.

## 5. Kiểm tra nhanh trong Burp

1. Session Handler: profile có điều kiện GraphQL operation `^mutation UpdateUser$` → chỉ request đó được inject (xem view Sessions > Why this session).
2. Trigger GraphQL operation trên một step → gửi batch chứa operation đó qua Proxy → flow chạy.
3. Templates: split một batch, tạo alias variants với key Data Profile, Preview template mới.
4. WebSocket: mở một socket chat với hai actor, gửi `{"type":"whoami"}`, so hai cột; gửi `{"token":"{{auth.token}}"}`, mỗi cột phải hiện token của đúng actor đó; Logger thấy hai request upgrade với auth khác nhau.
