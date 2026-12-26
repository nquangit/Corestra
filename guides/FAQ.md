# Hỏi đáp nhanh (FAQ)

> Bản trên wiki: [VI-FAQ](https://github.com/nquangit/Corestra/wiki/VI-FAQ) · [English](https://github.com/nquangit/Corestra/wiki/FAQ)

Những câu hỏi về cách Corestra được thiết kế: session sống ra sao, ai gửi request nào, vì sao một số việc
cố tình **không** tự động. Mỗi câu trả lời ngắn; chi tiết nằm ở trang được link.

## Triết lý chung

### Corestra có tự gửi request khi tôi không bảo không?

Không, trừ khi một thứ bạn đã bật yêu cầu việc đó. Các nguồn tự gửi duy nhất:

- **Session Handler**: login khi một request khớp scope gặp state cũ/thiếu; login lại khi response khớp
  Failure rule; chạy **Scheduler**/keep-alive theo lịch bạn đặt.
- **Auto Trigger**: chạy flow khi một request live khớp trigger rule của step.
- **Global Retry**: gửi lại response khớp retry rule.
- **Watch**: probe trước/sau khi bạn bật watch hoặc poller.

Không có rule thì không có gửi. Ba đường xử lý traffic live (Session Handler, Auto Trigger, Global Retry) độc
lập với nhau; tắt từng cái khi khoanh vùng lỗi ([Xử lý sự cố](https://github.com/nquangit/Corestra/wiki/VI-Troubleshooting)).

### Corestra có xử lý lại chính request nó gửi không?

Không. Mọi request Corestra gửi (flow, Manual Testing, Access, re-login, resend) được đánh dấu nguồn gốc, nên
Session Handler, Auto Trigger và Global Retry bỏ qua chúng. Nhờ vậy không có vòng lặp login → inject → login.

### Có dùng AI/LLM hay gửi dữ liệu ra ngoài không?

Không. Phần "Suggest", "Analyze & apply rules", Insights của Access Testing là heuristic tất định, giải thích
được, chỉ đọc dữ liệu đã capture và không bao giờ tự gửi traffic. Corestra không gọi dịch vụ ngoài nào.

### Vì sao Manual Testing và Watch không tự kết luận "lỗi/không lỗi"?

Cố ý. Manual Testing và Watch là công cụ quan sát: chúng so sánh, tô màu khác biệt, xếp số trước/sau, còn kết
luận là của người test. Một verdict tự động trên dữ liệu chưa hiểu dễ tạo false positive mà người dùng tin
theo. Chỉ **Access Testing** có verdict, và verdict đó dựa trên **Expected** + Evaluation Profile do bạn khai
báo ([Ma trận và kết quả](https://github.com/nquangit/Corestra/wiki/VI-Access-Testing-Matrix-and-Results)).

### Vì sao UI hiện token, cookie, mật khẩu ở dạng thô?

Người pentest cần thấy giá trị thật để kiểm chứng; che đi chỉ làm chậm và gây nhầm. UI không che, chuỗi dài
được wrap. Finding draft được che secret; file export project giữ nguyên mọi giá trị, nên hãy coi file đó là dữ liệu nhạy cảm. Copy trong
bảng mặc định lấy `{{placeholder}}`, muốn giá trị thô thì dùng Copy value (Ctrl+Shift+C).

### Dữ liệu được lưu ở đâu?

- Flow, Auth/Session profile, state, cấu hình Access: trong **project Burp** (mất khi dùng temporary project).
- Hotkey, kích thước dialog, các tuỳ chọn extension: preference của Burp (dùng chung mọi project).
- Không lưu: Log (ring buffer trong RAM), session bind, kết quả compare đang cache.
- Dữ liệu lưu bị hỏng được chuyển sang vùng cách ly và ghi log, không bị ghi đè bằng mặc định.
- Export project ghi đầy đủ giá trị, gồm cả secret; Import **Merge** chỉ gộp flow, manual draft và watch.

### Làm sao biết Corestra vừa làm gì và vì sao?

Mở view **Log** trên rail bên phải. Corestra ghi việc nó đã làm (INFO) và lý do nó bỏ qua (DEBUG), mỗi request
live có trace `L-<message id>`, mỗi lần chạy có `M`/`F`/`A`/`S`/`T`/`W-n`. Đặt level DEBUG khi cần giải thích
"vì sao request này không được inject" ([Log](https://github.com/nquangit/Corestra/wiki/VI-Log)).

## Session

### Session được quản lý thế nào?

Ba lớp, mỗi lớp một trách nhiệm:

| Lớp | Trả lời câu hỏi | Ở đâu |
| --- | --- | --- |
| **Auth Provider** | Ứng dụng login/refresh/validate thế nào, inject vào đâu, khi nào coi là mất session | Authentication |
| **Auth Profile** | Ai (actor): credentials và **state** (token, cookie) của người đó | Authentication |
| **Session Profile** | Request live nào dùng actor nào (scope, thứ tự ưu tiên, scheduler) | Session Handler |

Session Profile **linked** chỉ trỏ tới một Auth Profile, nên state được dùng chung: một lần login từ traffic
Repeater cũng làm mới state cho Manual Testing của actor đó. Profile **standalone** (legacy) tự chạy một flow
login và giữ state riêng. Tạo Auth Profile mới sẽ tạo sẵn một Session Profile linked, đang tắt, scope theo
`X-Corestra-User` ([Session Handler](https://github.com/nquangit/Corestra/wiki/VI-Session-Handler)).

### Khi session hết hạn thì chuyện gì xảy ra?

"Hết hạn" là theo đồng hồ của Corestra (TTL/expiry), không phải server:

1. Request khớp scope đến khi state đã cũ hoặc chưa có → Corestra **login theo yêu cầu** trước, rồi mới gửi.
   Các request khác của cùng actor chờ lần login đó, không login song song.
2. Nếu bật **Scheduler**, session được làm mới (hoặc chạy keep-alive flow của provider) trước khi hết hạn, nên
   request không phải chờ.
3. Nếu token là JWT mà một injection rule đang dùng, Corestra coi session hết hạn sớm hơn `exp` một chút
   (30 s, hoặc 20% thời gian còn lại với token ngắn). Việc này chỉ rút ngắn expiry, không kéo dài; token còn
   < 10 s bị bỏ qua để không tạo vòng login.

Provider có **State TTL = 0** nghĩa là authenticate cho mọi target (Access Testing), không phải "không bao giờ
hết hạn"; với profile standalone, **TTL = 0** mới là không hết hạn.

### Server huỷ session sớm (401, redirect về login) thì sao?

TTL không thể biết điều đó, nên Corestra dựa vào **Failure rule** bạn khai báo (provider cho linked, chính
profile cho standalone). Không có Failure rule thì Corestra không làm gì. Khi một response live khớp:

- Login lại **một lần cho mỗi session bị mất**; các response khác của cùng session đó được gửi lại bằng session
  mới mà không login thêm.
- Login lại thất bại → chờ 30 s mới thử tiếp, để Intruder/Scanner không dội endpoint login hay khoá tài khoản.
- Request gốc được gửi lại **tối đa một lần**, chỉ khi method nằm trong **Live resend** (mặc định `GET, HEAD,
  OPTIONS`). Path khớp logout/signout/revoke không bao giờ kích hoạt login lại.
- Trang lỗi không bao giờ được dùng làm nguồn extract.

### Vì sao POST không được tự gửi lại sau khi login lại?

Vì POST/PUT/DELETE thường thay đổi dữ liệu server: gửi lại có thể tạo đơn hàng hay chuyển tiền hai lần. Mặc định
chỉ gửi lại method an toàn. Thêm method vào **Live resend** khi chắc chắn thao tác đó chịu được việc gửi hai lần.

### Request đang bay khi session được làm mới thì sao?

Trong lúc một profile đang login, request khớp scope sẽ chờ rồi render toàn bộ injection rule từ state **mới
nhất**, nên các cookie như `JSESSIONID` và `token` luôn cùng một lần login. Response của request gửi trước lần
làm mới không thể ghi đè state mới. Request đã được chuẩn bị trước đó vẫn đi với session nó đã được chuẩn bị.

### Session mới rồi mà request vẫn bị đẩy về trang login?

Thường do request mang cookie mới nhưng hidden field (page ID, processor ID, CSRF) của form mở **trước** khi
login lại. Session Handler chỉ làm mới authentication, không dựng lại ngữ cảnh form. Riêng CSRF token: bật **Keep CSRF
tokens fresh** trong Auth Provider rồi mở lại trang bằng session mới
([CSRF token tự cập nhật](SESSION_RENEWAL.md#csrf-token-tự-cập-nhật)). Với các field khác: một setup step
mở lại trang bằng session mới, extract hidden field, rồi inject vào action
([Session Handler](https://github.com/nquangit/Corestra/wiki/VI-Session-Handler#tình-huống-session-mới-nhưng-action-vẫn-trả-về-trang-login)).

### Một request live dùng session nào?

Theo thứ tự: traffic của chính Corestra bị bỏ qua → popup **Send with session…** (nếu bật và khớp) → profile
**đầu tiên** đang bật có scope khớp → **General** → gửi nguyên. Thứ tự trong danh sách là thứ tự ưu tiên. Cách
chọn actor nhanh nhất là header `X-Corestra-User: Alice`; header này luôn bị gỡ trước khi request rời Burp
([Chọn session](https://github.com/nquangit/Corestra/wiki/VI-Choosing-a-Session)).

### Session có còn sau khi khởi động lại Burp?

State (token, cookie) lưu trong project nên được nạp lại; nếu đã quá hạn, request khớp scope đầu tiên sẽ login
lại. Session **bind** (⇄) chỉ tồn tại lúc chạy và mất khi unload/restart. Server có thể đã huỷ session cũ dù
Corestra vẫn coi là còn hạn, vì vậy nên có Failure rule.

### Corestra có đụng đến Scanner, Intruder, extension khác không?

Session Handler, Auto Trigger và Global Retry áp dụng cho traffic live khớp scope, kể cả Scanner/Intruder. Mục
**Requests from** của mỗi profile giới hạn theo tool. Request từ extension khác chỉ được xử lý khi bạn tick
**Also requests sent by other extensions**; Burp không cho biết extension nào, nên giữ scope hẹp (công cụ như
Autorize cố ý gửi session của người khác).

## Flowise

### Flowise có gửi kèm session không?

Có. Request của Flowise đi qua Session Handler như traffic Proxy: nếu một Session Profile đang bật có scope khớp
request, session của nó được inject; state cũ thì login theo yêu cầu trước. Thứ tự: template → target rule →
inject rule của flow/step → session injection → gửi. Bộ lọc **Requests from** không áp dụng cho request của
Corestra.

Muốn flow **không** nhận session: tắt hoặc thu hẹp scope profile (ví dụ dựa vào `X-Corestra-User` thay vì Burp
target scope), hoặc đảm bảo General không khớp. Step còn mang header `X-Corestra-User` của user không có profile bật
hoặc session chưa sẵn sàng thì flow **dừng** chứ không gửi: xoá header đó khỏi step nếu muốn gửi nguyên trạng.

### Step trong flow nhận 401 giữa chừng thì Corestra có login lại không?

Không tự động. Login lại theo Failure rule chỉ chạy cho traffic **live** (Repeater, Proxy, …). Trong flow, bạn
khai báo bằng If/Then: điều kiện "body chứa `session expired`" → `TRIGGER_FLOW` flow refresh → `RETRY_CURRENT_STEP`
([Điều kiện và lỗi](https://github.com/nquangit/Corestra/wiki/VI-Flowise-Conditions-and-Errors)). Cố ý như vậy: flow là kịch bản bạn kiểm soát từng bước,
không có hành vi ngầm làm lệch kết quả.

### Flow lỗi giữa chừng có hoàn tác các request đã gửi không?

Không. HTTP không có rollback; request đã gửi là đã gửi. Lỗi bắt buộc (thiếu input, huỷ, session bind không hợp
lệ) dừng flow ngay và không chạy rule retry, để retry không vượt qua được các kiểm tra đó.

### Vì sao request trong Last sent khác template?

Template là thứ bạn capture, không bao giờ bị sửa. **Last sent** là request thật sự đã gửi: sau target rule,
injection, session, `Content-Length`. Nếu một extension nằm dưới Corestra (ví dụ mã hoá body) sửa tiếp request,
Corestra ghi lại bản **nó đã giao cho Burp**, không phải bản đã bị sửa.

### Flowise, Manual Testing, Auto Trigger khác nhau ở đâu?

| | Dùng khi | Session |
| --- | --- | --- |
| **Flowise** | Chuỗi request lặp lại được: login → token → API | Theo scope của Session Handler |
| **Auto Trigger** | Chạy flow tự động khi một request live khớp | Có thể pin session của request kích hoạt cho cả flow |
| **Manual Testing** | Sửa tay, chạy từng đoạn, so sánh nhiều actor | Mỗi lane: theo project, hỏi một lần, profile cố định, hoặc không session |

Manual Testing chặn hai lane dùng chung một session, để so sánh giữa actor không bị nhiễm.

## Access Testing

### Access Testing có dùng Session Handler không?

Không. Access Testing dùng transport cô lập theo actor: mỗi row authenticate bằng chính Auth Profile của nó,
session live của project không bao giờ ghi đè actor đang test. Danh tính có sẵn trong request capture
(cookie, `Authorization`) bị gỡ trước. Chính sách Live resend không áp dụng cho Access run.

### 401/302 có được tính là DENY đúng không?

Chỉ khi actor thật sự đang đăng nhập. Token hết hạn cũng trả 401, nhưng điều đó không chứng minh phân quyền
đúng. Hãy validate session của actor, dùng Evaluation Profile để định nghĩa "deny" của ứng dụng (ví dụ
`200 {"error":"FORBIDDEN"}`). Khi baseline ALLOW trong cùng lần chạy thất bại, các row DENY tương ứng không còn được tính
là OK nữa, để bạn kiểm tra lại.

## Xem thêm

- [Bắt đầu](https://github.com/nquangit/Corestra/wiki/VI-Getting-Started) · [Xử lý sự cố](https://github.com/nquangit/Corestra/wiki/VI-Troubleshooting) · [Log](https://github.com/nquangit/Corestra/wiki/VI-Log)
- [Authentication](https://github.com/nquangit/Corestra/wiki/VI-Authentication) · [Session Handler](https://github.com/nquangit/Corestra/wiki/VI-Session-Handler) · [Chọn session](https://github.com/nquangit/Corestra/wiki/VI-Choosing-a-Session)
