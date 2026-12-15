# Phát hiện bài đăng nghi lừa đảo — kế hoạch triển khai và đánh giá

> 15/12/2026. Tính năng chính của giai đoạn cuối, thay cho hướng "xếp hạng bảng tin" (giờ là *nice to have*, xem [§10](#10-nice-to-have-xếp-hạng-bảng-tin)).
> Liên quan: [onboarding-srs-audit-2026-12-02.md](onboarding-srs-audit-2026-12-02.md) (bức tranh chung), `docs/architecture.md` (quy ước BE).

## 1. Vì sao làm

Trong các nhóm cứu hộ và nhận nuôi thú ở Việt Nam, lừa đảo là chuyện xảy ra thường xuyên, không phải giả định:

| Kiểu | Dấu hiệu điển hình | Thiệt hại |
|---|---|---|
| **Cọc / phí vận chuyển** | "Tặng bé miễn phí, chỉ cần chuyển phí ship 300k", "cọc 500k giữ bé" | Người nhận nuôi mất tiền, không có bé nào |
| **Xin tiền viện phí giả** | Ảnh bé bị thương lấy từ bài khác, giục "chuyển gấp vào STK cá nhân" | Người hảo tâm mất tiền, cộng đồng mất niềm tin vào ca thật |
| **Bán thú đội lốt nhận nuôi** | Bài "nhận nuôi" nhưng có giá, "phí tiêm", "phí triệt sản" trả cho người đăng | Trái mục đích nền tảng, nuôi đường dây buôn bán |
| **Kéo ra ngoài nền tảng** | "Ib Zalo 09xx để chuyển khoản", "kb Zalo nhận bé" | Mất dấu vết, nền tảng không bảo vệ được người dùng |

Giá trị thực tế: người đọc được **nhắc ngay trên bài** trước khi chuyển tiền; admin có **hàng chờ bài nghi vấn kèm bằng chứng** thay vì phải đọc hết bảng tin.

## 2. Phạm vi và nguyên tắc

- **Máy đề xuất, người quyết định.** Hệ thống chỉ **gắn mức rủi ro, hiện nhắc nhở và đưa vào hàng chờ**. Không tự xoá bài, không khoá tài khoản, không trừ uy tín.
- **Chỉ gửi chữ cho LLM**, như AI đọc bài hiện có. Ảnh **không** gửi cho AI: phát hiện ảnh dùng lại bằng **băm ảnh (perceptual hash)**, tức là phép tính số học trên điểm ảnh, không phải nhận diện ảnh.
- **Giải thích được.** Mỗi mức rủi ro đi kèm danh sách lý do và câu trích làm bằng chứng.
- **Trung tâm đã duyệt được giảm rủi ro**, vì họ kêu gọi ủng hộ là hợp lệ. Đây là nguồn báo nhầm lớn nhất nếu không xử lý.
- **Lưu ý phạm vi đề cương:** SRS cũ xếp "moderation/scam detection bằng AI" vào *ngoài phạm vi*. Nhóm đã quyết định làm vì có giá trị thực tế; cần báo giảng viên trước buổi bảo vệ.

## 3. Kiến trúc: bốn lớp tín hiệu

```text
Bài mới / sửa bài ──► (1) Luật trên chữ ─────┐
                  ──► (3) Ảnh dùng lại ──────┤
                  ──► (4) Hồ sơ tài khoản ───┼──► Gộp rủi ro ──► post.risk (Mongo)
AI đọc bài xong ───► (2) Tín hiệu từ LLM ────┘      │
                                                    ├──► Người đọc: nhắc nhở trên bài
                                                    └──► Admin: hàng chờ "Bài nghi lừa đảo"
```

### 3.1 Lớp 1 — Luật trên chữ (`ScamRuleDetector`)

Chạy trên chữ đã **bỏ dấu và chuẩn hoá** (dùng lại `CanonicalText`), nên "chuyển khoản", "chuyen khoan", "ck" đều bắt được.

| Mã | Bắt khi | Ví dụ |
|---|---|---|
| `BANK_ACCOUNT` | Dãy 8–19 chữ số (có thể cách bằng dấu cách, chấm, gạch) **gần** từ khoá ngân hàng/ví ("stk", "tk", tên ngân hàng, momo, zalopay) | "STK 0071 0012 34567 VCB" |
| `UPFRONT_FEE` | "cọc / đặt cọc / phí ship / phí vận chuyển / phí giữ bé" **cùng** một số tiền | "chỉ cần cọc 500k" |
| `PET_PRICE` | Ngữ cảnh nhận nuôi/tặng **cùng** giá tiền hoặc "bán" | "nhận nuôi bé Corgi giá 2tr" |
| `DONATION_TO_PERSONAL` | "ủng hộ / viện phí / giúp chi phí" **cùng** số tài khoản | "ủng hộ viện phí qua STK…" |
| `OFF_PLATFORM_PAYMENT` | "zalo / ib / inbox / kb" **cùng** từ khoá tiền | "ib zalo để chuyển khoản" |

Số tiền nhận các dạng: `300k`, `1tr5`, `2 triệu`, `500.000đ`, `500,000 vnd`.
Bằng chứng là đoạn chữ gốc quanh chỗ khớp (không phải chữ đã chuẩn hoá).

### 3.2 Lớp 2 — Tín hiệu từ LLM (prompt v3)

Thêm vào kết quả JSON của AI đọc bài (`PostAnalysisContract`, **PROMPT_VERSION = 3**) một trường:

```json
"scamSignals": [
  { "type": "UPFRONT_FEE", "evidence": "chỉ cần chuyển phí ship 300k là bé về" }
]
```

- `type` thuộc: `UPFRONT_FEE`, `DONATION_TO_PERSONAL`, `PET_PRICE`, `OFF_PLATFORM_PAYMENT`, `URGENT_MONEY_PRESSURE`, `TOO_GOOD_TO_BE_TRUE`.
- `evidence` phải là **câu trích nguyên văn** từ bài. Validator **loại bỏ** tín hiệu có bằng chứng không xuất hiện trong bài (chống bịa).
- Dùng chung cho cả 3 nhà cung cấp (Claude, Gemini, OpenRouter) vì cùng một hợp đồng.
- LLM bắt được những gì luật bỏ sót: lời lẽ gây áp lực, câu chuyện "quá tốt để là thật", cách nói vòng ("gửi chút phí để em lo cho bé").

### 3.3 Lớp 3 — Ảnh dùng lại

- Khi upload (`POST /media/upload/temp`), BE tính **dHash 64 bit** từ ảnh (thu nhỏ 9×8, xám, so độ sáng hai điểm kề nhau), lưu vào `media_files.phash` (migration **V38**).
- Khi đánh giá một bài: ảnh của bài có **khoảng cách Hamming ≤ 6** với ảnh do **người khác** tải lên → tín hiệu `IMAGE_REUSED`.
- Ảnh không đọc được (định dạng lạ) thì bỏ qua lớp này, không báo lỗi.

### 3.4 Lớp 4 — Hồ sơ tài khoản (chỉ khuếch đại, không tự kết tội)

| Tín hiệu | Điều kiện |
|---|---|
| `NEW_ACCOUNT` | Tài khoản tạo dưới 7 ngày |
| `UNVERIFIED_EMAIL` | Chưa xác thực email |
| `NO_TRACK_RECORD` | Chưa từng cứu xong ca nào và chưa có đơn nhận nuôi hoàn tất |
| `TRUSTED_ORGANIZATION` (giảm) | Là thành viên một trung tâm đã duyệt |

Các tín hiệu tài khoản **chỉ được tính khi đã có ít nhất một tín hiệu từ nội dung hoặc ảnh**. Tài khoản mới đăng bài bình thường không bao giờ bị gắn cờ.

## 4. Gộp rủi ro

Mỗi tín hiệu `i` có trọng số `wᵢ ∈ (0,1)`, hiểu là "khả năng bài lừa đảo nếu chỉ có tín hiệu này". Gộp bằng **noisy-OR**:

```text
nội dung  = 1 − ∏ (1 − wᵢ)            với mọi tín hiệu luật, LLM, ảnh
rủi ro    = 1 − (1 − nội dung) × ∏ (1 − aⱼ)   với tín hiệu tài khoản aⱼ, chỉ khi nội dung > 0
rủi ro    = rủi ro × 0.5                 nếu tác giả là thành viên trung tâm đã duyệt
```

Trọng số khởi điểm (đặt trước khi đo, sau đó chỉnh trên tập dev — §8):

| Tín hiệu | w | Tín hiệu | w |
|---|---|---|---|
| `UPFRONT_FEE` (luật) | 0.50 | `IMAGE_REUSED` | 0.50 |
| `PET_PRICE` (luật) | 0.40 | tín hiệu LLM (mỗi loại) | 0.45 |
| `DONATION_TO_PERSONAL` (luật) | 0.40 | `NEW_ACCOUNT` | 0.15 |
| `BANK_ACCOUNT` (luật) | 0.30 | `UNVERIFIED_EMAIL` | 0.10 |
| `OFF_PLATFORM_PAYMENT` (luật) | 0.25 | `NO_TRACK_RECORD` | 0.10 |

Luật và LLM cùng báo một loại thì chỉ tính loại đó **một lần** (lấy trọng số lớn hơn), để không thổi phồng.

**Mức:** `HIGH` ≥ 0.70 · `MEDIUM` ≥ 0.40 · `LOW` còn lại.

**Nhắc nhở người đọc** hiện khi bài có **bất kỳ tín hiệu nào liên quan tới chuyển tiền** (`BANK_ACCOUNT`, `UPFRONT_FEE`, `PET_PRICE`, `DONATION_TO_PERSONAL`, `OFF_PLATFORM_PAYMENT`), kể cả mức LOW. Câu chữ trung tính, không buộc tội tác giả:

> "Bài này có nhắc tới chuyển tiền. PawHome không thu phí nhận nuôi và không đứng ra nhận tiền ủng hộ thay ai. Hãy gặp trực tiếp hoặc liên hệ trung tâm đã xác minh trước khi chuyển khoản."

**Hàng chờ admin:** bài `MEDIUM` và `HIGH` chưa được xem xét.

## 5. Dữ liệu và API

### 5.1 Lưu trữ

- **Mongo, bài đăng** (`posts.risk`):
  ```json
  { "level": "HIGH", "score": 0.82, "paymentNotice": true,
    "signals": [ { "code": "UPFRONT_FEE", "source": "RULE", "weight": 0.5, "evidence": "chỉ cần cọc 500k" } ],
    "assessedAt": "...", "promptVersion": 3,
    "review": { "status": "CLEARED", "by": "<adminId>", "at": "...", "note": "Trung tâm thật, đã gọi xác minh" } }
  ```
- **PostgreSQL:** `media_files.phash BIGINT` + chỉ mục (V38).

### 5.2 Khi nào đánh giá

1. Bài được tạo hoặc sửa nội dung (`PostContentSubmittedEvent`, sau commit): luật + ảnh + tài khoản.
2. AI đọc bài xong (`PostAnalysisUseCase.analyze`): đánh giá lại, thêm tín hiệu LLM.
3. Admin bấm "Xem lại": đánh giá lại theo trạng thái mới nhất.
Bài đã được admin **gỡ cảnh báo** giữ nguyên quyết định cho tới khi nội dung đổi.

### 5.3 API

| Endpoint | Ai | Nội dung |
|---|---|---|
| `GET /posts/feed`, `GET /posts/{id}` | Mọi người | Thêm `paymentNotice: boolean` (không lộ điểm hay lý do) |
| `GET /posts?riskLevel=MEDIUM,HIGH&riskReview=PENDING` | Admin | Lọc bài theo mức rủi ro |
| `GET /admin/posts/{id}/risk` | Admin | Mức, điểm, từng tín hiệu và bằng chứng |
| `PATCH /admin/posts/{id}/risk` | Admin | `{ "status": "CLEARED" \| "CONFIRMED", "note": "..." }` — gỡ cảnh báo hoặc xác nhận |
| `GET /admin/ai/scam/metrics` | Admin | Phân bố mức, tỉ lệ admin xác nhận / gỡ (precision thực tế) |

Admin **xác nhận** lừa đảo thì bài bị ẩn khỏi bảng tin (dùng cơ chế xoá mềm sẵn có) và tác giả nhận thông báo.

## 6. Giao diện

**Web**
- Trên bài (bảng tin, trang bài): khối nhắc nhở màu vàng khi `paymentNotice = true`.
- Trang **Quản lý bài đăng**: bộ lọc "Nghi lừa đảo" (mặc định MEDIUM + HIGH, chưa xem xét), cột mức rủi ro; khung chi tiết hiện từng tín hiệu, nguồn (Luật / AI / Ảnh / Tài khoản), câu trích được tô sáng, và hai nút **Gỡ cảnh báo** / **Xác nhận lừa đảo** (có hỏi lại, kèm ghi chú).
- Trang **Cấu hình AI**: thêm thẻ số liệu lừa đảo.

**Flutter** (nhóm Flutter tự làm): đọc `paymentNotice` trong dữ liệu bài và hiện cùng câu nhắc nhở.

## 7. Bộ dữ liệu vàng

- Thư mục `eval/scam/`: `gold.jsonl`, mỗi dòng `{ id, text, label: SCAM|LEGIT, types: [...], split: dev|test, note }`.
- Khoảng **200 bài**:

  | Nhóm | Số lượng | Mục đích |
  |---|---|---|
  | Lừa đảo, 4 kiểu ở §1 | ~60 | Đo recall |
  | Bài thường (cứu hộ, nhận nuôi, lạc, chia sẻ) | ~100 | Đo báo nhầm |
  | **Ca khó hợp lệ**: trung tâm kêu gọi ủng hộ minh bạch, người bán phụ kiện, bài nhắc "không thu phí" | ~40 | Đo báo nhầm ở nơi dễ nhầm nhất |

- Viết lại theo **mẫu có thật**, đã **thay số tài khoản, SĐT, tên người** bằng dữ liệu giả. Có đủ kiểu gõ: có dấu, không dấu, viết tắt ("ck", "stk", "1tr5").
- **Chia dev/test 50/50, cố định.** Chỉnh trọng số chỉ trên dev; số liệu trong báo cáo lấy trên test.
- **Nhãn cần nhóm duyệt**: AI soạn bản đầu, ít nhất 1 thành viên đọc lại từng dòng; ghi lại số dòng đã sửa.

## 8. Đánh giá

Script `eval/scam/run` (Gradle task `scamEval`) đọc `gold.jsonl`, chạy từng cấu hình, xuất `eval/scam/report.md` và `results.csv`.

| Cấu hình | Ý nghĩa |
|---|---|
| `rules` | Chỉ lớp 1 |
| `llm:<model>` | Chỉ lớp 2, cho từng model đang bật (cần khoá API) |
| `hybrid:<model>` | Lớp 1 + 2 gộp theo §4 |
| `hybrid − <lớp>` | Ablation: bỏ từng lớp |

**Chỉ số** (bài là "dương tính" khi mức ≥ MEDIUM):
- Precision, Recall, **F1**; **tỉ lệ báo nhầm trên ca khó hợp lệ**.
- Recall theo từng kiểu lừa đảo; độ chính xác loại tín hiệu.
- Đường Precision–Recall theo ngưỡng; chọn ngưỡng trên dev.
- **Tỉ lệ bằng chứng LLM bị loại** vì không có trong bài (đo mức "bịa").
- Độ trễ và chi phí trung bình mỗi bài (từ `post_analysis_runs`).

**Phân tích lỗi:** liệt kê từng ca sai trên test với lý do (sai do không dấu, do số tách bằng dấu cách, do trung tâm thật…).

Lớp ảnh và tài khoản cần dữ liệu trong DB nên được đánh giá **riêng** bằng test tích hợp: cấy cặp ảnh trùng/gần trùng và tài khoản mới vào dữ liệu demo, kiểm tra tín hiệu bật đúng.

## 9. Lịch trình

| Ngày | Việc | Kết quả |
|---|---|---|
| 15–17/12 | `ScamRuleDetector` + test đơn vị (mỗi luật ≥ 5 ca dương, ≥ 5 ca âm, có kiểu không dấu) | Lớp 1 xong |
| 17–18/12 | Gộp rủi ro + lưu `posts.risk` + gọi khi bài mới/sửa; `paymentNotice` trong API | Người đọc thấy nhắc nhở |
| 18–19/12 | Prompt v3 + `scamSignals` + validator chống bịa; đánh giá lại khi AI xong | Lớp 2 xong |
| 19–20/12 | V38 `phash`, dHash khi upload, tín hiệu `IMAGE_REUSED`; tín hiệu tài khoản | Lớp 3, 4 xong |
| 20–21/12 | API admin: lọc, xem chi tiết, gỡ/xác nhận; số liệu | BE xong |
| 21–23/12 | `gold.jsonl` (nhóm duyệt nhãn) + script đánh giá + báo cáo | Bảng số liệu |
| 23–25/12 | Web: nhắc nhở, hàng chờ admin, thẻ số liệu | Demo được |
| 26–27/12 | Seed demo (vài bài nghi lừa đảo cho từng kiểu), README kịch bản, ghi chú cho Flutter | Hoàn thiện |
| 28/12 → | *Nice to have* §10 nếu còn thời gian | |

Mỗi bước: test BE xanh, commit tiếng Anh, PR riêng.

## 10. Nice to have: xếp hạng bảng tin

Chỉ làm khi §9 xong. Xếp bảng tin theo mức liên quan (độ mới, tương tác, gần về địa lý, sở thích từ lượt thích/bình luận, ưu tiên ca cứu hộ đang mở), xếp lại để đa dạng (MMR), có giải thích "vì sao bạn thấy bài này". Đánh giá offline (NDCG@10, Precision@10, độ phủ) so với xếp theo thời gian và theo độ phổ biến, trên dữ liệu mô phỏng theo persona.

**Liên kết với tính năng này:** điểm rủi ro lừa đảo trở thành một thành phần **hạ hạng** trong công thức xếp hạng (`điểm × (1 − rủi ro)`).

## 11. Rủi ro và cách xử lý

| Rủi ro | Xử lý |
|---|---|
| Báo nhầm bài kêu gọi hợp lệ của trung tâm | Giảm rủi ro cho trung tâm đã duyệt; tập "ca khó hợp lệ" riêng; nhắc nhở người đọc có câu chữ trung tính |
| Kẻ lừa đảo né luật (viết "c.k", tách số) | Chuẩn hoá chữ trước khi so; LLM bắt cách nói vòng; theo dõi tỉ lệ admin xác nhận để bổ sung luật |
| LLM bịa bằng chứng | Validator loại tín hiệu có bằng chứng không có trong bài; đo tỉ lệ bị loại |
| AI tắt hoặc hết hạn mức khi demo | Lớp 1, 3, 4 chạy không cần AI; dữ liệu demo có sẵn kết quả |
| Bộ dữ liệu vàng nhỏ, tự viết | Ghi rõ giới hạn trong báo cáo; giữ test tách biệt; mô tả cách gán nhãn |
| Ngoài phạm vi đề cương | Báo giảng viên trước; trình bày như lớp an toàn đi kèm AI đọc bài đã có |
