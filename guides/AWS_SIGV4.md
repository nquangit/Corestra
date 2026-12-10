# Ký request bằng AWS SigV4

Target inject **REQUEST_AWS_SIGV4** ký request bằng AWS Signature Version 4 (`AWS4-HMAC-SHA256`) ngay trước khi gửi.
Dùng được ở inject rule của Flowise step (cả Access Testing, teardown, Auto Trigger, Manual Testing) và ở
injection rule của Session Handler profile (ký request từ Repeater, Proxy, Intruder…).

## 1. Chuẩn bị credential

Lưu access key và secret trong một Auth Profile (tab Credentials), ví dụ `awsAccessKey`, `awsSecretKey`, và
`awsSessionToken` nếu là credential tạm (STS). Không nên gõ secret trực tiếp vào rule: dùng placeholder.

## 2. Flowise: thêm rule ký

1. Mở step → **Inject Rules** → thêm rule, **Target** = `REQUEST_AWS_SIGV4`.
2. Ô Selector, Value source, Write và Transforms ẩn đi; điền các trường AWS SigV4:
   - **Access key** `{{credentials.awsAccessKey}}`, **Secret key** `{{credentials.awsSecretKey}}`
   - **Session token** `{{credentials.awsSessionToken}}` (để trống nếu không có)
   - **Region** `us-east-1`, **Service** `execute-api` (API Gateway), `s3`, `lambda`, `es`…
   - **Signed headers**: `all` (mặc định) hoặc danh sách `content-type;x-api-key`
   - **Payload**: `signed` (SHA-256 của body) hoặc `unsigned` (`UNSIGNED-PAYLOAD`, cho S3)
   - **Send X-Amz-Content-Sha256**: bật cho S3 (tự bật khi Service = `s3`)
3. Lưu và chạy step. Diagnostic của step ghi `signed with AWS4-HMAC-SHA256 Credential=AKID…/ngày/region/service/aws4_request, SignedHeaders=…`.

Giá trị lưu trong rule là một khối `key=value`, mỗi dòng một khóa:

```text
accessKey={{credentials.awsAccessKey}}
secretKey={{credentials.awsSecretKey}}
sessionToken={{credentials.awsSessionToken}}
region=us-east-1
service=execute-api
signedHeaders=all
payload=signed
contentSha256=false
```

## 3. Session Handler

Trong profile standalone, thêm injection rule với **Target** `REQUEST_AWS_SIGV4`, double-click ô **Value Template** để mở form
**AWS SigV4 signing**. Bảng hiện nguyên cấu hình đã nhập (giá trị dài tự xuống dòng). Giá trị lấy từ `{{session.*}}`
(`{{credentials.*}}` ở profile standalone làm rule bị bỏ qua). Profile linked Auth Profile không giữ rule riêng
(chuyển sang Linked là xoá rule), nên Session Handler chưa ký SigV4 theo từng actor. Rule này được phép cho session binding vì ký lại
lần nữa chỉ thay thế header ký cũ, không nhân đôi.

## 4. Rule ký luôn chạy cuối

`InjectionService` dời mọi rule `REQUEST_AWS_SIGV4` ra sau tất cả rule khác của cùng một lần inject, bất kể thứ tự
trong bảng. Header, query, body do rule trước thêm vào nằm trong chữ ký. Corestra:

- đặt `X-Amz-Date` (giờ UTC hiện tại), `X-Amz-Security-Token` khi có token, `X-Amz-Content-Sha256` khi bật,
  rồi `Authorization`; header cũ cùng tên bị thay, không nhân đôi;
- `all` ký mọi header trừ `Authorization`, `User-Agent`, `Expect`, `Content-Length`, `Connection`,
  `X-Amzn-Trace-Id` và `X-Corestra-User` (Burp có thể đổi các header này sau khi ký); luôn ký `host`, `x-amz-date`;
- path: service khác S3 chuẩn hóa `.`/`..`/`//` rồi encode lại path đang gửi (double encoding); S3 giữ nguyên path và
  encode một lần; query được decode, encode lại theo RFC 3986 và sắp xếp.

Thứ gì sửa request **sau** bước inject (actor auth của Access Testing, session project chèn vào flow, session binding của Auto Trigger khi bật **Inherit session**) không nằm trong
chữ ký: không sao nếu nó chỉ thêm header mới, nhưng sẽ làm hỏng chữ ký nếu sửa header đã ký, query hoặc body.

## 5. Lỗi thường gặp

| Hiện tượng | Nguyên nhân |
|---|---|
| `AWS SigV4 config: missing region` | Thiếu trường bắt buộc (access key, secret key, region, service). |
| `AWS SigV4 needs a Host header` | Request không có Host và không đến từ request template. |
| AWS trả `SignatureDoesNotMatch` | Region/service sai, header đã ký bị sửa sau khi ký, hoặc S3 thiếu `payload=unsigned`/`contentSha256`. |
| `The request signature … expired` | Đồng hồ máy lệch quá 5 phút. |

Thông báo lỗi và diagnostic không bao giờ chứa secret key hay session token. Export an toàn (sanitized) giữ region,
service, policy và placeholder, chỉ che giá trị access key / secret / token viết thẳng.
