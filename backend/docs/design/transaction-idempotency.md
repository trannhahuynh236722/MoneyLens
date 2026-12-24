# Thiết kế Idempotency-Key cho giao dịch MoneyLens

Trạng thái: DRAFT, chờ phê duyệt. Phạm vi là POST /api/transactions tạo MANUAL. Mục tiêu là mỗi thao tác đã commit của một tài khoản chỉ tạo một giao dịch khi client gửi lại cùng key, kể cả sau mất response, restart backend hoặc chuyển VPS.

Thiết kế dùng receipt bền trong MariaDB, UNIQUE theo user và key, lưu fingerprint cùng response ban đầu. Không thay đổi moneylens_db, backend, Android hoặc dữ liệu cũ ở bước thiết kế. SQL nháp nằm tại [transaction_idempotency.sql.draft](../migrations/drafts/transaction_idempotency.sql.draft), ngoài thư mục migration/resource tự chạy.

## A Cấu trúc bảng đề xuất

Bảng transaction_idempotency dùng InnoDB, dành riêng cho thao tác tạo giao dịch MANUAL. Không dùng chung bảng này cho một nghiệp vụ khác mà chưa thiết kế lại phạm vi key.

| Cột | Kiểu | Ý nghĩa |
| --- | --- | --- |
| idempotency_id | BIGINT AUTO_INCREMENT | Khóa chính nội bộ |
| user_id | BIGINT NOT NULL | Chỉ lấy từ JWT đã xác thực |
| idempotency_key | VARBINARY(36) NOT NULL | UUID v4 dạng ASCII viết thường, 36 byte, do client tạo một lần cho một ý định lưu |
| fingerprint_version | SMALLINT UNSIGNED NOT NULL | Phiên bản chuẩn hóa và hash, ban đầu 1 |
| request_fingerprint | BINARY(32) NOT NULL | SHA-256 của request chuẩn hóa |
| state | ENUM PENDING, COMPLETED | PENDING chỉ tồn tại trong transaction chưa commit |
| transaction_id | BIGINT NULL | ID do MariaDB sinh; bắt buộc dương khi COMPLETED |
| response_version | SMALLINT UNSIGNED NULL | Phiên bản JSON response, ban đầu 1 |
| response_status | SMALLINT UNSIGNED NULL | 201 khi COMPLETED |
| response_body | MEDIUMTEXT utf8mb4 | JSON response gốc, không có token/header/credentials |
| created_at | DATETIME(6) NOT NULL | Thời gian UTC do database cấp khi claim key |
| completed_at | DATETIME(6) NULL | Thời gian UTC khi hoàn thành receipt |

Ràng buộc cốt lõi là UNIQUE uq_ti_user_key(user_id, idempotency_key). VARBINARY giúp so sánh key theo byte, tránh phụ thuộc collation và quy tắc khoảng trắng của chuỗi SQL. Không đặt UNIQUE lên fingerprint: người dùng có thể chủ động tạo hai giao dịch giống nội dung bằng hai key khác nhau.

Foreign key user_id tham chiếu users.user_id, ON DELETE CASCADE, phù hợp việc xóa tài khoản và dữ liệu liên quan hiện tại. Không tạo foreign key transaction_id trong phương án này: receipt phải còn bảo vệ key nếu giao dịch bị hard delete hoặc đưa sang kho lưu trữ về sau. transaction_id là định danh lịch sử, không phải yêu cầu rằng giao dịch phải còn tồn tại mãi. Quyết định này cần phê duyệt; tính nhất quán được bảo đảm bằng transaction chung, đọc lại theo cả ID và userId, cùng test/audit ownership. Nó không bảo vệ khỏi việc quản trị viên sửa receipt thủ công.

Lưu response ban đầu thay vì lấy dữ liệu hiện tại qua GET khi replay. Nhờ vậy việc đổi title, xóa mềm hoặc thay đổi contract sau này không làm thay đổi receipt của thao tác tạo. Replay không khôi phục giao dịch đã xóa và không chứng minh giao dịch hiện còn trong danh sách GET. Snapshot là dữ liệu tài chính nhạy cảm và phải được bảo vệ như bảng transactions.

MEDIUMTEXT tránh giới hạn 64 KiB của TEXT: một note hợp lệ có thể tạo JSON dài hơn do ký tự escape. CHECK yêu cầu JSON hợp lệ và các trường kết quả đầy đủ khi COMPLETED. CHECK không tự ngăn việc ứng dụng commit PENDING; service phải có guard trước commit và test cho invariant này.

## B Migration SQL dự kiến

File .sql.draft chứa DDL đã comment toàn bộ để không thể vô tình chạy trực tiếp. Chưa đăng ký với Flyway/Liquibase hay đặt trong src/main/resources hoặc src/test/resources. Không có backfill, DROP, ALTER, thay đổi bảng transactions hay câu lệnh chọn database.

Trước khi triển khai cần kiểm tra SHOW CREATE TABLE users, quyền DDL, phiên bản MariaDB, chế độ CHECK/unique_checks, SQL mode và engine. Việc áp dụng đầu tiên phải ở Testcontainers. DDL như CREATE TABLE gây implicit commit trong MariaDB; không coi BEGIN/ROLLBACK là cơ chế hoàn tác migration. [MariaDB về implicit commit](https://mariadb.com/docs/server/reference/sql-statements/transactions/sql-statements-that-cause-an-implicit-commit)

Thứ tự triển khai dự kiến sau phê duyệt: kiểm thử schema mới trong QA, áp dụng bảng mới qua migration được quản lý, rồi triển khai backend yêu cầu header. Nếu rollback ứng dụng, nên giữ bảng và receipt; quay về writer cũ bỏ qua key sẽ làm mất bảo đảm chống trùng.

## C Contract và luồng POST

### Header và response

Header Idempotency-Key là contract ứng dụng đề xuất, chưa được backend hiện tại xử lý. Giá trị là đúng một UUID v4 canonical viết thường, không dấu ngoặc kép, không khoảng trắng, không chuỗi gộp nhiều header. Từ chối thiếu/sai/đa giá trị bằng 400 trước khi chạy SQL. Ví dụ giả:

```http
POST /api/transactions
Content-Type: application/json
Idempotency-Key: 8d957b63-8b26-4c6a-a42d-582d8c2f80b1
```

JWT vẫn bắt buộc; không đưa userId hay key vào body. Không ghi token, Authorization, raw key, fingerprint hoặc response tài chính vào access log.

| Tình huống | HTTP và hành vi |
| --- | --- |
| Tạo mới hợp lệ | 201, TransactionResponse đã lưu; Idempotency-Replayed: false |
| Cùng user/key, cùng nội dung đã commit | 201, JSON snapshot và transactionId cũ; Idempotency-Replayed: true; không INSERT giao dịch |
| Cùng user/key, nội dung hợp lệ khác | 409, code IDEMPOTENCY_PAYLOAD_MISMATCH; không trả fingerprint hoặc nội dung cũ |
| Cùng key nhưng user khác | Phạm vi độc lập; không đọc receipt của user kia |
| JWT thiếu/sai/hết hạn | 401; không đọc hay claim receipt |
| Body/key sai định dạng | 400; không lưu key |
| Tạo mới với category inactive | 403, rollback key và giao dịch |
| Tạo mới với category không có hoặc thuộc người khác | 404 như contract hiện tại; rollback key |
| Lock timeout/deadlock trước commit | Rollback toàn bộ, 503 IDEMPOTENCY_TEMPORARILY_UNAVAILABLE |
| Không biết COMMIT đã thành công hay chưa | 503 TRANSACTION_OUTCOME_UNKNOWN; không khẳng định đã rollback |
| Receipt PENDING đã commit hoặc version không hỗ trợ | 503, cảnh báo vận hành; không chiếm lại key hoặc tạo giao dịch |

Response replay dùng Content-Type application/json và Cache-Control: no-store. Chỉ replay status/body hợp lệ đã lưu, không replay header Authorization, cookie hay header tùy ý. Trả JSON đã serialize, tránh serialize String thêm lần nữa thành một chuỗi JSON có dấu ngoặc kép.

Ví dụ body mới và replay đều có cùng dữ liệu giả:

```json
{
  "transactionId": 91,
  "categoryId": null,
  "transactionType": "EXPENSE",
  "title": "Ăn sáng",
  "amount": 35000.00,
  "merchantName": null,
  "transactionDate": "2026-11-21T08:30:00",
  "note": "Bánh mì và cà phê",
  "sourceType": "MANUAL"
}
```

Header yêu cầu là thay đổi contract cần phê duyệt. Không có nhánh fallback âm thầm tạo giao dịch khi thiếu key. GET, login/register giữ contract hiện tại.

### Fingerprint phiên bản 1

Không hash raw JSON: thứ tự thuộc tính, khoảng trắng và cách viết số có thể khác mà ý nghĩa không đổi. Dùng các giá trị đã parse và validate của CreateTransactionRequest. Quy tắc phải giống trên mọi instance:

1. userId là long dương từ JWT, biểu diễn thập phân không dấu cộng/zero đầu.
2. transactionType giữ đúng INCOME hoặc EXPENSE.
3. title áp dụng Java String.strip như service hiện tại. Không thêm lowercase hoặc Unicode NFC.
4. amount phải vượt qua validation hiện tại trước, rồi setScale(2, UNNECESSARY).toPlainString. 1, 1.0 và 1.00 cùng thành 1.00; 1.000 vẫn bị từ chối vì request hiện tại giới hạn scale 2.
5. transactionDate hợp lệ, năm 1000–9999, giây nguyên, dạng uuuu-MM-dd'T'HH:mm:ss. Không timezone.
6. categoryId là chuỗi long dương hoặc null. Không bao gồm tên/category metadata vì chúng có thể đổi.
7. note giữ nguyên như dữ liệu được lưu; thiếu và null tương đương; chuỗi rỗng khác null. Không strip note hay đổi newline.
8. sourceType luôn MANUAL; không hash merchantName/sourceSnapId/deletedAt do client cung cấp vì các trường đó không được nhận.

Chuỗi byte canonical dùng định dạng có độ dài rõ ràng để tránh nhập nhằng khi note chứa dấu phân cách:

- Prefix ASCII MoneyLens/POST/api/transactions, theo sau là byte 0.
- Số phiên bản 1 dưới dạng unsigned 16 bit big endian.
- Lần lượt 8 giá trị text ở trên: userId, transactionType, title, amount, transactionDate, categoryId, note, MANUAL.
- Mỗi giá trị có signed 32 bit big endian biểu diễn độ dài byte UTF-8, rồi chính các byte đó. Null dùng độ dài -1 và không có payload; chuỗi rỗng có độ dài 0.
- request_fingerprint = SHA-256 của toàn bộ dãy byte; lưu 32 byte, không lưu canonical plaintext.

Không đưa JWT, thời hạn token, thiết bị, key, thời gian nhận request hay transactionId vào fingerprint. Token refresh không được biến request cũ thành request khác. Bắt buộc có golden vectors cho tiếng Việt, emoji, null/rỗng, CRLF/LF, tiền và ngày trước khi triển khai.

Giữ canonicalizer/response version 1 khi rolling deploy và khi replay receipt cũ. Phiên bản mới phải so sánh bằng fingerprint_version đã lưu, không tự ghi đè hash. Thay đổi validation/normalization không được làm mất khả năng replay request v1 đã thành công; cần duy trì đường xử lý v1 hoặc version hóa contract có kế hoạch. Version không biết phải fail closed, không INSERT mới.

### Luồng tạo và replay

Orchestrator không mở một transaction bao ngoài cả nhánh tạo và nhánh duplicate, và phải từ chối ambient transaction tại entry để không giữ lock từ caller. Nó gọi một bean transactional riêng qua Spring proxy; không self-invocation. Nhánh replay dùng transaction mới có khả năng khóa ghi, không đánh dấu readOnly khi dùng FOR UPDATE.

1. Xác thực JWT, validate header và body theo contract v1; tính dữ liệu chuẩn hóa/fingerprint.
2. Bean tạo mở một transaction InnoDB qua cùng DataSource/JdbcTemplate, rollbackFor = Exception.class.
3. INSERT claim PENDING vào transaction_idempotency, ràng buộc UNIQUE user/key quyết định quyền tạo.
4. Nếu claim thành công, khóa và kiểm tra category theo user hoặc danh mục chung bằng luồng hiện tại. Category hợp lệ phải còn active và đúng loại.
5. INSERT transactions; lấy generated key; đọc lại bằng transaction_id và user_id trong cùng transaction.
6. Serialize TransactionResponse trước commit; UPDATE receipt thành COMPLETED, lưu ID, response status/body/version và completed_at UTC. Yêu cầu đúng một row chuyển trạng thái, đúng user/key và fingerprint.
7. Guard trước commit phải xác nhận receipt của thao tác đã COMPLETED. Không được commit nhánh return sớm với PENDING.
8. Commit cả hai bảng; chỉ sau khi commit thành công mới trả 201.
9. Nếu claim gặp duplicate, chỉ chuyển lỗi duplicate từ chính bước claim thành lỗi nội bộ riêng. Để lỗi này thoát bean transactional và rollback transaction cạnh tranh hoàn toàn.
10. Orchestrator bắt lỗi claim bên ngoài transaction đã kết thúc, rồi mở transaction mới và SELECT receipt theo user/key FOR UPDATE trên writer primary.
11. Receipt COMPLETED: so sánh fingerprint theo version đã lưu. Cùng nội dung trả snapshot; khác trả 409. Không chạy lại kiểm tra trạng thái category, không gọi INSERT transactions. Category bị archive sau lần tạo không được làm mất receipt hợp lệ.
12. Không tìm thấy receipt sau một lỗi được cho là duplicate: báo lỗi kỹ thuật; không tự giả định thành công hay tạo lại trong cùng request.

Chỉ duplicate tại câu INSERT claim được xử lý như replay. Duplicate/constraint error ở INSERT transactions hoặc các thao tác khác vẫn là lỗi nghiệp vụ/kỹ thuật hiện tại và phải rollback. Không catch mọi DataIntegrityViolationException rồi trả thành công.

## D Request đồng thời và nhiều instance

Dùng INSERT thường và UNIQUE; không dùng SELECT trước rồi INSERT làm cơ chế quyết định quyền tạo. Hai request A/B cùng user/key cạnh tranh ở InnoDB:

| Kết quả A | Kết quả B |
| --- | --- |
| A commit COMPLETED | B gặp duplicate sau khi chờ; rollback transaction B, đọc receipt bằng transaction mới; replay hoặc 409 |
| A rollback | Claim A biến mất; INSERT claim của B có thể thành công, B trở thành request tạo |
| A còn giữ lock quá thời hạn | B rollback transaction và trả 503; không tạo key mới |
| B cùng key nhưng payload khác | Nếu A commit, B trả 409; nếu A rollback thì chưa có thao tác thành công để ràng buộc key |

Lock của FOR UPDATE chỉ có tác dụng trong transaction. UNIQUE là hàng rào database, không phải affected-row count hay khóa RAM. [MariaDB constraints](https://mariadb.com/docs/server/reference/sql-statements/data-definition/constraint), [MariaDB FOR UPDATE](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/selecting-data/for-update)

Không dùng INSERT IGNORE vì nó có thể làm nhẹ những lỗi không phải duplicate. Không dùng REPLACE vì nó có thể xóa/thay receipt cũ. Không cần ON DUPLICATE KEY UPDATE trong baseline; cách đếm affected rows của upsert còn phụ thuộc CLIENT_FOUND_ROWS nên không dùng count để đoán ai là creator. [MariaDB upsert](https://mariadb.com/docs/server/reference/sql-statements/data-manipulation/inserting-loading-data/insert-on-duplicate-key-update)

Thiết lập transaction/lock/HTTP timeout có giới hạn trước triển khai; đề xuất chờ claim tối đa khoảng 5 giây và deadline transaction khoảng 10 giây, phải kiểm chứng tương tác giữa JDBC, InnoDB và reverse proxy. Lock timeout có thể chỉ hủy một statement, nên Spring phải rollback cả transaction trước khi trả lỗi. Không tự retry transaction hoặc POST ở backend.

Sau duplicate phải đọc trên primary bằng transaction mới/current read, không đọc replica có lag hoặc snapshot cũ. PENDING không được commit riêng bằng REQUIRES_NEW. Transaction mới dùng cho replay chỉ bắt đầu sau khi transaction cạnh tranh đã rollback; không có transaction ngoài giữ lock.

Trên VPS, mọi instance dùng cùng writer database, cùng canonicalizer, cùng quy tắc key và JWT issuer/key verification. Không cần sticky session hay cache RAM để đảm bảo đúng. Proxy phải chuyển nguyên header, dùng HTTPS và không tự retry POST. Backup/restore phải nhất quán giữa transactions và transaction_idempotency; restore thiếu receipt làm mất bảo đảm chống trùng.

Nhiều điện thoại của cùng user dùng chung namespace key. Chuyển một bản nháp sang máy khác phải giữ key; hai ý định độc lập được tạo key khác nhau dù cùng nội dung. UUID không thay cho xác thực, ownership vẫn lấy từ JWT trong mỗi request.

## E Rollback và mất response

| Điểm lỗi | Trạng thái sau khi database giải quyết transaction |
| --- | --- |
| JWT/body/header không hợp lệ | Không claim key, không có giao dịch |
| Category bị từ chối sau claim | Rollback claim, không có giao dịch mới |
| Lỗi INSERT, đọc lại, serialize hoặc ghi receipt | Rollback cả claim và giao dịch |
| Backend chết trước commit | InnoDB rollback khi transaction/connection được giải phóng; request khác có thể chờ lock |
| Commit thành công nhưng HTTP response mất | Receipt COMPLETED và giao dịch cùng tồn tại; gửi lại cùng key/nội dung trả ID/JSON cũ |
| Kết nối database đứt trong COMMIT | Kết quả chưa xác định; tra lại cùng key trên primary khi kết nối phục hồi, không tự tạo key khác |
| Crash sau commit, backend chạy trên instance khác | Instance mới replay từ MariaDB; không cần bộ nhớ instance cũ |

Không ghi nhận 4xx/5xx thành receipt thành công. Khi transaction đã rollback thì key chưa bị ràng buộc bởi một giao dịch thành công; người dùng có thể sửa request và dùng lại key sau lỗi chắc chắn. Với timeout hoặc kết quả chưa xác định phải giữ nguyên key và payload để đối soát.

Client tương lai phải lưu bản nháp, key và tài khoản trước lần gửi đầu, giữ chúng qua timeout/process death/token refresh. Không tự đánh dấu thất bại đồng nghĩa chưa lưu. Không tự sinh key mới hay tự đồng bộ dữ liệu cũ. Chỉ thiết kế ở đây, chưa sửa Android. HTTP không bảo đảm POST lặp lại là an toàn nếu thiếu cơ chế idempotency của ứng dụng. [RFC 9110 mục 9.2.2](https://www.rfc-editor.org/rfc/rfc9110.html#section-9.2.2)

## F Vòng đời và tương thích dữ liệu cũ

Baseline giữ receipt COMPLETED, key, fingerprint và snapshot suốt vòng đời tài khoản; không có TTL hoặc job tự xóa. PENDING là trạng thái transaction tạm thời, không có TTL để request khác chiếm lại. Client không được tái sử dụng key cho một thao tác mới.

Không chọn TTL 24 giờ/30 ngày rồi xóa hoàn toàn row: request cũ quay lại sau thời hạn sẽ trở thành INSERT mới. Nếu cần giảm dung lượng, phương án thay thế là giữ key/fingerprint/transactionId như tombstone vĩnh viễn và chỉ xóa snapshot sau thời hạn được phê duyệt, ví dụ 90 ngày. Khi không còn snapshot, trả 410 IDEMPOTENCY_REPLAY_EXPIRED, tuyệt đối không tạo lại giao dịch. Phương án này thay đổi yêu cầu luôn trả response cũ, nên chưa thuộc baseline và cần quyết định riêng.

Khi xóa tài khoản theo chính sách đã được phê duyệt, FK user CASCADE xóa receipt cùng dữ liệu tài khoản. Backup có thời hạn bảo lưu riêng. Không tái cấp lại user_id đã xóa cho tài khoản khác.

Giao dịch hiện có không được backfill key hoặc gán chủ sở hữu lại. GET vẫn hoạt động như cũ. Cơ chế này chỉ bảo vệ request được xử lý bởi backend mới với key hợp lệ; không thể phát hiện chắc chắn một giao dịch cũ được gửi lại với key mới. Không hash nội dung để chặn mọi giao dịch giống nhau.

Rủi ro còn lại gồm client đổi key sau timeout, canonicalizer khác nhau giữa phiên bản, manual SQL sửa receipt, mất một phần backup, multiple writer không có cùng ràng buộc đồng bộ và tăng dung lượng snapshot. Receipt chỉ bảo đảm thao tác tạo trong database; email, push hoặc side effect ngoài DB sau này cần outbox riêng. SHA-256 không phải cơ chế mã hóa dữ liệu tài chính.

## G Các quyết định và bằng chứng cần trước triển khai

| Quyết định cần phê duyệt | Baseline đề xuất |
| --- | --- |
| Header bắt buộc và định dạng | Một UUID v4 canonical viết thường; thiếu/sai trả 400; không fallback |
| Phạm vi UNIQUE | user_id và key, dùng chung trên mọi điện thoại/instance |
| Replay response | 201 và JSON gốc, header Idempotency-Replayed; Cache-Control no-store |
| Retention | Giữ đầy đủ đến khi xóa tài khoản, không tự xóa theo TTL |
| Quan hệ transaction_id | ID lịch sử không FK; giữ receipt khi hard delete/archive; ownership kiểm tra trong cùng transaction |
| Chuẩn hóa và version | Quy tắc v1 cố định; giữ tương thích receipt cũ qua rolling deploy |
| Xử lý cạnh tranh | INSERT claim, rollback lỗi duplicate rồi transaction replay mới trên primary |
| Timeout và lỗi tạm thời | Deadline hữu hạn, 503 và giữ key; không tự retry |
| Migration và deploy | QA trước, migration được quản lý riêng, không cho writer cũ bỏ qua key |
| Bảo mật và vận hành | Hạn chế quyền DB/log, backup đồng bộ hai bảng, chính sách xóa tài khoản |

Các kiểm thử cần bổ sung sau khi được phép triển khai:

- Cùng user/key/payload gửi tuần tự và đồng thời chỉ có một row transactions và một receipt COMPLETED; mọi response 201 có cùng ID. Request timeout/deadlock có thể trả 503 nhưng không để lại bản ghi một phần.
- Cùng key và payload khác trả 409, không thêm row; hai user cùng key độc lập.
- A rollback trước commit thì B có thể tạo; A commit thì B replay. Kiểm tra lock timeout/deadlock, không commit PENDING.
- Chèn lỗi sau INSERT, sau serialize và sau UPDATE receipt: không để lại dữ liệu một phần.
- Mất response sau commit, restart backend, refresh JWT và đổi instance vẫn replay cùng ID.
- Title strip, số 1/1.0/1.00, tiếng Việt/emoji, note null/rỗng và JSON đổi thứ tự có golden vectors đúng.
- Phiên bản canonicalizer cũ/mới và response snapshot qua rolling deploy.
- Category được archive sau commit không phá replay; giao dịch xóa mềm/hard delete không bị tái tạo.
- Chặn thiếu/đa giá trị key, key sai định dạng, JWT sai và dò key của user khác.
- Backup/restore cả hai bảng giữ invariant; nếu chấp thuận TTL sau này, key quá hạn không được tái tạo.
- Chạy trên MariaDB Testcontainers trước khi xem xét migration production; dữ liệu giả và datasource guard như Phase 2C1-QA.

47 test PASS của Phase 2C1-QA là bằng chứng cho API trước idempotency. Chúng chưa kiểm chứng schema/thuật toán mới này. Bước thiết kế chỉ tạo hai file tài liệu/SQL nháp, không chạy migration hay chuyển sang Phase 2C2.
