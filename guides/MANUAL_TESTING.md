# Manual Testing: sửa request và thử flow bằng tay

**Manual Testing** là workspace bên cạnh **Flowise**. Bạn sao chép flow sang đây để sửa request trực tiếp, dùng placeholder trong path/header/body, chạy từng request và thay đổi biến giữa các bước. Không cần bật Auto Trigger.

Bản sao có ID riêng, không sửa flow gốc và không được dùng làm flow login/scheduler/auto-trigger của Flowise. Các action `TRIGGER_FLOW` đang bật được sao chép kèm dependency và đổi tham chiếu sang các manual flow tương ứng. Nếu thiếu child flow, thao tác copy báo lỗi trước khi lưu. Mỗi lần copy tối đa 64 flow, kể cả dependency.

**Manual flow** là flow riêng dùng để thử tay và được lưu trong Burp project bình thường. Nhãn cũ **Draft** chỉ bản sao này, không có nghĩa là chưa lưu hoặc sẽ mất khi đóng extension. Giao diện dùng tên Manual flow để tránh nhầm lẫn. Biến runtime/session binding/lịch sử chạy vẫn chỉ nằm trong RAM.

Để Corestra tự thử nhiều biến thể của một manual flow (gửi hai lần, bỏ bước, người khác gửi) và kiểm tra một điều phải luôn đúng, dùng [Scenarios](SCENARIOS.md): chuột phải tab flow → **Test this flow…**.

## 1. Bắt đầu từ flow có sẵn

1. Trong **Flowise**, nháy chuột phải vào **tab của flow → Copy to Manual Testing**. Menu dùng đúng flow vừa nháy phải, kể cả đó không phải tab đang chọn. Hoặc bấm tab **+** của Manual Testing → **Copy from Flowise…** / **Copy Flowise group…** (chép mọi flow của một group Flowise, kèm flow con, vào một group mới); nhãn group trong Flowise cũng có **Copy group to Manual Testing**. Từ Proxy/Repeater/Logger, nháy chuột phải → **Corestra → Send to Manual Testing** → chọn manual flow có sẵn hoặc **New manual flow…** (hỏi tên, mặc định `METHOD /path`); chọn nhiều request → **One flow per request, in a new group…** tạo mỗi request một manual flow trong một group mới. Phím tắt: **Ctrl+Alt+J** (Manual Testing) và **Ctrl+Alt+F** (Flowise) mở danh sách chọn flow ngay tại con trỏ (flow đang mở đứng đầu, cuối là **New … flow…**), dùng mũi tên + Enter để chọn; đổi phím trong **Project > Hotkeys**. Chọn nhiều request cùng lúc thì mỗi request thành một bước và Corestra tự phân tích, áp extract/inject rule an toàn (kể cả giá trị từ request trước dùng lại ở request sau, hidden field trong form HTML và tham số của redirect); xem lại trong tab **Rules**. Với bước thêm từng cái một, nháy chuột phải tab flow → **Analyze & apply rules…**: nếu rule mới có thể đè/trùng rule đang có, Corestra liệt kê và hỏi xác nhận.
2. Mỗi manual flow là một tab, giống Flowise (nút **▾** ở cuối dải tab, hoặc **Ctrl+Alt+P** ở bất kỳ đâu trong tab Manual Testing, mở danh sách mọi flow theo group; gõ để lọc). Khi mở flow, request đầu tiên được chọn. Tab **+** → **New flow…** tạo flow thử tay từ đầu; chưa có flow nào thì thẻ khởi đầu có cùng các lựa chọn. Nháy đúp tab để đổi tên; chuột phải: **Rename…**, **Duplicate** (gồm cả nội dung editor chưa lưu và lựa chọn Auth/Data profile; biến runtime và session binding không được copy), **Add to group ▸**, **Analyze & apply rules…**, **Delete…**. Group dùng như Flowise (nhãn màu, thu gọn, **Add flow…**, **Duplicate group**, **Ungroup**), lưu trong project. Kéo tab để sắp xếp lại. Trong lúc chạy không chuyển/sửa được flow khác (tab tự quay lại, thanh trạng thái báo lý do). Thêm request: chuột phải vào request hoặc vùng trống bên dưới → **Add request**. Chấm màu trên tab là kết quả lần chạy gần nhất trong phiên: xanh lá = xong, đỏ = lỗi, vàng = đang chạy, xám = chưa chạy/đã dừng.
3. Danh sách bên trái cho chọn request, bật/tắt và đổi thứ tự như Flowise. Nút **+** thêm request; Rename/Duplicate/Delete ở menu chuột phải. Đổi tên trực tiếp: nháy đúp vào tên bước, gõ, Enter hoặc bấm ra ngoài để lưu, Esc để huỷ (tab flow trong Flowise cũng vậy).
4. Nút **Target…** ở góc phải phía trên editor request mở hộp sửa **Target origin**, ví dụ `https://api.example.test:443` (hover nút để xem giá trị hiện tại). Target là nơi kết nối thực tế; sửa `Host:` trong message không tự đổi target. **Send via** nằm ở bên phải dải **Editor / Flow Log** (như Flowise): `default` = dùng Project settings (danh sách xổ xuống ghi đầy đủ), hoặc Standard / Proxy Pipeline cho riêng request này.
5. Sửa method, path, headers và body ngay trong editor request. Response bên phải là kết quả nhận được, chỉ đọc.
6. Không có nút Save: method/path/headers/body được tự lưu vào manual flow khi bạn rời editor request, chuyển request/manual flow, hoặc nhấn Run; target được lưu khi bấm OK ở hộp **Target…**; **Ctrl+S** lưu ngay. Lưu **không gửi request**. Template không parse được thì báo ở status bar và không lưu; khi chuyển request/flow thì việc chuyển bị chặn để giữ nội dung chưa lưu.

Danh sách request dùng item hai dòng: tên request và method/số rule/trạng thái. Không hiển thị thêm dòng host/path; hover item hoặc method để xem endpoint đầy đủ. Tên bạn đã đặt được giữ nguyên; tên dài hiển thị dấu `…`. Kéo trực tiếp trên item hoặc tên để đổi thứ tự, không cần biểu tượng kéo riêng. Checkbox bật/tắt và menu chuột phải vẫn dùng như trước.

Bố cục: cột trái (~450 px) có danh sách request ở trên và các tab **Variables · Rules** ở dưới (**If/Then** và **Compare** nằm trên thanh icon bên phải; badge của If/Then = số rule đang bật); request | response bên phải chiếm hết chiều cao. **⤢** phóng to vùng tab, **▾** thu gọn (Ctrl+Alt+D), **«** thu cả cột; **⧉** đưa các tab cùng **If/Then** sang cửa sổ riêng (`Corestra · Manual · flow › Step n: tên`), **Bring back** hoặc đóng cửa sổ để gắn lại. Tab đang mở được nhớ theo flow. Xem [Workspace](WORKSPACE.md).

Flowise dùng cùng cột trái nhưng mỗi step chỉ một dòng (số thứ tự · method · tên · status/ms · badge `E`, `I`, `⑂ If`, `⚡`) và tab **Rules**; **Target**, **If/Then**, **Trigger** nằm trên thanh icon. Trên hai editor read-only, **Template/Saved** là nội dung đã lưu; chọn **Last sent/Last run** để xem request/response mới nhất của step trong Flow Log mà không render, gửi hay lưu lại gì. Lựa chọn này được giữ khi đổi step/flow và tự cập nhật khi Flow Log có entry mới.

“Template” chỉ request text có thể chứa `{{biến}}`; không phải một loại dữ liệu cần lưu ở nơi khác. Ví dụ bạn sửa body thành `id={{objectId}}`, Corestra lưu đúng chuỗi này; khi nhấn Run mới thay biến và gửi.

Template dùng mô hình request HTTP/1.1 của flow hiện tại. Phiên bản trong request line được chuẩn hoá; đây không phải raw socket editor để giữ nguyên mọi byte framing. `Content-Length` được Montoya cập nhật khi chuẩn bị body thực tế. Override **Send via** vẫn thuộc từng request và ưu tiên hơn Project.

### Version của request: v1, v2…

Mỗi manual flow giữ các version được đánh số cho **nội dung request** (method, path, header, body và target), để bạn phá request thoải mái rồi quay lại.

- **v1** được giữ tự động ngay trước lần sửa tay đầu tiên của flow. Từ lúc đó phía trên editor request có nút version: `v1` = request đúng như trong v1, `v1 · edited` = đã sửa; request đã sửa cũng có chữ **edited** trong danh sách.
- Khi request đang ở trạng thái muốn giữ: bấm nút đó → **Save as v2**. Version gồm mọi request của flow. Số không dùng lại, kể cả khi đã xoá version.
- Trỏ vào một version để **Restore this request** (chỉ request đang mở), **Restore all requests** (ghi rõ bao nhiêu request khác), **Compare this request in Comparer**, **Rename…**, **Delete** (trừ version đầu).
- Mọi lần khôi phục và xoá đều có **Undo** (trên thông báo, sau đó ở đầu menu version, tối đa 20 lần gần nhất mỗi flow, tới khi đóng Burp). Nếu request đã được sửa tiếp sau lần khôi phục, Undo hỏi trước khi thay.
- Nội dung không phải request hợp lệ nên không lưu được thì Undo không lấy lại được: Corestra hỏi trước khi khôi phục đè lên.
- Khôi phục **không đổi** rule, If/Then, thứ tự, bật/tắt, biến, response và Flow Log. **Restore all** để yên request được thêm sau version đó.

Version lưu trong Burp project, mất khi xoá flow, không nằm trong file export và không được chép khi Duplicate flow.

## 2. Inject rule được chuyển như thế nào?

Các rule chuyển được an toàn sẽ trở thành nội dung ngay trong request:

| Rule gốc | Template manual thường gặp |
| --- | --- |
| Header `Authorization`, template `Bearer {{token}}` | `Authorization: Bearer {{token}}` |
| Cookie `token` từ biến `token` | `Cookie: token={{token}}` |
| Query/Form `id` từ biến `objectId` | `id={{objectId|urlEncode}}` |
| JSON Path `token` từ biến `token` | `"token":"{{token|jsonEscape}}"` |
| Raw Body Replace từ biến `payload` | `{{payload}}` ở body |
| Giá trị static (chain không có transform chỉ chạy khi gửi) | Áp dụng vào snapshot của bản sao ngay khi copy |
| Giá trị static có transform chỉ chạy khi gửi, ví dụ `totp` | `{{static.<rule>|chain}}` + biến mặc định `static.<rule>` trong Flow settings |

Transform của VARIABLE được giữ trong placeholder khi biểu diễn được. Query/Form có thêm `urlEncode`, JSON string có thêm `jsonEscape`. Phần query không liên quan, ví dụ `path=/login.php`, giữ nguyên.

Giá trị **STATIC** có transform chỉ chạy khi gửi (`totp`, kể cả khi nằm trong transform group) không bị áp dụng lúc copy: rule trở thành placeholder `{{static.<rule>|chain}}` và giá trị gốc nằm ở biến mặc định `static.<rule>` trong **Flow settings**, nên mã TOTP được sinh lại mỗi lần gửi và không giữ chỗ trong TOTP replay guard lúc copy. Nếu trùng tên biến mặc định, hậu tố `_2`, `_3`, … được thêm vào. Chain có đối số chứa placeholder, ví dụ `hmac:sha256:{{runtime.uuid}}` (kể cả trong một transform group), không biểu diễn được trong template nên rule ở lại tab **Rules** để chạy lúc gửi. Sau khi copy, hộp thông báo liệt kê cả rule STATIC đã được ghi vào request, biến `static.*` đã tạo và rule còn giữ lại trong **Rules**.

**Regex replacement, interactive input, template có transform phức tạp, hoặc mutation không chuyển an toàn được** sẽ ở lại tab **Rules**. Để giữ đúng thứ tự, các inject rule phía sau rule chưa chuyển cũng được giữ lại. Thông báo sau khi copy liệt kê chúng. Các rule còn bật này chạy **sau** template và có thể ghi đè nội dung bạn sửa.

Nếu muốn tạm ngưng retained inject rules, vào tab **Rules** và bỏ chọn
**Apply inject rules for this request**. Chọn lại để áp dụng các rule có **Enabled**
đang bật. Checkbox không đổi Enabled của từng rule, vì vậy những rule vốn tắt vẫn
tắt sau khi bật lại checkbox. Trong lúc tạm ngưng, rule còn thiếu biến hoặc có
interactive input cũng không được thực thi.

Lựa chọn được lưu theo request trong manual flow, giữ khi đổi request/flow, duplicate,
export/import và mở lại project. Không đổi cấu hình Flowise gốc. Checkbox tạm khoá
trong lúc Run; mỗi lượt chạy dùng snapshot cấu hình lúc bắt đầu, kể cả child flow.
Request mới và project cũ chưa có lựa chọn này mặc định áp dụng inject rules.

Inline placeholder như `{{token}}`, extractor và rule If/Then vẫn hoạt động.
Session injection là lớp riêng, tuân theo lựa chọn Session ở toolbar. Muốn sửa token/
cookie hoàn toàn bằng tay, cần chọn **No session injection** khi phù hợp.

Nếu đã dùng nút **Disable injects for this request** của bản cũ, các rule đó đã được
lưu với Enabled tắt. Bản mới giữ nguyên trạng thái; cần Edit và bật Enabled cho các
rule muốn khôi phục một lần, sau đó dùng checkbox để tạm ngưng/bật lại.


### Copy rule sang step khác và qua clipboard

Có trong cả **Flowise → Rules** và **Manual Testing → Rules**:

1. Chọn một hoặc nhiều rule (Ctrl/Shift+click). Edit vẫn chỉ mở một rule; Delete xoá mọi rule đang chọn.
2. Chuột phải → **Copy rule(s) to steps…**: hộp thoại liệt kê các rule, ô **All steps (except source)** và danh sách các step còn lại của flow. Khi step đích đã có rule cùng target + selector (inject; tên header không phân biệt hoa thường) hoặc cùng biến đích (extract), chọn **Skip that rule** (mặc định), **Replace the existing rule** hoặc **Add anyway as "(copy)"**. Dòng xem trước (vd. "Adds to 3 steps, skips 1 on 1 step (Get orders)") cập nhật theo lựa chọn; OK áp dụng tất cả một lần. Bản copy có id mới, giữ trạng thái bật/tắt của rule gốc; tên đã có trong step đích thì thêm `(copy)`. Muốn thêm một rule cho mọi step thì dùng đúng hộp thoại này.
3. **Copy rule(s) to clipboard** (**Ctrl+Alt+C**) ghi rule đang chọn ra JSON dễ đọc (`{"corestra": "rules", "version": 1, "extract": […], "inject": […]}`, không có id, tiếng Việt giữ nguyên) để lưu ghi chú hoặc gửi cho người khác. **Paste rules** (**Ctrl+V**, dùng được cả khi bảng trống) thêm vào step đang chọn: bảng Extract chỉ lấy phần `extract`, bảng Inject chỉ lấy `inject` (phần còn lại được báo), danh sách step lấy cả hai. Ở danh sách step: chuột phải request → **Copy all rules of step** / **Paste rules** (cùng phím khi danh sách đang focus).
4. Paste chấp nhận BOM ở đầu và khối ```` ```json ````, bỏ qua trường lạ, thêm mọi rule hợp lệ và liệt kê rule lỗi theo tên kèm lý do. JSON hỏng (vd. ngoặc kép cong “ ” do Word/Slack tự đổi) bị từ chối, báo dòng/cột, không thêm gì.
5. Giá trị được copy nguyên văn: nếu inject rule có giá trị STATIC hoặc khối AWS SigV4, Corestra hỏi xác nhận trước khi đưa ra clipboard. Phím tắt chỉ chạy khi bảng rule hoặc danh sách step đang được focus, nên editor của Burp vẫn giữ Ctrl+V.

Menu chuột phải được chia nhóm (không có tiêu đề), cách nhau bằng đường kẻ, theo thứ tự: Tạo (Add…, Duplicate), Sửa (Edit, Rename, Enable/Disable, Move, Send via), Copy/Paste, Chạy/Gửi (Run, breakpoint), Gợi ý/chuyển (Suggest…, Auto-extract…, Analyze & apply, Convert/Promote sang Access), Xoá (Remove, Delete…, Clear all…). Chỉ nhóm Xoá có chữ đỏ, các mục khác dùng màu chữ bình thường.
### Tự gợi ý extractor từ response

Tính năng này có trong cả **Flowise → Rules → Extract Rules** và **Manual Testing → Rules → Extract Rules**:

1. Chọn request có response đang hiển thị. Trong Manual Testing, chạy request trước nếu chưa có response.
2. Nhấn **Auto…** ở pane Extract Rules. Chỉ response được phân tích; thao tác này không gửi request và không đọc request để tạo gợi ý.
3. Bảng liệt kê cookie từ từng `Set-Cookie`, header, status code, các giá trị JSON và body text nếu nhận diện được là text. Không coi `Path`, `HttpOnly` hay `SameSite` là cookie.
4. Tick **Use** ở field cần lấy. Xem **Sample value**, sửa **Variable** theo tên muốn dùng. Ban đầu chưa chọn field nào; **Select all / Clear selection** hỗ trợ chọn nhanh.
5. **Apply selected** tạo các Extract Rule thông thường cho đúng request đó. Sau đó vẫn có thể Edit để thêm transforms, đổi tên, tắt hoặc xoá. Cancel không tạo rule.

JSON gợi ý dùng selector `pointer:/data/items/0/id` để đọc mảng/nested key. `/` trong tên key được escape thành `~1`, `~` thành `~0`; dấu chấm trong key được giữ nguyên. `pointer:` lấy toàn bộ JSON; object/array được trả dưới dạng JSON text. Selector dot-path cũ như `data.token` vẫn hoạt động theo cách cũ. JSON `null` không được gợi ý vì extractor không trả giá trị cho null.

Khi Edit/Add extractor **JSON_PATH**, có thể dùng JSONPath query như
`$.items[?(@.enabled == true)].id`. Ghi chú trên UI phân biệt dot path không `$`,
`pointer:` và JSONPath có `$`. Chọn Require one / First / All matches khi cần;
**Test / Preview JSON** dùng response đang hiển thị, chạy background và không gửi
request. Xem [JSON extraction và ví dụ filter/regex](JSON_EXTRACTION.md).

Rule đã có cùng nguồn sẽ được bỏ qua, kể cả khi tên variable khác. Không tạo hai extractor trong cùng request ghi đè vào một variable qua bảng Auto. Với nhiều header cùng tên, preview lấy **giá trị đầu tiên**; với cookie cùng tên, lấy `Set-Cookie` **cuối cùng** chưa bị xoá, đúng logic runtime. Phân tích giới hạn 500 gợi ý, 2.000 JSON node, 32 tầng và JSON body tối đa 1 Mi ký tự, có thông báo khi chạm giới hạn. Response binary vẫn dùng Raw body thủ công như mục 6.

## 3. Placeholder, biến và transform

Header/rule dùng chung và biến mặc định cho cả flow: chọn mục **⚙ Flow settings** ở đầu danh sách
request (xem [Flow settings](FLOW_SETTINGS.md)). Biến của lane (khác rỗng) thắng biến mặc định.

Cú pháp cơ bản:

```http
POST /api/items/{{objectId|urlEncode}} HTTP/1.1
Host: api.example.test
Authorization: Bearer {{auth.accessToken}}
Content-Type: application/json

{"processor":"{{processorId|jsonEscape}}","amount":"{{amount|jsonEscape}}"}
```

- `{{token}}`: thay bằng giá trị biến `token`.
- `{{id|urlEncode}}`: encode riêng giá trị này; không encode lại cả URL.
- `{{name|trim|lowercase}}`: transform theo thứ tự.
- `{{token|prefix:Bearer }}`: thêm `Bearer `, giữ khoảng trắng cuối argument.
- `{{value|jsonEscape}}`: escape nội dung JSON string, không thêm dấu nháy bao quanh.
- `\{{literal}}`: gửi literal `{{literal}}`.

Tên biến phân biệt hoa/thường. Dùng placeholder không có khoảng trắng trong path/query để giữ request line hợp lệ. Các transform text của [hướng dẫn Transforms](TRANSFORMS.md) dùng được trong pipeline. Ký tự `|` là dấu tách filter; regex có `|` hoặc argument phức tạp nên đặt ở extractor/retained inject rule thay vì inline pipeline.

Giá trị được thay **một lần**: nếu giá trị biến chứa `{{other}}`, nội dung đó không được render lần nữa. Biến không tồn tại hoặc transform lỗi sẽ dừng request, kể cả step đặt Continue on error. Biến đã tồn tại với giá trị rỗng được phép, để test trường rỗng có chủ ý.

Không tự encode giá trị nhập tay. Bạn quyết định chỗ nào dùng `urlEncode`/`jsonEscape` và chỗ nào gửi nguyên giá trị để thử dữ liệu bất thường.

### Ví dụ lấy processor ID rồi sửa action

1. Request 1 mở trang chức năng; giữ extractor xuất `processorId`.
2. Request 2 có body `processor={{processorId|urlEncode}}&action=view`.
3. Chọn request 1, nhấn **Run selected**. Xem response và biến trong **Variables**.
4. Chọn request 2 rồi chạy để dùng processor vừa lấy.
5. Muốn thử giá trị khác, sửa biến `processorId` trong bảng, hoặc thay placeholder ở body bằng `invalid-processor`. Không cần sửa extractor/inject rule gốc.

### Sử dụng bảng Variables

- **+ Variable / Remove**: thêm/xoá key và value; value có thể rỗng.
- **Auth profile / Data profile** (nháy đúp chip actor trên toolbar; dòng đầu tab Variables mô tả actor đang chọn): chọn profile đang bật để nạp `credentials.*`, `auth.*`, `auth.header.*`, `auth.cookie.*`, `data.*`. Đây là nạp giá trị đang có, không tự login. Danh sách Data profile liệt kê profile không có owner hoặc thuộc Auth profile đang chọn trước, sau đó là profile của actor khác (ghi `— data of <owner>`). Chọn data của actor khác để test truy cập chéo (IDOR): actor gửi `data.*` của người kia bằng identity/session của mình; tooltip chip ghi `(data of <owner>)`, không có gì bị chặn. Đổi profile thay các key do profile cũ nạp, giữ các row bạn tự thêm; key trùng được thay bằng giá trị nạp. Lựa chọn được nhớ riêng cho từng actor của từng manual flow trong Burp project (chỉ lưu ID profile và session, không lưu giá trị) và nạp lại sau Reset runtime. Profile đã xoá/tắt hiện `(missing)`/`(disabled)` thay vì tự đổi sang profile khác.
- **Copy nhanh**: chọn một (hoặc nhiều) row rồi **Ctrl+C** copy placeholder `{{key}}`, **Ctrl+Shift+C** copy value (macOS: Cmd). Hai lệnh này cũng có trong menu chuột phải (**Copy placeholder** / **Copy value**). Khi đang sửa một ô, Ctrl+C copy phần chữ đang bôi đen trong ô như bình thường. Dán placeholder vào editor tại vị trí muốn thử.
- Biến do extractor của các bước bật trước request đang chọn tạo ra nhưng chưa có row được liệt kê ở dòng **Earlier steps extract** dưới bảng; gõ thẳng `{{tên}}` vào request hoặc thêm row cùng key để đặt giá trị thử.

Bảng Variables: mỗi dòng có badge nguồn (**C** credentials, **A** auth, **D** data, **S** session, **V** biến khác) và xếp theo nguồn rồi theo tên. Cột Variable tự rộng theo tên dài nhất (tối thiểu 140 px, tối đa 45% bảng) cho tới khi bạn tự kéo. Ô **Filter variables** lọc theo tên hoặc giá trị. Khung bên phải hiện đầy đủ giá trị đang chọn, nguồn, và giải mã JWT (payload) hoặc JSON. Dòng có vạch vàng bên trái là giá trị lần chạy vừa rồi đã đổi (tooltip ghi giá trị cũ).

Kết quả extract tự cập nhật Variables sau mỗi lần chạy. Bạn có thể sửa nó trước lần chạy tiếp theo. Biến runtime của mỗi manual flow được giữ riêng; muốn bắt đầu một biến thể độc lập, copy thành manual flow khác.

## 4. Các cách chạy

### Xem request đã render (Template / Rendered / Response)

Mỗi bên editor có dropdown ở góc trên trái chọn nội dung hiển thị:

| Bên trái | Bên phải | Dùng khi |
|---|---|---|
| Template | Response | Mặc định: sửa template và xem response |
| Template | Rendered | So template với request đã render (biến nào ra giá trị nào) |
| Rendered | Response | Xem cặp request thật ↔ response như Repeater |

Rendered chỉ hiện ở một bên: chọn Rendered ở bên này thì bên kia tự trở về Template/Response.

**Rendered** là request gần nhất của actor đang chọn sau khi đã thay mọi `{{biến}}`, chạy inject rules và session injection, chỉ đọc. Nhãn cạnh dropdown cho biết nguồn: `Sent 10:42:07 · 200` (đã gửi) hoặc `Rendered, not sent` (từ Render). Đây là bản Corestra đưa cho Burp; header marker `X-Corestra-User` bị bỏ sau đó, và nếu Send via là Proxy Pipeline thì Burp/extension khác có thể sửa thêm: bytes cuối cùng xem ở Logger. Lựa chọn được nhớ giữa các lần mở Burp; **Ctrl+Alt+L** xoay vòng 3 bố cục trên. Request lớn hơn giới hạn của Flow Log thì không được giữ lại.

### Render mà không gửi

Nút **Render** (**Ctrl+Alt+R**) trên thanh công cụ gửi thật các request bật trước request đang chọn (lấy biến từ response như chạy thường), rồi render request đang chọn và dừng; request đó không được gửi. Request đang chọn là request đầu tiên thì render luôn. Biến và session binding được giữ, nên bấm Run request đó ngay sau là chạy tiếp bình thường. Nếu session của actor cần đăng nhập thì việc đăng nhập vẫn có thể xảy ra.

Kết quả hiện ở **Rendered**: nếu chưa bên nào đang hiện Rendered thì ô bên trái tự chuyển sang Rendered; bên nào đã là Rendered thì giữ nguyên. Nếu một request trước đó lỗi hoặc bạn bấm Stop trước khi tới bước render thì view không đổi. Trong danh sách request, bước được render có màu xám, Flow Log ghi `Rendered, not sent`. Giá trị tính lúc gửi (`{{totp:…}}`, `{{runtime.*}}`, timestamp) sẽ khác khi gửi thật sau đó. Breakpoint vẫn áp dụng; nhiều actor thì mỗi actor render một bản (theo Run mode).

### Phím tắt (khi focus đang ở trong tab Manual Testing)

| Phím | Việc |
|---|---|
| Ctrl+Enter | Run request đang chọn |
| Ctrl+Shift+Enter | Run từ request đang chọn tới hết |
| Ctrl+Alt+Shift+Enter | Run từ request đầu tới request đang chọn |
| Ctrl+Alt+Enter | Run all |
| Ctrl+Alt+X | Stop |
| Ctrl+Alt+R | Render: gửi các request trước rồi render request đang chọn |
| Ctrl+Alt+L | Đổi bố cục Template / Rendered / Response |
| F9 | Bật/tắt breakpoint ở request đang chọn |
| Ctrl+Alt+← / → | Actor trước / sau |
| Ctrl+S, Ctrl+Alt+P | Lưu, mở danh sách mọi flow |

Editor của Burp có thể giữ lại phím mà chính nó dùng; khi đó bấm ra ngoài editor (danh sách request) rồi bấm phím. Các phím trên là mặc định: đổi hoặc tắt từng phím ở **Project > Hotkeys** (nháy đúp vào ô Shortcut rồi bấm tổ hợp phím mới, **Save** để áp dụng ngay).

Toolbar có hai nút tách đôi. **▶ Run ▾** (cam): bấm phần chính để chạy request đang chọn; khi đang chạy nút đổi thành **■ Stop** (nút thường, không còn màu cam), bấm xong hiện **Stopping…** (mờ) tới khi bước đang gửi trả về rồi quay lại Run. Nút bỏ qua cú bấm trong 0,7 giây sau khi run kết thúc, để một cú Stop bấm trễ không chạy lại. Menu ▾ có **Run selected request** và **Render**. Menu **⋯** ở cuối thanh có **Undo** (actor vừa xoá), **Render**, **Reset runtime…** (hỏi xác nhận), **Send via** và **Options…**. Cài đặt khác mặc định hiện thành chip trên thanh (`Selected actor only`, `2 breakpoints`, `step 4 via Proxy`…), bấm để đổi; chip không đủ chỗ gộp vào `+N`. **⏩ Run all ▾**: menu ▾ chọn **Run all / Run from / Run to**; chọn mục nào thì nút đổi sang mục đó (chưa gửi gì, bấm nút mới chạy) và giữ mục đó (nhớ giữa các lần mở Burp). Khi có từ 2 actor, menu này có thêm chế độ chạy actor (**All actors · one by one**, **All actors · in parallel**, **Selected actor only**). Phím tắt vẫn gọi thẳng từng hành động, không phụ thuộc mục đang hiện trên nút. **Rule tool**, **Extra origins** và **Keep variables when changing session** nằm trong **⋯ › Options…**, chỉ áp dụng khi bấm OK. Add/Rename/Duplicate/Delete request và **Promote to Access Testing…** nằm ở menu chuột phải trong danh sách request.

| Nút | Hành vi |
| --- | --- |
| **Run selected** | Chạy đúng request đang chọn, kể cả request đang tắt. Không chạy rule If/Then của nó, nên retry/child flow không làm phát sinh request bất ngờ. Vẫn extract và cập nhật biến. Giữ focus để xem response. |
| **Run from here** | Chạy các bước bật từ request đang chọn đến cuối; dùng các biến đang có. Rule If/Then hoạt động theo cấu hình. |
| **Run to here** | Chạy các bước bật từ request đầu tới request đang chọn, gửi cả request đang chọn. Rule If/Then hoạt động theo cấu hình. |
| **Run all** | Chạy các bước bật từ đầu đến cuối; dùng bảng Variables hiện tại. Rule If/Then hoạt động theo cấu hình. |
| **Reset runtime…** (menu **⋯**) | Hỏi xác nhận rồi xoá biến và ràng buộc session của manual flow hiện tại. Template/rule không bị xoá. Response cũ vẫn tra được trong Flow Log nhưng không còn hiển thị như response của runtime mới. |
| **Stop** | Yêu cầu dừng, đóng prompt đang chờ và ngăn gửi bước tiếp theo. Một request đã gửi hoặc thao tác login đang chờ network không thể thu hồi; chờ job kết thúc mới chạy tiếp hoặc clean project. |

`Run all` không ngầm xoá Variables: đây là workspace thử tay. Dùng Reset runtime trước nếu cần chạy từ đầu mà không tái dùng bất kỳ biến cũ nào.

Mỗi lần Run dùng snapshot immutable của manual flow lúc bắt đầu. Trong lúc chạy vẫn bấm chọn được request để xem Template / Rendered / Response và đổi actor ở ô **Actor** bên Response; kéo thả, bật/tắt, thêm/xoá/đổi tên request, breakpoint, menu chuột phải và đổi flow bị khoá tới khi chạy xong. Danh sách không tự nhảy theo bước đang chạy. Editor vẫn cho chuẩn bị sửa template; nội dung đó có hiệu lực ở lần chạy tiếp. Chỉ có một job manual đang chạy trong workspace. Các child flow vẫn có giới hạn cycle/retry như engine hiện tại.

### Tiến trình từng request

Danh sách request bên trái cập nhật ngay khi engine bắt đầu/kết thúc từng bước trong **Run selected**, **Run from here** và **Run all**:

| Màu / nhãn | Ý nghĩa |
| --- | --- |
| Vàng — **Running** | Đang chuẩn bị hoặc thực thi bước này, gồm render/inject, đợi auth/input, gửi request và extract response. |
| Xanh lá — **Done** | Bước đã thực thi xong theo kết quả engine. HTTP status hiện bên phải tên request; hover để xem thêm số attempt. |
| Đỏ — **Failed** | Lỗi thực thi, ví dụ thiếu biến bắt buộc hoặc gửi request thất bại. Lỗi đầy đủ nằm ở tooltip / Flow Log. |
| Xám — **Not run** | Chưa chạy trong lượt này; có thể chưa đến lượt hoặc flow đã dừng trước đó. |
| Xám — **Skipped / Stopped** | Bị tắt/nằm ngoài range được chọn, hoặc attempt đang chạy bị dừng. |

Dòng trên danh sách hiển thị số request Done / tổng request được chọn chạy. Retry không tăng tổng request; attempt sau có nhãn như `Running #2`. Retry cả flow sẽ xoá màu hoàn tất ở các bước phía sau, tránh nhầm kết quả của vòng trước. Chỉ có metadata tiến trình ở RAM, không ghi màu/trạng thái chạy vào project.

Request đang chọn có nền xanh dương và viền rõ ở cả Flowise lẫn Manual Testing,
kể cả sau khi đã chạy và khi focus chuyển sang HTTP editor. Nhãn Running/Done/Failed
vẫn giữ màu trạng thái. Trong Manual Testing, badge bên phải tên hiển thị HTTP code
thực tế như `200`, `302`, `403`; lỗi không nhận được response hiển thị `—`. Lượt chạy
mới xoá code cũ theo cùng cơ chế reset tiến trình, không dùng response snapshot làm
kết quả của lượt chạy mới.

Mỗi lần Run bắt đầu lại màu cho lượt mới. Chuyển giữa các manual flow giữ tiến trình gần nhất riêng của từng flow; **Reset runtime** xoá trạng thái này. Dòng đang chạy được cuộn vào vùng nhìn thấy, **không đổi request đang chọn hoặc nội dung editor**. Child flow có flow ID riêng, không ghi đè màu các bước của flow cha; thanh trạng thái cho biết tên child/bước đang thực thi.

**Done là trạng thái thực thi, không kết luận test thành công hay session hợp lệ.** HTTP 302/4xx/5xx vẫn cần xem response và rules đánh giá; chúng không tự động là lỗi network. Các rule If/Then có thể tiếp tục xử lý sau khi request đã Done.

**Flow Log** lưu request thực tế sau render/session injection, response, status và lỗi. Trạng thái “Completed” cho biết lượt thực thi đã kết thúc; cần xem response/HTTP status để kết luận về test case. Continue on error có thể tạo lượt Completed with failed steps. Sau khi một request đã gửi, lỗi ở bước sau không hoàn tác request trước.

Chọn **Flow Log** ở thanh gọn **Editor / Flow Log** phía trên vùng bên phải để dành toàn bộ chiều cao cho log. Nó không còn nằm dưới vùng Rules nhỏ. Bảng lịch sử ở trên, request/response thực tế ở dưới; kéo divider hoặc thu bảng để tăng chỗ đọc message. **Side by side / Stacked** đổi cách chia hai message viewer khi cửa sổ hẹp. Chuyển lại **Editor** giữ nguyên nội dung đang sửa.

Mặc định log chỉ hiển thị flow đang chọn. Bật **All flows (incl. child flows)** để xem các child flow được gọi kèm. Filter tìm theo tên flow, tên request, request line, step ID, HTTP status hoặc lỗi. Dòng chi tiết phía dưới cho xem run/step ID và lỗi đầy đủ, có tooltip. Chọn dòng cũ vẫn giữ dòng đó khi log có thêm dữ liệu.

## 5. Session Handler và chọn actor

**Rule tool** là nguồn tool logic để xét các rule Session Handler, mặc định **REPEATER**. Đây không phải gửi request sang một tab Repeater; network request vẫn do extension gửi. Chọn PROXY/SCANNER/INTRUDER nếu muốn áp dụng filter tương ứng. Không cần bật Trigger trong Flowise.

### Session Handler scope / selection

Đây là mặc định. Với từng request đã render, Corestra xét scope, policy login/refresh, provider injection, local injection và response extraction của Session Handler. Request có header `X-Corestra-User` gọi tên user mà không Session Profile đang bật nào phục vụ thì **không được gửi**: lần chạy dừng với lý do `no session for X-Corestra-User: Bob (…)`, thay vì gửi bằng danh tính đã capture.

Request có ghi tên người: `Authorization` và cookie session viết sẵn trong request đó không được gửi, và bước ghi rõ đã bỏ gì. Muốn gửi thêm một giá trị của riêng bạn, đặt nó vào một biến và viết `{{tên}}` tại chỗ đó.

Nếu request khớp điều kiện project **Send with session…**, popup hiện ra, header chọn session được loại theo setting và session chọn được được giữ cho phần còn lại của runtime. Không hỏi lại ở từng bước. Huỷ popup hoặc không có session hợp lệ thì dừng.

Nếu không có popup, scope được xét độc lập từng request. Header `X-User` chỉ có ở request 1 không tự được sao chép sang request 2. Muốn từng bước đi bằng một người, chuột phải bước → **Send as**: nó ghi header `X-Corestra-User` vào request đó, và dòng của bước hiện `as Alice`. Muốn **chắc chắn toàn flow dùng X**, chọn `Use: X` hoặc Ask once.

### Use: tên Session Profile

Mọi bước đều đi bằng session này, kể cả bước có header `X-Corestra-User` của người khác. Bước đó ghi rõ đã gửi bằng ai.

Chọn rõ một Session Profile đang bật. Policy authentication hiện tại được dùng để chuẩn bị session khi cần; sau đó profile, tool và dấu phiên được giữ cho mọi request trong runtime, kể cả child flow và những lần **Run selected** tiếp theo.

Scope chọn profile ban đầu không hạn chế snapshot thiếu header `X-User`, vì bạn đã chọn actor rõ ràng. Destination mặc định giới hạn đúng origin của request đầu. Khai báo **Extra session origins** khi cần nhiều origin; không tự lấy mọi host trong flow làm host được phép.

### Ask once for this runtime

Hỏi chọn session hiện có ở request đầu tiên, không cần header trigger và không cần bật project Send with session. Chỉ chọn session đang bật, chưa hết TTL và có đầy đủ injection rule cho Rule tool; chạy **Run Auth Now** trước nếu chưa có session. Phiên chọn được được giữ đến khi Reset runtime hoặc đổi cấu hình session.

### No session injection

Không áp dụng Session Handler/selection/extraction của Corestra. Request vẫn được render từ bảng Variables và chạy retained inject rules nếu còn bật. Cookie/header literal đang có trong template vẫn được gửi; muốn test anonymous cần tự xoá chúng.

### Thứ tự và đổi actor

```text
Template {{variables}} → retained inject rules → CSRF token (nếu bật) → session injection → send → extract
```

Session injection chạy cuối cùng. Muốn thử sửa chính token/cookie bằng tay mà không bị profile ghi đè, chọn **No session injection**.

Khi Auth Provider của actor bật **Keep CSRF tokens fresh**, token CSRF trong request được thay bằng token mà session đó đã nhận, kể cả khi giá trị đến từ bảng Variables. Chạy step trả về token trước. Response của step có header `X-Corestra-Csrf` khi token bị thay, được giữ, hoặc chưa có token nào. Muốn gửi token sai hoặc token của user khác mà vẫn giữ session: thêm header `X-Corestra-Csrf: keep` vào request của step. Ở breakpoint, sửa token trong tab **Request** hoặc **Body** thì được gửi đúng như viết; sửa trong tab **Variables** vẫn bị thay. Xem [CSRF token tự cập nhật](SESSION_RENEWAL.md#csrf-token-tự-cập-nhật).

Đổi session của actor (nháy đúp chip) hoặc Rule tool mặc định xoá runtime để tránh dùng biến thuộc actor cũ. Session được chọn trong chip actor và lưu theo actor. Nếu có chủ ý test X-owned data bằng session Y, bật **Keep variables when changing session** trước khi đổi. Ràng buộc session vẫn được xoá; chỉ biến được giữ theo lựa chọn rõ ràng của bạn. Review các giá trị auth/form trước khi gửi.

Các mode giữ session yêu cầu injection OVERWRITE/OVERRIDE và target áp dụng lặp lại an toàn: Header, Cookie, Query, Form, JSON, Raw Body Replace. Regex/Raw Body Append không được dùng làm session injection cho binding; có thể dùng trong retained flow rules hoặc chế độ scope không pin. Scope thông thường vẫn giữ write strategy của rule.

Session hết TTL, profile/actor/provider bị tắt, plan thiếu giá trị, login/refresh đổi dấu phiên hoặc token/cookie thay đổi thì runtime đã pin sẽ dừng. Dùng Reset runtime và chạy lại các bước lấy dữ liệu theo phiên. Keep-alive chỉ kéo dài TTL, giữ nguyên auth thì có thể tiếp tục. Kiểm tra đích của các bước trong range trước khi bắt đầu; child flow và request thực tế còn được kiểm tra khi gửi. TTL/dấu phiên cục bộ không chứng minh server vẫn chấp nhận session.

Response extraction của Session Handler có thể cập nhật State chung của profile như traffic thông thường. Variables của manual flow là dữ liệu riêng, không tự đồng bộ mọi `auth.*` từ Session Profile. Nạp profile hoặc extract đúng key khi template cần chúng.

### Nhiều actor (lanes)

Toolbar có một chip cho mỗi actor (sau nhóm nút chạy, ngăn bằng một vạch): chấm màu, tên, session, và sau lần chạy là ô tổng kết (`3✓ 1✗`, `2/5` khi đang chạy; đỏ = có request lỗi, xanh = xong hết). Chip đang chọn có tên in đậm và thanh màu cam ở mép dưới — **default** (= scope/selection của Session Handler), **ask once** (hỏi chọn session ở lần gửi đầu), **no session**, hoặc tên Session Profile cố định. Nhiều actor thì chip tự xuống dòng. Flow chỉ có một actor chạy y như trước.

**Ask once**: ở lần gửi đầu của actor, Corestra mở hộp chọn liệt kê mọi Session Profile đang bật. Profile không sẵn sàng có ghi chú bên cạnh (expired, not logged in, Auth Profile disabled, injection rule has no value…). Session hết hạn nhưng còn giá trị vẫn chọn được và gửi bằng giá trị cuối; các mục còn lại hiện nhưng không chọn được. Corestra không tự login — dùng Auth Now. Session đã chọn được giữ cho actor đó tới khi Reset actor hoặc đổi session.

1. Bấm **＋** để thêm actor (tối đa 8). Khi còn nhiều Auth Profile chưa dùng, **＋** mở menu: các Auth Profile trước, rồi mục **Anonymous** (chọn provider khi có nhiều; gửi request đã bỏ danh tính), cuối cùng **Actor without Auth Profile**. Actor đặt tên theo profile (không có thì A1, A2…) và dùng Session Profile liên kết. Trên flow chưa đụng tới (chỉ có actor mặc định A1, chưa chạy), lần **＋** đầu tiên thay A1 bằng actor mới. Nếu Session Profile liên kết đang tắt, Corestra hỏi **Enable & use** (bật nó rồi dùng) hoặc **Add, strip captured identity**, vì actor không có session riêng sẽ gửi kèm cookie/header của người đã capture request.
2. Nháy đúp chip (hoặc Enter, hoặc chuột phải → **Edit actor…**) để đặt tên, Auth Profile, Data Profile, session và **Strip captured identity** (bỏ header Authorization, tham số token và cookie kiểu session của request đã capture trước khi áp session của actor; cookie CSRF, cookie khác và token trong body mà chính lần chạy này vừa lấy được thì giữ nguyên). Mỗi actor phải có session riêng: hai actor không được cùng dùng scope/Ask hoặc cùng một Session Profile. Actor mới bị trùng session sẽ bắt đầu với **No session injection** và bật Strip captured identity cho tới khi bạn chọn.
3. Chuột phải chip: **Duplicate actor**, **Reset this actor** (chỉ xoá runtime của actor đó). Bấm **×** trên chip hoặc phím Delete để xoá actor (không hỏi; **⋯ › Undo** đưa lại cả biến, session và response). **Reset runtime…** trong menu **⋯** xoá runtime của mọi actor.
4. Từ hai actor trở lên có ô chọn chế độ chạy: **All actors · one by one**, **All actors · in parallel**, **Selected actor only**. Mỗi actor chạy trọn range đã chọn; Stop huỷ mọi actor.
5. Bấm chip để xem biến của actor đó; **Response of** đổi response đang xem; dòng request (màu nền, trạng thái, mã HTTP) luôn theo **actor đang chọn**, đổi chip là đổi theo; bên dưới mỗi request có một dòng pill cho mỗi actor (chấm màu actor, tên — hai actor trùng tên thì có thêm công ty, chật thì công ty bị cắt ngắn; chật hơn thì chỉ còn công ty khi mọi actor cùng một tên, không thì còn vài chữ đầu của cả hai, như `ma ACM` và `ch GLO`; hẹp nữa thì bỏ tên — và mã HTTP, `✗` lỗi, `…` đang chạy, `—` chưa chạy; pill của actor đang chọn được tô đậm, rê chuột xem chi tiết; từ 4 actor pill xếp 2 dòng, vẫn không đủ chỗ thì bỏ tên rồi gom phần còn lại vào `+N`). Chấm ở pane Flows vẫn là kết quả tệ nhất của các actor; Flow Log có bộ lọc actor.
6. **Copy variables to ▾** chép biến dữ liệu sang actor khác, không chép `credentials.*`/`auth.*`.
7. Chuột phải request → **Test as the other actors** (hoặc chuột phải một ô trong Compare → **Test this step as the other actors**): cho mọi actor khác mượn biến dữ liệu của actor đang chọn (ô đã bấm) chỉ trong lần gửi đó, chạy request cho mọi actor rồi mở Compare. Gửi xong, mỗi actor có lại biến riêng của mình.

Ví dụ IDOR nhanh: actor Alice chạy để tạo/lấy `orderId`, chuột phải request đọc order → **Test as the other actors**, rồi xem Compare. Corestra không tự kết luận lỗ hổng; bạn tự đánh giá.

Hai actor dùng chung một TOTP secret sẽ chờ mã mới của nhau (khoảng 30 s).

### Breakpoint và đổi giá trị giữa các actor

1. Bấm chấm nhỏ bên trái request (hoặc chuột phải → **Toggle breakpoint**) để dừng **trước** request đó. Breakpoint chỉ tồn tại khi Burp đang chạy; **Clear all breakpoints** xoá hết.
2. Chạy như bình thường. Tới breakpoint, mọi actor dừng và dialog hiện các biến request kế tiếp dùng (lọc: chỉ biến được dùng, có/không `auth.*`), mỗi actor một cột (từ 3 actor trở lên chọn cặp trái/phải ở header).
3. **→** / **←** chép một giá trị sang actor kia, **⇄** đổi chỗ một giá trị, **⇄ Swap all** đổi tất cả giá trị đang hiện. Có thể sửa trực tiếp; ô đã đổi được tô màu; **Undo changes** trả lại như cũ.
4. **Swap sessions**: hai actor dùng session của nhau cho phần còn lại của lần chạy (thử Bob cầm session Alice mà giữ biến của Bob).
5. Tab **Request**: request kế tiếp của cặp actor trái/phải, đặt cạnh nhau trong editor HTTP của Burp (cặp chọn ở header như tab Variables; 1 actor thì một editor). Request được dựng (biến, inject rule, session) khi mở tab, không gửi gì. Không sửa tay: lúc Continue request được dựng lại nên mã TOTP, nonce, chữ ký luôn mới; đổi biến/session thì tab dựng lại. Đã sửa tay (dòng trạng thái "● Edited"): Continue gửi **đúng bản đó** cho actor đó, không áp lại biến, inject rule và session (rule AWS SigV4 vẫn ký lại); sửa header Host không đổi nơi kết nối (theo **Target…**). **↺ Re-render** bỏ phần sửa tay. Chỉ áp cho lần gửi này, template không đổi, không mang sang Promote; Skip/Stop bỏ phần sửa.
   Tab **Body**: chỉ phần body của request đó (request không có body thì ô rỗng; gõ vào là thêm body). Đây vẫn là cùng một request với tab Request: sửa body là sửa request (hiện "● Edited"), chuyển qua lại hai tab thấy cùng nội dung, Continue gửi đúng bản đó và Content-Length được tính lại theo body mới.
   Dialog mở ở tab nào: **⋯ › Options… → Breakpoint opens on** — Variables (mặc định), Request, Body, hoặc *Last used* (tab bạn để mở ở lần dừng trước). Đây là tuỳ chọn người dùng, áp cho mọi project.
6. **Keep running** (từ 2 actor): bỏ tick actor không cần chạy tiếp. Khi bấm **Continue** hoặc **Skip step**, actor đó dừng luôn trước request này: không gửi thêm gì trong lần chạy đó; các breakpoint sau chỉ còn ghi tên nó ở dòng cảnh báo. Biến và response đã có vẫn giữ; lần Run sau actor chạy lại bình thường. Vẫn chép được giá trị hoặc đổi session từ actor sắp dừng sang actor chạy tiếp.
7. **Continue** gửi request kế tiếp, **Skip step** bỏ qua request đó cho mọi actor còn tick, **Stop** dừng tất cả, không gửi thêm.

**Actor đã dừng trước đó**: nếu một actor hỏng ở bước trước (request lỗi, thiếu biến, chưa đăng nhập được), bị If/Then "Stop flow" dừng, hoặc bị bạn bỏ tick, dialog có dòng cảnh báo ghi tên actor, dừng ở request nào và vì sao. Sau khi chạy, dòng trạng thái và chip của actor cũng ghi như vậy; chip của actor bị If/Then dừng có chữ `ended` ("Stop flow") hoặc `failed` (action bị lỗi, dù request trước đó trả 200). Bấm **Stop** trong dialog cũng được ghi: `Stopped at breakpoint before …`.

Ví dụ IDOR: Alice và Bob cùng tạo order tới bước 2; breakpoint ở request "GET /orders/{{orderId}}"; trong dialog bấm **⇄** ở hàng `orderId`, Continue; mỗi actor đọc order của người kia; bạn so sánh response.

Một actor: breakpoint chỉ để sửa biến trước khi gửi. Hạn chế: retry/jump không vượt qua breakpoint. Các lần swap đã xác nhận được nhớ cho **Promote to Access Testing**.

### So sánh actor và đưa sang Access Testing

- View **Compare** (thanh icon bên phải, khi đang ở Manual Testing) hiện mọi actor cùng lúc: mỗi hàng là một request, mỗi cột là một actor (kèm giờ chạy gần nhất). Ô hiện `status · kích thước · nhóm`: các actor cùng chữ cái nhận cùng status và body (sau ignore rules); actor **Reference** luôn là A. Ô 3xx hiện đích redirect.
- **⚑n**: có n giá trị của actor Reference (biến của nó và các định danh trong response của chính nó) xuất hiện trong response của actor kia. Giá trị mà actor kia tự gửi trong request (chỉ là echo) không được đếm, hiện màu xám ở phần chi tiết.
- **earlier run**: lần chạy gần nhất của actor đáng lẽ gửi request này nhưng chưa tới (dừng giữa chừng), nên câu trả lời đang hiện là của một lần chạy trước. Ô màu xám, ghi `earlier run: 200 · …`, tooltip ghi giờ nhận; bên Response cũng ghi **Earlier run** kèm giờ. Hàng có ô như vậy không được tính là "giống nhau". Request nằm ngoài khoảng đã chọn chạy thì không bị đánh dấu.
- **A\***: giống A chỉ vì ignore rule đã bỏ qua phần khác nhau. Ô không có response ghi lý do, ví dụ `not sent: csrf missing`.
- Bấm một ô để xem chi tiết cặp Reference ↔ actor đó: tóm tắt (status, kích thước, thời gian, số field), diff JSON theo field (Changed / Same / Ignored; mảng ghép theo `id`/`uuid` nếu có), header, các giá trị bị lộ và vị trí, và Authorization / cookie session / token param của hai request **khác nhau hay giống nhau** — để bắt trường hợp actor vẫn mang session của actor khác (dương tính giả).
- **Ignore rules…** (theo project): các field hay thay đổi có sẵn (`*At`, timestamp, requestId/traceId/nonce, csrf, iat/exp/jti; Date, ETag, Set-Cookie, X-Request-Id, Content-Length) và rule của bạn (JSON key, JSON path, header, regex body), kèm số lần khớp. Field bị bỏ qua vẫn hiện (gạch ngang), chỉ không tính khi xếp nhóm.
- **Bỏ qua ở mọi chỗ so sánh**: chuột phải một field hay header đổi trong chi tiết → **Ignore here** (chỉ Compare) hoặc **Ignore everywhere** (mọi chỗ so sánh trong project: Compare, Shadow replay, Vs owner và Retest của Access Testing, diff của Watch, Scenarios). Trong **Ignore rules…**, cột **Ignored** cho biết rule nằm ở đâu; chuột phải để chuyển giữa hai danh sách. Danh sách chung cũng ở **Project > Ignored fields**. Corestra không bao giờ tự thêm rule.
- Field bị bỏ qua có thể che một chỗ lộ dữ liệu, nên mỗi lần so sánh ghi rõ, ví dụ `3 fields ignored (2 everywhere)`: bấm vào để xem đúng các field đó và giá trị hai bên. Khi bật **Hide all-equal steps**, dòng dưới cùng cho biết bao nhiêu step bị ẩn chỉ bằng nhau nhờ ignore rule.
- Chuột phải ô: so với actor khác, gửi response của mọi actor ở step đó sang Burp Comparer, bỏ qua một JSON path, promote.
- **Your mark** (— / Vulnerable / OK / Note) và ghi chú là đánh giá của bạn, lưu trong project. **Export summary…** xuất Markdown (ma trận, mark, ghi chú, giá trị bị lộ) chứa giá trị raw. Corestra không tự kết luận.
- Khi thấy cần kiểm thử lặp lại, chuột phải request (hoặc trong Compare) → **Promote to Access Testing…**:
  1. Chọn kết quả mong đợi cho từng actor (mặc định REVIEW).
  2. Map các biến chỉ có ở Manual (ví dụ giá trị bạn tự gõ) sang key của Data Profile hoặc giá trị tĩnh; chưa map thì không Create được.
  3. **Create** tạo một Flow Target (đang tắt) render `{{var}}` của manual flow khi gửi, cùng mỗi actor có Auth Profile một matrix row (đang tắt). Actor không có Auth Profile bị loại kèm lý do. Các swap đã xác nhận ở breakpoint thành override; mark/ghi chú của request được thêm vào tên row. Không có request nào được gửi.
- `{{pkce.*}}` không được sinh khi chạy trong Access, nên hiện ra như một biến cần map.

### Watch khi gửi request Manual

View **Watch** (thanh icon bên phải, Ctrl+Alt+W) → **Board**, bấm vào dòng của watch → **Console** chạy các Watch đã định nghĩa quanh request Manual:

- Tick **Run on manual sends** (mặc định tắt, không lưu). Watch bật đầu tiên có scope khớp sẽ probe BEFORE, gửi request, rồi probe AFTER.
- **Probe as**: dùng header của chính actor đang gửi, hoặc header của request gần nhất mà actor chủ (owner) đã gửi tới cùng origin. Nhờ vậy khi Bob thao tác trên dữ liệu của Alice, probe đọc trạng thái bằng quyền của Alice.
- Kết quả hiện trong Console với nguồn `Manual · <actor>`; PASS/FAIL chỉ đến từ expectation bạn viết trong Watch. Lỗi probe thành ghi chú, không chặn request.
- AFTER chờ thời gian settle của Watch, nên Stop có hiệu lực sau khi probe xong.

## 6. Ảnh binary và lưu project

Response binary vẫn extract từ bytes gốc. Ví dụ giữ rule **Response → Raw body → base64Encode → image**, rồi dùng body request sau:

```json
{"image":"data:image/png;base64,{{image}}"}
```

Template request được chỉnh dưới dạng text. Không convert binary response qua `bodyToString` để tính base64. Xem [Binary body](BINARY_BODY.md).

Manual flows (request/template, rule, step order và route override) được lưu trong Burp project riêng với Flowise và đi cùng **Project import/export**. Project cũ chưa có chúng vẫn mở bình thường.

Variables, session binding và lịch sử chạy manual chỉ ở RAM, không nằm trong project configuration; mở lại project cần nạp/chạy lại runtime. **Flow Log** riêng của workspace bị chặn ở 1.000 entry và 32 MiB raw HTTP text; entry cũ bị loại hoặc payload quá lớn được ghi rõ là omitted. Editor được dùng lại giữa các manual flow và hai chế độ xem, không tạo thêm native editor cho từng lần mở.

**Clean Burp Project Data** xoá cả manual flows/runtime. Khi job manual chưa kết thúc, cleanup/import bị chặn để tránh job cũ gửi thêm request hoặc ghi trả State vào project vừa thay.
