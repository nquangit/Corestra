# Làm việc với giao diện Corestra

Hướng dẫn ngắn về các thành phần giao diện dùng chung ở mọi tab.

## Command palette

**Ctrl+Alt+K** (đổi được trong Project > Hotkeys) hoặc nút kính lúp trên cùng thanh icon bên phải mở ô tìm kiếm ở giữa
phía trên tab Corestra. Gõ vài chữ để:

- chuyển tới một tab, flow, Auth/Session profile hay trang cài đặt;
- chạy nhanh: Run flow, Run Auth Now, Validate Access project, Toggle details, Open Watch / Open Global Retry / Open Log;
- **Getting started** và các lệnh **Help: …** (mở trang wiki tương ứng trong trình duyệt).

## Getting started

Icon checklist trên thanh rail (hoặc lệnh palette "Getting started") mở ba công thức ngắn: capture một flow nhiều bước;
re-login tự động cho một actor; ma trận access control. Mỗi bước tự đánh dấu **Done** khi project đã có thứ đó, nút **Go**
nhảy tới đúng chỗ làm bước đó. Lần đầu mở tab Corestra trên project trống, view này tự mở.

Enter / → để mở, Esc để đóng. Phím tắt chỉ có hiệu lực khi tab Corestra đang hiện.

## Thanh icon bên phải (view rail)

Dải icon rộng 36 px, màu nền panel của Burp đậm hơn một chút, ở mép phải ngoài cùng của Corestra, có ở mọi tab. Từ trên xuống, giữa các nhóm có vạch ngăn (hoặc tiêu đề khi đang hiện tên):

- Nút **kính lúp** mở command palette.
- **Live traffic**: **Sessions** (`Ctrl+Alt+U`, xem [Session Scope](SESSION_SCOPE.md)), **Shadow** (xem [Shadow Replay](SHADOW_REPLAY.md)), **Global Retry** (`Ctrl+Alt+G`), **Watch** (`Ctrl+Alt+W`). **Diagnostics**: **Log** (`Ctrl+Alt+N`). **Help**: **Getting started**. Các mục này luôn có và giữ nguyên vị trí ở mọi tab. Phím đổi được trong Project > Hotkeys.
- Nhóm mang tên **tab đang mở**: Flowise có **Target**, **If/Then**, **Trigger** của step đang chọn; Manual Testing có **Compare**, **If/Then**. Drawer cất tạm nằm tiếp theo, dưới nhóm **Waiting**.
- **View names** (nút cuối cùng của rail) chọn khi nào hiện tên cạnh icon, dùng chung cho mọi project:
  - **Show names on hover** (mặc định): dừng chuột trên rail thì tên mở sang trái, đè lên nội dung, nội dung không bị xê dịch; đưa chuột ra khỏi cả vùng đang mở thì đóng lại. Bấm thẳng vào icon thì view mở ra và tên không bung cho tới khi chuột rời rail.
  - **Always show names**: rail luôn mở, nội dung hẹp lại.
  - **Icons only**: không bao giờ mở tên; xem tooltip của icon.
- Bấm icon để mở view, bấm lại để ẩn (giữ nguyên trạng thái). Mọi icon màu cam trên ô xám; view đang hiện
  có ô màu cam của Burp với icon trắng; view đang ẩn có viền cam.
- Số (pill trung tính) ở góc trên phải = số thứ view đang có cho step đang chọn (ví dụ số rule If/Then đang bật; trên 9
  hiện `9+`). Chấm ở góc dưới phải = có tin mới (tooltip của Log ghi số lỗi/cảnh báo mới); đĩa có dấu **!** = một trạng thái kéo dài tới khi bạn đổi (ví dụ đang tạm dừng live session handling).
- View mở thành drawer từ mép phải: kéo mép trái (thanh grip, chỉ ở đó có con trỏ resize) để đổi độ rộng, **ghim** (pin) để drawer chiếm chỗ
  và nội dung tab co lại thay vì bị che; độ rộng và trạng thái ghim được nhớ theo từng view.
- Esc hoặc bấm ra ngoài một view chưa ghim: nếu **không có gì chưa lưu** thì view **đóng hẳn** (icon không còn viền);
  nếu đang sửa dở (ví dụ trang sửa rule If/Then, Auth Provider chưa lưu) thì view được **cất tạm (stash)**, icon có viền cam.
- Mỗi **loại** drawer giữ được một bản cất tạm cùng lúc: ví dụ một Flow settings, một Auth Provider, một Auth Profile
  có thể cùng chờ; mỗi bản có một ô trên rail. Mở cùng loại cho bản ghi khác khi bản cũ còn sửa dở sẽ hỏi quay lại hay đóng nó.
- Watch, Global Retry, Log, Sessions vẫn mở khi chuyển tab gốc.

## Drawer (panel bên phải)

Auth Provider, Auth Profile, **⚙ Flow settings** của Flowise và các trình sửa trong Access Testing
mở thành panel đè lên bên phải tab thay vì dialog (hiện đủ độ rộng ngay, không có hiệu ứng trượt):

- Đóng drawer (Close hoặc Esc) là **lưu**; **Ctrl+S** lưu ngay mà không đóng.
- Trong lúc bạn mở một record mà nó bị đổi ở nơi khác (login mới, import, danh sách), Corestra chỉ ghi những ô **bạn đã sửa** lên bản
  mới nhất. Nếu cùng một ô bị đổi ở cả hai nơi, hoặc record đã bị xoá, nó hỏi bạn thay vì tự ghi đè.
- Dialog có ô nhập (OK/Cancel): Esc hoặc ✕ sẽ hỏi trước khi bỏ nội dung bạn vừa nhập; **Cancel** bỏ ngay.
- Bản ghi chưa hợp lệ (ví dụ Flow Contract còn lỗi) sẽ hỏi **Discard** hoặc
  **Keep editing**.
- Menu bên trái là các mục; huy hiệu cạnh mục cho biết số lỗi/số rule.
- Chuyển sang tab gốc khác thì drawer tạm ẩn, quay lại vẫn còn. Đổi theme Burp khi drawer/trang đang ẩn
  thì trang đó được vẽ lại theo theme mới khi mở.
- Mỗi lúc chỉ một drawer. Drawer bị ẩn (ví dụ ⚙ Flow settings) hiện thành một icon tạm trên
  thanh icon bên phải, dưới các view (nhóm **Waiting**); bấm icon đó, **Ctrl+Alt+B**, hoặc mở lại đúng chức năng đó (ví dụ bấm lại
  **⚙ Flow settings**) để hiện lại chính drawer đó. Mỗi chức năng chỉ có một drawer, không mở thêm bản thứ hai.

## Cột trái và vùng chi tiết (Flowise, Manual Testing)

- Cột trái (420 px, hẹp nhất 340 px): danh sách step ở trên, tab chi tiết ở dưới (Flowise: **Rules**; Manual Testing:
  **Variables · Rules**; Target, If/Then, Trigger và Compare nằm trên thanh icon). Request |
  response bên phải chiếm hết chiều cao.
- **⤢** phóng to vùng tab (danh sách step thành bộ chọn `Step n/N · tên ▾ ◀ ▶`); **▾** thu gọn
  (Ctrl+Alt+D); double-click tên tab cũng phóng to. Chế độ và divider được nhớ theo từng flow.
- Nút **«** thu cả cột thành dải hẹp.
- **⧉ Pop out**: đưa các tab chi tiết cùng các view của step trên thanh icon (Flowise: Rules · If/Then ·
  Trigger · Target; Manual Testing: Variables · Rules · If/Then) sang một cửa sổ riêng (mỗi workspace một cửa sổ, tiêu đề
  `Corestra · flow › Step n: tên`), tiện khi có màn hình thứ hai. Cửa sổ đi theo step đang chọn; cột
  trái còn danh sách step và thanh **Bring back · Focus**. Đóng cửa sổ (X, Esc) hoặc **Bring back**
  là gắn lại đúng tab/divider/chế độ cũ. Vị trí cửa sổ được nhớ; màn hình cũ không còn thì cửa sổ
  ra giữa màn hình của Burp.
- Request template trong Flowise chỉ xem: step mới lấy từ capture, **+ Add step → Paste raw
  request…** hoặc **From Proxy history…**.

## Flowise: step, rule và trạng thái chạy

- Một thanh công cụ: **Run flow**, **Run step** (**Ctrl+Enter**), **Run from here**, rồi trạng thái chạy; **Ctrl+Alt+X** dừng lần chạy. Menu **⋯** có **Render**, **Strict**, **Context**
  (Auth Profile, Data Profile, Custom variables… cho lần chạy bấm tay) và **Send via**. Cài đặt nào khác mặc định thì hiện thành chip cạnh nút
  Run (`as Bob`, `step 4 via Proxy`); bấm chip để đổi. Step lỗi: bấm
  vào trạng thái để chọn step đó. Không còn tab Execution và Notes.
- **Run step** và **Run from here** dùng lại giá trị mà lần chạy trước của flow để lại. **Render** hiện
  request mà step tạo ra (target rule, inject rule, SigV4) nhưng không gửi. Session của Session Handler chỉ được
  thêm lúc Run step gửi thật nên Render không hiện; xem request đã gửi trong Flow Log. **Strict**: không chạy khi còn
  biến được tham chiếu mà chưa có giá trị, và dừng ở inject rule đầu tiên không áp được thay vì gửi thiếu.
  **Stop** hiện ở chỗ Run flow khi đang chạy và không gửi thêm step nào; nút Run chỉ bật lại khi request đang bay đã xong. Flow chưa có step bật
  thì Run flow bị tắt; flow rỗng hướng dẫn capture (chuột phải › Extensions › Corestra › Add to Corestra Flow,
  Ctrl+Alt+F; step giữ đúng thứ tự request đã gửi).
- Mỗi step hai dòng: số thứ tự · tên · host (ở step đầu và chỗ đổi host) · status/ms của lần chạy gần nhất (cập nhật khi đang
  chạy), rồi method · endpoint · badge `E`/`I` (extract/inject), `If` (bấm để mở view If/Then), `⚡` (auto trigger), `N not applied` (rule
  inject/extractor không áp được ở lần chạy gần nhất; hover để xem). Hover xem
  endpoint, số rule và ghi chú; chuột phải **Clear note** xoá ghi chú. **⋯** trên dòng đang trỏ hoặc đang chọn mở menu của dòng (hoặc Shift+F10). Xoá step/rule không hỏi:
  **Undo** (Ctrl+Z) đưa lại cho tới thay đổi kế tiếp. Từ 15 step có ô lọc trên danh sách.
- **Đường giá trị**: bên trái danh sách, các đường nối step **đang chọn** với step cho nó giá trị và step dùng giá trị của nó; các dòng
  được nối ghi `gives token` / `uses token`. Nét liền = đã có rule; nét đứt = giá trị khớp nhưng chưa có rule (dùng **Suggest**); vòng
  tròn vàng = không gì trong flow đặt biến đó. Hover để xem chi tiết, bấm để tới step. Rule inject ghi `from step N`, menu có **Go to step N**.
- Chuột phải tab flow → **Copy as Mermaid diagram**: chép flow thành sequence diagram cho báo cáo (GitHub, Obsidian, HackMD vẽ được). Chỉ có tên
  biến, không có giá trị; path giữ như lúc capture, bỏ phần query.
- Tab **Rules**: **Inject** ở trên **Extract**, mỗi rule một câu kèm pill kết quả lần chạy gần nhất
  (giá trị, `no match`, `missing x`); rule chung nằm dưới **⚙ From flow settings**. Hover xem đủ mọi
  trường. Add / double-click / Enter mở **trang sửa rule ngay trong tab** (**← Rules**, **Enabled**,
  **Save** hoặc Ctrl+S). Trang hiện các ô hay dùng và một dòng **Result**; tên, cách ghi, transform và live
  test đầy đủ nằm trong **▸ More** (mở ra thì trang chiếm cả cột). Rời trang khi còn thay đổi chưa lưu (← Rules, Esc, đổi step/flow/tab) sẽ hỏi
  **Save / Discard / Keep editing**; rule/step đã bị xoá thì có **Save as new rule**. Manual Testing
  và Flow settings dùng cùng trang này.
- View **If/Then** (thanh icon, badge = số rule đang bật): mỗi rule điều kiện/hành động là một câu, kèm `fired ×N` của lần chạy gần nhất.
- View **Target** (thanh icon, badge 1 khi có target rule áp cho step): pill + một dòng mô tả nơi gửi;
  tick **Override the target for this step** để sửa rule riêng của step ngay trong view (tự lưu), xem
  [Target rules](TARGET_RULES.md).
- View **Trigger** (thanh icon, badge 1 khi auto trigger bật): form hiện sẵn, không có nút Edit. Đầu
  view: **Auto trigger On/Off**, một dòng tóm tắt và pill cảnh báo (ví dụ không có match rule = khớp mọi
  request của tool đã chọn). Match rule sửa trong thẻ ngay dưới danh sách (**Apply**/Enter,
  **Cancel**/Esc); **Requests must match: All rules / Any rule**; **↻ From request** thêm rule
  Method/Host/Path chính xác còn thiếu. Mục **Live response**: tổng hợp output riêng của trigger này
  (Raw responses / Summaries / Extracted variables, tick các step trong phạm vi chạy của trigger).
  Drawer hẹp hơn 760 px thì một cột, rộng hơn thì When | phần còn lại.

## Flowise: Highlight view

**Editor | ◉ Highlight** cạnh combo Template/Saved (**Ctrl+Alt+I**, nhớ theo flow) thay hai editor Burp
bằng bản xem chỉ đọc của cùng message:

- Extract rule đọc ở đâu: nền màu của biến; inject rule ghi ở đâu: viền đứt. Cùng màu = cùng biến
  trong cả flow (8 màu).
- Rule thêm header/field/param mới: phần thêm hiện chữ nghiêng đúng chỗ (dòng có dấu `+` ở gutter).
  Biến chưa có giá trị: đỏ. Rule không tìm thấy chỗ: liệt kê ở banner.
- JSON được pretty-print, dòng dài tự xuống dòng; gutter đánh dấu dòng có highlight (tooltip = chi
  tiết); legend liệt kê mọi biến, bấm chip để chỉ hiện biến đó. **Ctrl+F** tìm trong message.
- Chọn dòng rule ở tab Rules thì viền chỗ của rule; hover dòng thì tô nhẹ; bấm vào vùng highlight thì
  chọn rule tương ứng (rule chung mở Flow settings).
- Đi theo Template / Last sent / Saved / Last run. Body > 512 KB chỉ hiện thông báo, không highlight.
  Muốn Pretty/Hex hay sửa thì về **Editor**.

## Bảng trống, menu, thông báo

- Bảng trống hiện gợi ý và nút làm ngay (ví dụ **+ Add extract rule**, **Auto extract**); chuột
  phải vẫn mở menu đầy đủ.
- Menu chuột phải chia nhóm bằng đường kẻ: tạo, sửa, clipboard, chạy, gợi ý, xóa. Chỉ xóa có chữ đỏ.
- Thông báo ngắn (Saved, Copied…) hiện ở góc dưới phải và tự ẩn.
- Dải đỏ **Not saved: …** phía trên các tab = Corestra chưa ghi được vào project file; thay đổi vẫn dùng được nhưng sẽ mất khi đóng Burp. Bấm **Retry**.
- Dialog giữ kích thước bạn kéo; lần mở sau nhớ lại kích thước đó.

## Watch: Board và Configure

View **Watch** (thanh icon, Ctrl+Alt+W) có hai chế độ ở trên cùng:

- **Board** (mặc định khi đã có watch): mỗi watch đang bật là một dòng, như bảng điện chứng khoán. Ô bên trái: tên,
  trạng thái (`OK`, `N failed`, `error`, `not run yet`), giờ chạy gần nhất và request kích hoạt
  (`POST /api/transfer (alice)`), nút **▶** (Check now) và **⟳** (tự probe 5 s / 30 s / 1 min, mặc định Off, mỗi lúc
  một watch; không bao giờ tự gửi khi bạn chưa bật). Bên phải là một ô cho mỗi observation: mỗi account một dòng
  (giá trị sau request gần nhất và thay đổi before→after của chính request đó `▲ +3` / `▼ -50` / `=`; `➜` = account
  đã gửi request; nếu lần poll sau đọc ra giá trị khác thì thêm `now X`), sparkline ~30 giá
  trị gần nhất, viền trái xanh/đỏ theo expectation của key đó, nền vàng ~1 s khi giá trị vừa đổi. Collection hiện số
  phần tử. Phía trên các ô là chip tham số của request đó (`amount = 10`, `currency = KHR`, `to = bob`,
  `target_currency = USD`: request variables trước, rồi tham số query/body, bỏ cookie) để đối chiếu "yêu cầu chuyển gì"
  với "mỗi account thực mất/nhận bao nhiêu". Corestra không tự quy đổi tiền tệ hay tự kết luận đúng/sai. Bấm vào dòng
  để mở ngay bên dưới:
  - **Console**: như trước.
  - **Run**: request gần nhất (hoặc dòng History bạn chọn): mỗi account một dòng với before, after, Δ của từng
    observation; dấu thập phân thẳng hàng, account gửi request in đậm.
  - **Transfers**: mỗi request một dòng, mới nhất trên cùng: giờ, request, người gửi, tham số, rồi cột Δ có dấu cho
    từng account × observation (`alice Δ balance_khr -10`, `bob Δ balance_usd +0.0024`). **Hide unchanged columns**
    bật sẵn; bấm tiêu đề cột để sắp xếp; chuột phải **Copy all as CSV**. Đọc: tham số = "yêu cầu gì", cột Δ = "thực
    tế mỗi account mất/nhận bao nhiêu". Mất lẻ khi đổi tiền, phí không ai yêu cầu, tiền vào nhầm account hay trừ
    hai lần đều lộ ra thành con số không khớp với request.
  - **History**: như trước.
- **Configure**: mỗi watch một tab (chấm xanh = bật, đỏ = lần chạy gần nhất có expectation fail, xám = tắt; `+` tạo
  mới, double-click đổi tên, kéo để đổi thứ tự, chuột phải Duplicate / Delete). Bên dưới là trình sửa General · Probe ·
  Request variables · Observations · Expectations · Display & timing.
- Chưa có watch nào: thẻ "No watches yet" với nút **+ New watch**.

**Nhiều account trong một watch.** General › **Accounts**: tick tối đa 8 Auth Profile. Mỗi lần chạy, probe được gửi
một lần cho từng account (lần lượt, trước và sau request) với session của Session profile liên kết với Auth Profile
đó (bật profile đó trong Session Handler), giống lane FIXED của Manual Testing. Không tick account nào = như cũ: probe
copy header (Cookie, Authorization…) của request sống. Account gửi request được nhận ra qua header `X-Corestra-User`
hoặc session mà Session Handler đã áp. Cột **Applies to** của expectation: **All accounts**, **Triggering account**
(chỉ account gửi request) hoặc **Other accounts** (các account còn lại). Ví dụ: alice chuyển tiền → `balance
DELTA_EQUALS -50` cho Triggering account và `balance UNCHANGED` cho Other accounts; nếu số dư của carol cũng giảm thì
dòng `carol · balance` fail và lời giải thích ghi tên carol. Khi không nhận ra account gửi (Check now, Poll), các
expectation Triggering/Other được bỏ qua kèm ghi chú. Một account lỗi (session tắt, probe lỗi) chỉ làm dòng của
account đó lỗi, các account khác vẫn có kết quả.

**Console** (trong dòng Board đang mở): **Snapshot baseline** lưu lần probe hiện tại, **Check now** (F5) probe
lại, **Poll** 5 s / 30 s / 1 min. So sánh **vs baseline**, **vs previous** hoặc **pick 2** điểm trên
timeline (Ctrl+click điểm thứ hai). Bảng Observed keys hiện Baseline / Now / Δ / Expect / Result;
khung diff (JSON/Raw) liệt kê mọi path đổi, **Watch this JSON path** biến một dòng diff thành
observation. Probe dùng lại header của request sống gần nhất mà Watch thấy. Kết quả từ Manual
Testing hiện ở đây với nguồn `Manual · <actor>`.
