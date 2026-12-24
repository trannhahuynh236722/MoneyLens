# MoneyLens V2 · VISION-01B.1 live verification

**VISION_LIGHTWEIGHT_LIVE_PARTIAL** · 15/12/2026

Gemini đã chấp nhận schema năm chuỗi và nhận diện đúng ảnh QA01. Luồng live chưa đạt end-to-end vì kiểm tra envelope từ chối phần text có thêm metadata `thoughtSignature`. Chạy lại validator và mapper trên chính JSON text đã trả về thì đạt. Bước đánh giá này chạy offline với phản hồi đã lưu.

## Một request được duyệt

| Hạng mục | Kết quả |
|---|---|
| Ảnh và thời điểm | QA01 với SHA-256 `412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378`, gửi lúc 16:27:22 giờ Việt Nam |
| Project và model | `moneylens-smartsnap`, `gemini-3.5-flash-lite` được yêu cầu và cũng là version provider trả về |
| Transport | HTTP 200, một candidate, finish reason STOP, 1.746 ms |
| Token | 445 prompt, 74 candidate, 519 tổng. Không có trường thinking riêng. Tổng trừ prompt là 74. Usage ghi nhận nằm trong ngân sách 2.500 input và 1.200 output. |
| Ledger live | 1/1 attempt, `STOPPED`, 0 retry |
| Billing | Free Tier được xác minh, Billing OFF trước và sau request. Quota tức thời chưa xác minh, theo phê duyệt riêng. |

Raw response được lưu trong thư mục QA hạn chế quyền và đối chiếu SHA-256 `12c225074ba5be0793a25e8c0a1b7ec438f52fcfe3f272c9b26c4503f737fd7f`. Repo lưu kết quả đã lọc và bản preview, không lưu giá trị signature.

## Kiểm chứng kỹ thuật

Schema provider đã được chấp nhận. Kết quả có một phần JSON text và đúng năm string theo schema. Live envelope validator chỉ chấp nhận part có key `text`, nên dừng khi part có thêm `thoughtSignature`. Gemini có thể gắn thought signature vào part trong luồng API, và signature không phải dữ liệu domain của draft. Cách xử lý phù hợp cho lần sửa sau là cho phép metadata đã nhận dạng đi cùng text trong envelope, vẫn từ chối content type ngoài phạm vi và giữ kiểm tra strict đối với JSON text. [Gemini thought signatures](https://ai.google.dev/gemini-api/docs/thought-signatures)

Offline replay lấy nguyên JSON text từ candidate đã hoàn tất, bỏ metadata ngoài JSON khỏi đầu vào mapper, xác minh category thuộc allowlist rồi map thành công. Hồ sơ giữ cả **live validation FAIL** và **offline replay PASS**. Prompt, schema, config, mapper và khóa đã dùng cho lần live giữ nguyên. Bảy ca bổ sung kiểm tra wrapper đã đạt offline trước dispatch, cùng 19 ca phục hồi trước đó.

## Giá trị người dùng trên QA01

| Trường | Output thực tế |
|---|---|
| Tiêu đề đề xuất | Trà sen ít đường |
| Loại vật phẩm | Đồ uống |
| Danh mục | Đồ uống, `qa-drinks` |
| Brand | Model trả chuỗi rỗng, mapper giữ `null` |
| Mô tả | Model ghi nhãn màu nâu, chữ trắng, Trà sen Ít đường và 330 ml. Lưu dưới dạng quan sát model chưa xác minh. |
| Giá và thông tin giao dịch | Giá, merchant, ngày mua, tiền tệ và receipt breakdown đều `null`. Evidence xác minh rỗng. |
| Review | Bắt buộc. Draft liệt kê merchant, ngày mua, tổng tiền và tiền tệ là trường thiếu. Chưa đo trường nào UI sẽ yêu cầu nhập để lưu hoặc số thao tác Android. |

Tên và category khớp ground truth **1/1 ảnh được đánh giá**, không có giá được tạo. Kết quả là bằng chứng ban đầu trên một ảnh nhãn QA. Độ chính xác thực tế và Android UX chưa được đo.

## An toàn và bàn giao

Private claim và ledger ghi bảo lưu trước HTTP. Không thử thêm request sau lần đầu. Ledger VISION-01B cũ vẫn STOPPED tại 1/3. Đã đối chiếu 2.140 hash được bảo vệ, phản hồi gốc của cả hai lần, HEAD và fingerprint Git index. Không có thay đổi production, database, Product Memory, APK, ADB hay P.4B. M1 và M3 hoàn thành, M2 đạt một phần. VISION-02 chưa được triển khai.

Các artifact nằm trong `qa/vision-01b.1` với tiền tố `live-`. [Kết quả đã lọc](../../qa/vision-01b.1/live-actual-recognition.json) · [Preview offline từ output thật](../../qa/vision-01b.1/live-review-preview.json) · [Đánh giá validation](../../qa/vision-01b.1/live-validation-result.json)
