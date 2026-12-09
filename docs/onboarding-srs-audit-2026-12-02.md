# PawHome — Tài liệu cho người mới: SRS tóm tắt, audit BE/Web/Flutter và kế hoạch

> Cập nhật 02/12/2026. Viết cho người vừa vào dự án: đọc xong biết sản phẩm làm gì, ai dùng, mỗi kho mã đang ở đâu và việc tiếp theo là gì.
> Tài liệu này **tổng hợp và thay phần mô tả** của [srs-and-feature-proposals-2026-11-16.md](srs-and-feature-proposals-2026-11-16.md); các đề xuất tính năng cũ ở đó vẫn giữ để tham khảo.

## Mục lục

0. [Đọc trong 5 phút](#0-đọc-trong-5-phút)
1. [Bức tranh tổng thể](#1-bức-tranh-tổng-thể)
2. [Nhóm tính năng](#2-nhóm-tính-năng)
3. [Use case](#3-use-case)
4. [Luồng người dùng (user workflow)](#4-luồng-người-dùng)
5. [Audit: Backend](#5-audit-backend)
6. [Audit: Web](#6-audit-web-paw-home-ui)
7. [Audit: Flutter — đang lỗi thời tới đâu](#7-audit-flutter-paw-home-flutter)
8. [Bảng phủ tính năng: BE × Web × Flutter](#8-bảng-phủ-tính-năng)
9. [Kế hoạch cho nhóm Flutter](#9-kế-hoạch-cho-nhóm-flutter)
10. [Bắt đầu làm việc: cài đặt, tài khoản demo, quy ước](#10-bắt-đầu-làm-việc)
11. [Thuật ngữ](#11-thuật-ngữ)
12. [Câu hỏi còn mở](#12-câu-hỏi-còn-mở)

---

## 0. Đọc trong 5 phút

- **PawHome** nối bốn nhóm người quanh một con vật gặp nạn: **người báo ca → người cứu → trung tâm cứu hộ → gia đình nhận nuôi**, và theo dõi tiếp cả sau khi bé về nhà mới.
- Có **3 kho mã**:

  | Kho | Công nghệ | Ai dùng | Tình trạng |
  |---|---|---|---|
  | `pet-rescue-api` (BE) | Spring Boot 3.5, Java 21, PostgreSQL+PostGIS, MongoDB, Redis, RabbitMQ | Mọi client | **Gần đủ**: 189 endpoint, 482 test, mọi tính năng trong tài liệu này đều có API |
  | `paw-home-ui` (Web) | Next.js 16, React, TanStack Query, shadcn | Người dùng, trung tâm, admin | **Gần đủ**: phần lớn đã lên `dev`; 9 tính năng mới nằm ở nhánh `feat/fe-features` chưa push |
  | `paw-home-flutter` (App) | Flutter (Dart 3.12), go_router, dio | Người dùng | **Lỗi thời ~3 tuần**: làm tốt phần cơ bản (đăng nhập, bài đăng, thú, nhận nuôi, bản đồ, chat, thông báo) nhưng **thiếu khoảng nửa số tính năng người dùng** và có **1 lỗi chặn** khi nộp đơn nhận nuôi |

- **Việc gấp nhất cho Flutter** (chi tiết ở [§9](#9-kế-hoạch-cho-nhóm-flutter)):
  1. Sửa lỗi nộp đơn cho bé có cảnh báo (BE trả `422 MATCH_WARNING_NOT_ACKNOWLEDGED`).
  2. Hoàn thiện **chuỗi cứu hộ** trên app: nhận ca, cập nhật tiến độ, báo cứu xong, xác nhận/khiếu nại, "Ca của tôi".
  3. Thêm **lạc/tìm thấy**, **độ phù hợp khi nhận nuôi**, **hỏi thăm sau nhận nuôi**.
- **Hạn**: đầu tháng 1/2027, còn khoảng 4 tuần. Nhóm Flutter **làm đủ mọi giai đoạn**; BE demo chạy trên Render, có trigger giữ máy thức.

---

## 1. Bức tranh tổng thể

### 1.1 Bài toán

- Người dân gặp chó mèo bị thương, bị bỏ rơi nhưng **không biết báo cho ai**; tin đăng trên mạng xã hội trôi rất nhanh.
- Người muốn nhận nuôi **không biết mình có hợp với bé đó không**; nhận nuôi thất bại (trả lại, bỏ rơi) thường xảy ra trong những tuần đầu mà **không ai theo dõi**.
- Trung tâm cứu hộ quá tải, không có công cụ chung để nhận ca, quản lý thú và duyệt đơn.

### 1.2 Giải pháp: một chuỗi liền mạch

```text
 Báo ca ──► AI đọc ca ──► Hàng chờ / Người gần đó nhận ca ──► Cứu xong ──► Hồ sơ thú
                                                                              │
 Theo dõi sau nhận nuôi ◄── Nhận nuôi ◄── Độ phù hợp giải thích được ◄─────────┘
 (hỏi thăm, cảnh báo, hỗ trợ, thu hồi)
```

Song song có **lạc/tìm thấy** (ghép ca báo lạc với ca nhặt được), **cộng đồng** (bài đăng, AI đọc bài), **chat** và **thông báo**.

### 1.3 Ai dùng (vai trò)

Mỗi tài khoản có **một vai trò hệ thống**. Người thuộc trung tâm có thêm **vai trò trong trung tâm**, và vai trò này chỉ được kiểm ở các màn hình/route của trung tâm.

| Vai trò hệ thống | Vai trò trong trung tâm | Là ai | Làm gì chính |
|---|---|---|---|
| Khách (chưa đăng nhập) | — | Ai cũng được | Xem bản đồ ca, thú chờ nhận nuôi, bài đăng, trang trung tâm |
| `USER` | — | Người dân | Báo ca, đi cứu, báo lạc, nhận nuôi, đăng bài, chat, quản lý "Thú của tôi" |
| `MEMBER` | `OWNER` | Chủ trung tâm | Mọi việc của trung tâm, quản lý thành viên |
| `MEMBER` | `STAFF` | Nhân viên | Nhận ca cho trung tâm, quản lý thú, duyệt đơn, xử lý việc sau nhận nuôi |
| `MEMBER` | `VET` | Bác sĩ thú y | Hồ sơ y tế, đặc điểm thú |
| `ADMIN` | — | Vận hành nền tảng | Duyệt trung tâm, kiểm duyệt, xử lý khiếu nại, cấu hình AI, banner, thống kê |

### 1.4 Kiến trúc trong một hình

```text
 ┌──────────────┐   ┌──────────────┐
 │ Web (Next.js)│   │ App (Flutter)│
 └──────┬───────┘   └──────┬───────┘
        │ REST /api/v1 + WebSocket /chat-ws (JWT)
 ┌──────▼──────────────────▼──────────────────────────────┐
 │ pet-rescue-api (Spring Boot, Clean Architecture + CQRS)│
 │  Controller → Port → UseCase → DomainService → Adapter │
 └──┬──────────┬───────────┬──────────┬──────────┬────────┘
    │          │           │          │          │
 PostgreSQL  MongoDB     Redis    RabbitMQ   Cloudinary / AI (Claude, Gemini, OpenRouter)
 + PostGIS   (bài đăng,  (cache,  (sự kiện   (ảnh)        (đọc bài, đọc ca — tắt mặc định)
 (lõi)       chat)       khoá)    mạng XH)
```

- **PostgreSQL**: người dùng, trung tâm, thú, ca cứu hộ, đơn nhận nuôi, hỏi thăm… (Flyway, migration tới V37).
- **MongoDB**: bài đăng, bình luận, lượt thích, chat (hộp thư + túi tin nhắn), lần chạy AI.
- **Nguyên tắc AI**: AI **chỉ đề xuất** (phân loại, tóm tắt), người có thẩm quyền quyết định; AI không chấm điểm ghép đôi; chỉ gửi chữ, không gửi ảnh hay hồ sơ y tế.

---

## 2. Nhóm tính năng

Mười nhóm. Mỗi nhóm ghi: để làm gì, gồm những gì, ai dùng.

### F1. Tài khoản và phân quyền
- **Để làm gì:** ai cũng có thể tham gia nhanh; mỗi người chỉ thấy đúng việc của mình.
- **Gồm:** đăng ký, xác thực email, đăng nhập bằng email hoặc username, quên/đặt lại mật khẩu, làm mới phiên (refresh token xoay vòng), khoá đăng nhập sau 5 lần sai, hồ sơ cá nhân (tên hiển thị, ảnh, SĐT, khu vực), điểm uy tín.
- **Ai dùng:** mọi người.

### F2. Báo ca và điều phối cứu hộ
- **Để làm gì:** một con vật gặp nạn được người gần nhất nhìn thấy và có người đến giúp, người báo biết chuyện gì đang diễn ra.
- **Gồm:**
  - Báo ca: ảnh, ghim bản đồ hoặc "Dùng vị trí của tôi", loài, mức khẩn cấp, SĐT; tự quy về phường/tỉnh theo danh mục 34 tỉnh; tuỳ chọn đăng kèm bài lên cộng đồng.
  - Gợi ý **ca có thể trùng** khi đang báo; **mẹo sơ cứu**.
  - **Bản đồ** ca và trung tâm (gom cụm, lọc), danh sách đi theo khung nhìn.
  - **Nhận ca** (cá nhân giữ ca có hạn, gia hạn, trả ca; trung tâm nhận ca cho trung tâm), **cập nhật tiến độ** có ảnh.
  - **Báo cáo hoàn tất** có ảnh bằng chứng và kết quả (thả lại, tạm giữ, giao trạm, **giữ nuôi**); người báo **xác nhận** hoặc **khiếu nại**; admin xử lý khiếu nại; ca quá hạn được đẩy lên admin.
  - Trung tâm **tiếp nhận** bé thành hồ sơ thú (intake); người cứu **giữ nuôi** thành "Thú của tôi".
  - **Gắn cờ** ca (sai, đã có người lo, trùng); **AI đọc ca**: mức khẩn, có cần cứu không, tóm tắt tình trạng, thông tin còn thiếu.
- **Ai dùng:** người dùng (báo, đi cứu), trung tâm (hàng chờ, nhận ca), admin (khiếu nại, ca bị gắn cờ).

### F3. Thú lạc và tìm thấy
- **Để làm gì:** đưa thú lạc về với chủ.
- **Gồm:** báo **lạc** (thời điểm thấy lần cuối, dấu hiệu riêng; có thể báo thẳng từ "Thú của tôi"), báo **nhặt được** (bé đang ở đâu: ngoài đường/ở nhà/ở trạm), hệ thống **gợi ý ghép** theo loài, màu, dấu hiệu, khoảng cách, thời gian; chủ **xác nhận** (hai ca đóng là "đã đoàn tụ") hoặc **từ chối**; bé nhặt được cần cứu thì **chuyển thành ca cứu hộ**. Vị trí ca lạc/tìm thấy được làm mờ ~300 m với công chúng.
- **Ai dùng:** người dùng.

### F4. Hồ sơ thú và "Thú của tôi"
- **Để làm gì:** mỗi bé có một hồ sơ đi theo bé suốt đời: từ lúc được cứu, ở trạm, đến nhà mới.
- **Gồm:** thông tin, ảnh (ảnh chính), **hồ sơ y tế** (tiêm, điều trị), **lịch sử sở hữu**, **đặc điểm** dùng cho ghép đôi (thân người, trẻ em, sợ người lạ, năng lượng, ở nhà một mình, chi phí…), trạng thái (chờ nhận nuôi, đang chăm tạm, đã có chủ, đi lạc…), **công khai/riêng tư**, chuyển quyền sở hữu. "Thú của tôi": bé nhận nuôi, bé cứu rồi giữ, bé tự đăng ký.
- **Ai dùng:** người dùng (thú của mình), trung tâm (thú của trạm), bác sĩ (y tế).

### F5. Nhận nuôi và độ phù hợp
- **Để làm gì:** đúng bé về đúng nhà, giảm trả bé.
- **Gồm:**
  - **Hồ sơ người nhận nuôi** (điền một lần): chỗ ở và nội quy, trẻ em, dị ứng, thú đang nuôi, giờ vắng nhà, ngân sách, nhịp sống, kinh nghiệm, đồng ý cho trung tâm đọc.
  - **Độ phù hợp** với từng bé: mức (rất hợp → không hợp), độ tin cậy, lý do theo từng tiêu chí, **cảnh báo cứng** (dị ứng, nội quy, trẻ nhỏ…), việc cần chuẩn bị. Người nhận nuôi **không thấy điểm số**, trung tâm thấy.
  - **Nộp đơn** (kinh nghiệm, điều kiện sống, chữ ký); nếu có cảnh báo phải **xác nhận đã đọc**. Tối đa 2 đơn chờ duyệt cùng lúc.
  - Trung tâm **duyệt / từ chối** (đơn có cảnh báo xếp cuối), **hẹn đón**, **xác nhận đã đón**; người nộp **huỷ** khi còn chờ.
  - Điểm phù hợp được "đóng băng" lúc nộp; job nền chấm bù cho đơn nộp trước khi có hồ sơ/đặc điểm.
- **Ai dùng:** người dùng, trung tâm.

### F6. Sau nhận nuôi
- **Để làm gì:** phát hiện sớm khi bé hoặc gia đình gặp khó, giúp trước khi thành bỏ rơi.
- **Gồm:** **hỏi thăm** ở 4 mốc (ngày 2, tuần 2, tháng 3, tháng 6) qua link email hoặc trong app, 5 câu hỏi giống nhau mỗi mốc; câu trả lời đáng lo sinh **việc đỏ/vàng** cho trung tâm (nhận việc, ghi chú, đóng việc); người nhận nuôi **xin hỗ trợ** hoặc **báo không nuôi được nữa** (không bị trừ uy tín); **tắt/bật** hỏi thăm; trung tâm **thu hồi** bé (lý do + ảnh bằng chứng, trừ uy tín, có nhật ký); ghi **kết quả** cuối (trả lại, thu hồi, lạc, mất…); số liệu cho admin.
- **Ai dùng:** người nhận nuôi, trung tâm, admin.

### F7. Trung tâm cứu hộ
- **Để làm gì:** trạm cứu hộ, phòng khám có chỗ làm việc chung.
- **Gồm:** đăng ký trung tâm (ảnh, địa chỉ, liên hệ) → admin duyệt; quản lý thành viên và vai trò; **trang trung tâm** công khai (ảnh, con số: thú chờ nhà, đang chăm, đã có nhà, ca đã cứu) và phần nội bộ (việc đang chờ); **hàng chờ cứu hộ** theo tỉnh (ca khẩn lên đầu); dashboard của trung tâm.
- **Ai dùng:** trung tâm, admin, công chúng (trang công khai).

### F8. Cộng đồng
- **Để làm gì:** nơi kêu gọi giúp, khoe bé, chia sẻ kinh nghiệm.
- **Gồm:** bảng tin (cuộn vô hạn, lọc theo chủ đề/loài/tỉnh), bài đăng có ảnh và tag, gắn ca cứu hộ vào bài, thích, bình luận và trả lời; **AI đọc bài** (hiểu cả tiếng Việt không dấu, viết tắt như "q9", "ib") ra chủ đề, loài, nơi chốn, có cần cứu không → **tác giả xác nhận, sửa, bỏ qua hoặc nhờ đọc lại**; admin kiểm duyệt bài.
- **Ai dùng:** mọi người; admin kiểm duyệt.

### F9. Liên lạc
- **Để làm gì:** người cứu, người báo, trung tâm và người nhận nuôi nói chuyện trực tiếp.
- **Gồm:** **chat realtime** qua WebSocket (hộp thư, tin chưa đọc, "đang soạn tin", tải tin cũ, xoá tin), chat gắn ngữ cảnh (về một ca, một đơn), **bạn bè** (gửi, nhận, từ chối lời mời), **thông báo** trong app (số chưa đọc, đọc một/đọc hết, bấm mở đúng ca/đơn), **push** (BE có endpoint đăng ký token thiết bị).
- **Ai dùng:** mọi người dùng đã đăng nhập.

### F10. Quản trị
- **Để làm gì:** giữ nền tảng sạch và chạy ổn.
- **Gồm:** dashboard theo tháng (trung tâm, thú, ca, đơn), việc cần xử lý; duyệt trung tâm; khiếu nại báo cáo hoàn tất; **ca bị gắn cờ**; kiểm duyệt bài; người dùng (khoá/mở), vai trò, tag; **banner** trang chủ/nhận nuôi/cứu hộ; **cấu hình AI** (chọn model) và chỉ số AI; chỉ số matching, hỏi thăm, cứu hộ.
- **Ai dùng:** admin.

---

## 3. Use case

Ký hiệu cột trạng thái: ✅ có · 🟡 có một phần · ❌ chưa có · 🔶 có trên nhánh Web `feat/fe-features` (chưa push/merge) · — không định làm trên nền tảng đó.

### 3.1 Tài khoản (F1)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-01 | Đăng ký, xác thực email | Khách | ✅ | ✅ | ✅ |
| UC-02 | Đăng nhập, đăng xuất, tự làm mới phiên | Mọi người | ✅ | ✅ | ✅ |
| UC-03 | Quên và đặt lại mật khẩu | Mọi người | ✅ | ✅ | ✅ |
| UC-04 | Sửa hồ sơ cá nhân, ảnh đại diện, khu vực | Người dùng | ✅ | ✅ | ✅ |
| UC-05 | Xem điểm uy tín | Người dùng | ✅ | 🟡 | ✅ |

### 3.2 Cứu hộ (F2)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-10 | Xem bản đồ ca và trung tâm | Mọi người | ✅ | ✅ | ✅ |
| UC-11 | Báo ca (ảnh, vị trí, loài, mức khẩn, SĐT, đăng kèm bài) | Người dùng | ✅ | ✅ | 🟡 không gửi phường/tỉnh, không đăng kèm bài |
| UC-12 | Xem gợi ý ca trùng và mẹo sơ cứu khi báo | Người dùng | ✅ | ✅ | ❌ |
| UC-13 | Nhận ca, gia hạn, trả ca | Người dùng | ✅ | ✅ | ❌ |
| UC-14 | Đăng cập nhật tiến độ (có ảnh) | Người cứu, người báo, trung tâm | ✅ | ✅ | ❌ |
| UC-15 | Gửi báo cáo hoàn tất có ảnh bằng chứng | Người cứu | ✅ | ✅ | ❌ |
| UC-16 | Xác nhận hoặc khiếu nại báo cáo hoàn tất | Người báo | ✅ | ✅ | ❌ |
| UC-17 | Xem "Ca của tôi" (ca đã báo, ca đang giúp) | Người dùng | ✅ | ✅ | ❌ |
| UC-18 | Giữ nuôi bé đã cứu | Người cứu | ✅ | ✅ | ❌ |
| UC-19 | Gắn cờ ca (sai, đã xử lý, trùng), rút lại | Người dùng | ✅ | 🔶 | ❌ |
| UC-20 | Hàng chờ cứu hộ của trung tâm, nhận ca cho trung tâm | Trung tâm | ✅ | ✅ | — |
| UC-21 | Tiếp nhận bé thành hồ sơ thú | Trung tâm | ✅ | ✅ | — |
| UC-22 | Xem AI đọc ca (mức khẩn, tóm tắt, còn thiếu gì) | Trung tâm, admin | ✅ | 🔶 | — |
| UC-23 | Xử lý khiếu nại, ca quá hạn, ca bị gắn cờ | Admin | ✅ | ✅ / 🔶 (ca bị gắn cờ) | — |

### 3.3 Lạc và tìm thấy (F3)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-30 | Báo thú lạc (từ form báo ca hoặc từ "Thú của tôi") | Chủ thú | ✅ | 🔶 | ❌ |
| UC-31 | Báo nhặt được thú | Người nhặt | ✅ | 🔶 | ❌ |
| UC-32 | Xem gợi ý ghép, xác nhận "đúng bé nhà tôi" hoặc từ chối | Chủ thú | ✅ | 🔶 | ❌ |
| UC-33 | Chuyển ca nhặt được thành ca cứu hộ | Người nhặt, trung tâm | ✅ | 🔶 | ❌ |

### 3.4 Thú (F4)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-40 | Duyệt thú chờ nhận nuôi (tìm, lọc), xem chi tiết và hồ sơ y tế | Mọi người | ✅ | ✅ | ✅ |
| UC-41 | Thêm, sửa, xoá thú của mình; ảnh; hồ sơ y tế; đổi trạng thái | Người dùng | ✅ | 🔶 (thêm) | ✅ |
| UC-42 | Công khai / riêng tư hồ sơ thú | Người dùng | ✅ | 🔶 | ❌ |
| UC-43 | Quản lý thú của trung tâm, đặc điểm, y tế | Trung tâm | ✅ | ✅ | — |

### 3.5 Nhận nuôi (F5)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-50 | Điền hồ sơ người nhận nuôi | Người dùng | ✅ | 🔶 | ❌ |
| UC-51 | Xem độ phù hợp với một bé | Người dùng | ✅ | 🔶 | ❌ |
| UC-52 | Nộp đơn (có chữ ký), xác nhận đã đọc cảnh báo | Người dùng | ✅ | ✅ (🔶 phần cảnh báo) | 🟡 **lỗi 422 khi bé có cảnh báo** |
| UC-53 | Xem đơn của mình, huỷ đơn chờ duyệt | Người dùng | ✅ | ✅ | ✅ |
| UC-54 | Duyệt / từ chối đơn theo độ phù hợp, hẹn đón, xác nhận đã đón | Trung tâm | ✅ | ✅ | — |

### 3.6 Sau nhận nuôi (F6)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-60 | Trả lời hỏi thăm qua link email | Người nhận nuôi | ✅ | ✅ | — (link mở web) |
| UC-61 | Xem lịch hỏi thăm, trả lời ngay trong app, tắt/bật hỏi thăm | Người nhận nuôi | ✅ | 🔶 | ❌ |
| UC-62 | Xin hỗ trợ / báo không nuôi được nữa | Người nhận nuôi | ✅ | ✅ | ❌ |
| UC-63 | Xử lý việc đỏ/vàng, ghi kết quả | Trung tâm | ✅ | ✅ | — |
| UC-64 | Thu hồi bé (lý do + ảnh) | Trung tâm | ✅ | 🔶 | — |
| UC-65 | Xem số liệu hỏi thăm | Admin | ✅ | 🔶 | — |

### 3.7 Trung tâm (F7)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-70 | Đăng ký trung tâm | Người dùng | ✅ | ✅ | ❌ |
| UC-71 | Duyệt trung tâm | Admin | ✅ | ✅ | — |
| UC-72 | Quản lý thành viên | Chủ trung tâm | ✅ | ✅ | — |
| UC-73 | Xem trang trung tâm công khai | Mọi người | ✅ | ✅ | ❌ |

### 3.8 Cộng đồng (F8)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-80 | Xem bảng tin, lọc | Mọi người | ✅ | ✅ | ✅ |
| UC-81 | Đăng, sửa, xoá bài có ảnh và tag | Người dùng | ✅ | ✅ | ✅ |
| UC-82 | Thích, bình luận, trả lời | Người dùng | ✅ | ✅ | ✅ |
| UC-83 | Xác nhận / sửa / bỏ qua / đọc lại nhãn AI của bài mình | Tác giả | ✅ | 🔶 | ❌ |
| UC-84 | Kiểm duyệt bài | Admin | ✅ | ✅ | — |

### 3.9 Liên lạc (F9)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-90 | Chat realtime, hộp thư, tin chưa đọc | Người dùng | ✅ | 🔶 | ✅ |
| UC-91 | Nhắn từ ca, từ đơn, từ bài, từ trang thú | Người dùng | ✅ | 🔶 (ca, đơn) | ✅ (bài, thú) |
| UC-92 | Bạn bè: lời mời, đồng ý, từ chối | Người dùng | ✅ | 🔶 | ❌ |
| UC-93 | Thông báo trong app | Người dùng | ✅ | ✅ | 🟡 chỉ mở được ca/đơn |
| UC-94 | Push notification lên điện thoại | Người dùng | 🟡 có endpoint đăng ký token | — | ❌ |

### 3.10 Quản trị (F10)

| Mã | Use case | Tác nhân | BE | Web | App |
|---|---|---|---|---|---|
| UC-100 | Dashboard, việc cần xử lý | Admin, trung tâm | ✅ | ✅ | — |
| UC-101 | Người dùng, vai trò, tag | Admin | ✅ | ✅ | — |
| UC-102 | Banner | Admin | ✅ | ✅ | ❌ (không hiển thị) |
| UC-103 | Cấu hình và chỉ số AI | Admin | ✅ | ✅ | — |

---

## 4. Luồng người dùng

Sáu luồng chính. Mỗi bước ghi **ai làm** và **trạng thái dữ liệu** để dễ đối chiếu với API.

### W1. Một ca cứu hộ từ lúc báo tới lúc xong

```text
Người báo            Hệ thống                  Người cứu / Trung tâm            Admin
─────────            ────────                  ─────────────────────            ─────
1 Báo ca ─────────► 2 AI đọc ca (nếu bật),
                       hiện trên bản đồ,
                       vào hàng chờ trung tâm
                       [REPORTED]
                                               3 Nhận ca ──────────────────────►
                     ◄─ thông báo "có người nhận" [IN_PROGRESS]
                                               4 Đăng tiến độ (ảnh, ghi chú)
                                               5 Gửi báo cáo hoàn tất (ảnh,
                                                 kết quả) [completion PENDING]
6 Xác nhận ─────────► [RESCUED → CLOSED]
  hoặc Khiếu nại ───► [completion DISPUTED] ──────────────────────────────► 7 Chấp nhận / bác
                                               8 Nếu "giao trạm": trung tâm
                                                 tiếp nhận → hồ sơ thú
                                                 Nếu "giữ nuôi": vào "Thú của tôi"
```

- **Trạng thái ca:** `REPORTED → IN_PROGRESS → RESCUED → CLOSED` (admin có thể đổi tay).
- **Trạng thái báo cáo hoàn tất:** `PENDING → APPROVED | REJECTED | DISPUTED`.
- Người khác thấy ca không đúng → **gắn cờ**; nhiều cờ → vào "Ca bị gắn cờ" của admin.

### W2. Thú lạc về với chủ

1. Chủ mở "Thú của tôi" → **Báo bé đi lạc** (vị trí, lúc thấy lần cuối, dấu hiệu). Bé chuyển `LOST`, có một ca `LOST`.
2. Người khác nhặt được một bé → báo ca `FOUND` (bé đang ở đâu).
3. Hệ thống so hai ca, tạo **gợi ý ghép** (điểm 0–100 và lý do), báo chủ.
4. Chủ mở ca → **Đúng bé nhà tôi** → hai ca đóng "đã đoàn tụ", bé trở về trạng thái cũ. Hoặc **Không phải**.
5. Bé nhặt được bị thương → **Chuyển thành ca cứu hộ** → đi tiếp luồng W1.

### W3. Nhận nuôi và theo dõi sau nhận nuôi

```text
Người nhận nuôi                               Trung tâm
───────────────                               ─────────
1 Điền hồ sơ người nhận nuôi (một lần)
2 Xem bé → thấy "Độ phù hợp" + cần chuẩn bị gì
3 Nộp đơn (xác nhận cảnh báo nếu có)  ──────► [PENDING]
                                              4 Xem đơn kèm điểm, lý do, cảnh báo
                                                → Duyệt (hẹn đón) [APPROVED] / Từ chối [REJECTED]
5 Đến đón bé ─────────────────────────────── 6 Xác nhận đã đón [COMPLETED]
                                                → lên lịch hỏi thăm 4 mốc
7 Trả lời hỏi thăm (email hoặc trong app)
   → câu trả lời đáng lo ───────────────────► 8 Việc đỏ/vàng: nhận việc, gọi tư vấn, đóng việc
9 (Nếu cần) Xin hỗ trợ / Không nuôi được nữa ► 10 Ghi kết quả, hoặc thu hồi khi bé không an toàn
```

- **Trạng thái đơn:** `PENDING → APPROVED → COMPLETED`, hoặc `REJECTED` / `CANCELED`. Duyệt một đơn thì các đơn khác cho cùng bé tự huỷ.
- **Mốc hỏi thăm:** `SCHEDULED → SENT → RESPONDED` (hoặc `EXPIRED`, `CANCELLED` khi tắt/kết thúc).

### W4. Trung tâm vận hành một ngày

1. Người dùng **đăng ký trung tâm** → admin **duyệt** → người đó thành `MEMBER/OWNER`, mời nhân viên.
2. Sáng: mở **Hàng chờ cứu hộ** trong tỉnh → nhận ca khẩn cho trung tâm.
3. Bé về trạm → **tiếp nhận** thành hồ sơ thú → ghi y tế, **đặc điểm**.
4. Bé khoẻ → trạng thái "chờ nhận nuôi" → hiện ở trang nhận nuôi.
5. Duyệt đơn theo độ phù hợp → hẹn đón → xác nhận đã đón.
6. Xử lý **Việc sau nhận nuôi** (đỏ trước).

### W5. Bài đăng và AI đọc bài

1. Người dùng đăng bài (có thể viết không dấu, viết tắt).
2. Nếu AI bật: worker đọc bài → gợi ý chủ đề, loài, nơi chốn, có cần cứu không.
3. Tác giả mở bài → **Đúng rồi** / **Sửa lại** / **Sai hết** / **Nhờ AI đọc lại**. Nhãn đã xác nhận dùng cho bộ lọc bảng tin.
4. Admin xem tỉ lệ AI đoán đúng theo model ở "Cấu hình AI".

### W6. Admin trong một ngày

Dashboard → **Việc cần xử lý** (trung tâm chờ duyệt, báo cáo bị khiếu nại/quá hạn) → **Ca bị gắn cờ** → kiểm duyệt bài → xem số liệu hỏi thăm, matching → đổi banner theo chiến dịch.

---

## 5. Audit: Backend

**Kho:** `pet-rescue-api` (upstream `DuyLe1612/pet-rescue-api`, fork `duyngulam/pet-rescue-api`).

### 5.1 Con số

| Hạng mục | Hiện trạng |
|---|---|
| Endpoint REST | **189** (25 controller), Swagger tại `/swagger-ui.html` |
| Realtime | WebSocket `/chat-ws?token=…`: `message`, `ack`, `read`, `typing`, `presence`, `conversation_update`, `notification` |
| Migration | Flyway tới **V37** |
| Test | **482** test, đều qua; test tích hợp chạy PostGIS và Mongo thật qua Testcontainers (cần Docker) |
| Job nền | AI đọc bài, AI đọc ca, chấm bù độ phù hợp, gửi/nhắc/hết hạn hỏi thăm, ca quá hạn, giữ ca hết hạn |
| Dữ liệu demo | `scripts/demo-data`: 47 tài khoản, 8 trung tâm, 62 thú, 83 ca, 37 đơn, chat, kịch bản cho 3 tài khoản demo |

### 5.2 Đã có (theo nhóm)

F1–F10 đều có API đầy đủ (xem cột BE ở [§3](#3-use-case)). Phần mới nhất (tháng 11/2026):
- AI đọc bài v2 hiểu nhiều kiểu gõ tiếng Việt; quy nơi chốn về danh mục 34 tỉnh ("q9" → "Quận 9 (cũ)", TP.HCM).
- Trang tổng quan trung tâm (`/organizations/{id}/overview`).
- Vai trò hệ thống đi theo tư cách thành viên trung tâm.
- Job chấm bù độ phù hợp; seed demo phủ mọi tính năng.

### 5.3 Tình trạng nhánh

- Mọi PR đã merge (`#21–#32`).
- **Còn 1 commit chưa push:** `04deea3` trên `feat/post-location-and-centre-detail` (sửa mã "thông tin còn thiếu" trong seed AI đọc ca).

### 5.4 Rủi ro và việc nên làm

| Mức | Vấn đề | Gợi ý |
|---|---|---|
| Cao | Staging Render free **ngủ sau 15 phút**, lần gọi đầu mất 30–60 giây (app Flutter để timeout 60 s vì vậy) | **Đã chốt:** demo dùng Render, có trigger gọi trước để giữ máy thức. Người demo kiểm tra trigger đã chạy trước giờ bảo vệ |
| Cao | AI **tắt mặc định** (`AI_POST_ANALYSIS_ENABLED=false`); nếu bật cần khoá API và hạn mức | Chốt model và khoá trước demo; dữ liệu demo đã có sẵn kết quả AI nên demo vẫn xem được khi tắt |
| Vừa | Push notification: BE nhận token (`/users/me/push-token`) nhưng chưa có client nào đăng ký | Nếu muốn push trên app: thêm Firebase vào Flutter, kiểm tra phía gửi trong BE |
| Vừa | Bảo mật đã nêu trong SRS cũ (thời hạn access token ở profile production, lộ email/SĐT ở `GET /users/{id}`) | Kiểm lại trước demo |
| Thấp | Ca báo từ app không có tên phường/tỉnh (app không gửi) | BE vẫn đưa vào hàng chờ mọi tỉnh; nên để app gửi (xem §9) |

---

## 6. Audit: Web (`paw-home-ui`)

**Kho:** `Nartt11/paw-home-ui`, nhánh tích hợp `dev` (phát hành lên `main`).
**Công nghệ:** Next.js 16 (Turbopack), React, TanStack Query, react-hook-form + zod, shadcn/Radix, MapLibre (react-map-gl).

### 6.1 Có gì

- **Trang công khai:** trang chủ (số liệu thật, banner), bản đồ cứu hộ, nhận nuôi + chi tiết bé, cộng đồng, trang trung tâm, ủng hộ (đánh dấu là bản mẫu).
- **Trang người dùng:** hồ sơ của tôi (thông tin, đơn nhận nuôi, trung tâm), thú của tôi, ca của tôi, trả lời hỏi thăm qua link.
- **Khu quản trị (`/dashboard`…):** tổng quan, thú, thành viên, trung tâm, người dùng, vai trò, bài đăng, tag, cấu hình AI, banner, quản lý cứu trợ (bản đồ + báo cáo hoàn tất), hàng chờ cứu hộ, nhận nuôi (một danh sách theo tab, nhật ký thu hồi), việc sau nhận nuôi.
- Quy tắc giao diện chung: bấm dòng mở chi tiết; chỉ trang hàng chờ có nút chính trên dòng; thao tác phá huỷ nằm trong ⋮ và luôn hỏi lại; bảng màu trạng thái thống nhất.

### 6.2 Nhánh `feat/fe-features` (10 commit, **chưa push**)

Đã làm và thử trên trình duyệt với dữ liệu demo:

| Issue | Nội dung |
|---|---|
| #32 | Hồ sơ người nhận nuôi, độ phù hợp trên trang bé, xác nhận cảnh báo khi nộp đơn (sửa lỗi 422) |
| #30 | Báo lạc / nhặt được, gợi ý ghép, chuyển thành ca cứu hộ |
| #35 | Thêm thú của mình, công khai/riêng tư, báo lạc từ thẻ thú |
| #36 | Tác giả xác nhận / sửa / bỏ qua / đọc lại nhãn AI |
| #31 | Gắn cờ ca, trang "Ca bị gắn cờ", panel AI đọc ca |
| #33 | Trả lời hỏi thăm trong app, tắt/bật, số liệu cho admin |
| #34 | Thu hồi bé (lý do + ảnh) |
| #37 | `/tin-nhan`: chat realtime, bạn bè, nút tin nhắn trên header |
| #26 | Giao diện điện thoại: bản đồ, nhận nuôi, hộp thư |

### 6.3 Còn lại

- **Push nhánh `feat/fe-features` và mở PR vào `dev`.**
- 18 issue đang mở trên GitHub, phần lớn (#20–#37) **đã xong nhưng chưa đóng** (PR vào `dev` không tự đóng issue).
- Lỗi cũ chưa sửa: cảnh báo hydration ở `/ho-so-cua-toi`; vài lỗi lint có từ trước (ví dụ `any` trong `services/rescue-case/rescue-case.ts`, `setState` trong effect ở trang nhận nuôi).
- Chưa có: gửi lời mời kết bạn từ trang người khác (chỉ nhận/đồng ý), push trên web.

---

## 7. Audit: Flutter (`paw-home-flutter`)

**Kho:** `Nartt11/paw-home-flutter`, nhánh `main`. **Commit cuối: 12/11/2026** (gộp `feat/realtime`), tức **chậm khoảng 3 tuần** so với BE và Web.
**Công nghệ:** Dart `^3.12`, Material 3, `go_router` (5 tab), `dio` (tự gắn token, refresh khi 401), `flutter_secure_storage`, `image_picker`, `flutter_map` (OpenStreetMap), `geolocator`, `url_launcher`, `web_socket_channel`. State bằng `ChangeNotifier`, không dùng thư viện state/DI.
**Cấu trúc:** 121 file Dart theo feature (`auth, posts, pets, adoptions, rescue, chat, notifications, profile`), mỗi feature có `data / domain / presentation`; có thư mục `test/` và tài liệu `docs/API_DOCUMENTATION.md`, `docs/screens_spec.md`.

> Lưu ý: máy hiện tại **chưa cài Flutter SDK**, nên audit này dựa trên **đọc mã nguồn và đối chiếu API**, chưa chạy app.

### 7.1 Đã có và còn dùng được

| Phần | Tình trạng | Ghi chú |
|---|---|---|
| Đăng nhập, đăng ký, xác thực email, quên mật khẩu, onboarding | ✅ | Khớp BE |
| Bài đăng: feed vô hạn, thích, bình luận/trả lời, đăng/sửa/xoá (≤10 ảnh, tag) | ✅ | Khớp BE |
| Thú: khám phá, chi tiết, hồ sơ y tế; thú của tôi (thêm/sửa/xoá, ảnh, y tế, đổi trạng thái) | ✅ | Khớp BE |
| Nhận nuôi: nộp đơn có **chữ ký tay**, đơn của tôi, huỷ đơn | 🟡 | Xem lỗi 7.2 #1 |
| Bản đồ ca (lọc, vị trí tôi), chi tiết ca (gọi, chỉ đường), báo ca SOS | 🟡 | Thiếu toàn bộ phần "đi cứu" |
| Chat realtime (danh sách, tin đến ngay, đang nhập, tin cũ, xoá), tìm người dùng, nhắn từ bài/thú | ✅ | Cùng giao thức `/chat-ws` với Web |
| Thông báo: chuông, số chưa đọc, đọc một/đọc hết | 🟡 | Chỉ mở được thông báo ca/đơn |
| Hồ sơ, điểm uy tín, sửa hồ sơ, ảnh đại diện | ✅ | Dùng `PUT /users/me/profile` (đúng) |

**Đối chiếu API:** tất cả **khoảng 50 đường dẫn API** app đang gọi **vẫn còn** trong BE, không có endpoint nào bị đổi tên hay xoá. Một số chỗ đã được BE "đỡ" giúp: app gửi loài là "Chó"/"Mèo", BE tự chuẩn hoá thành "Dog"/"Cat".

### 7.2 Lỗi và lệch hợp đồng (cần sửa trước)

| # | Mức | Vấn đề | Cách sửa |
|---|---|---|---|
| 1 | **Chặn** | Nộp đơn cho bé có **cảnh báo phù hợp** (dị ứng, nội quy…) → BE trả `422 MATCH_WARNING_NOT_ACKNOWLEDGED`. App không gửi `acknowledgedWarnings` và không hiện cảnh báo | Trước khi nộp gọi `GET /pets/{id}/match`; có `warnings` thì hiện danh sách + ô "Tôi đã đọc"; gửi `acknowledgedWarnings: true`. Xử lý cả `422 ADOPTER_PROFILE_REQUIRED` |
| 2 | Vừa | Báo ca không gửi `provinceCode/provinceName/wardCode/wardName`, `locationText`, `caseType`, `shareAsPost` | Lấy phường/tỉnh từ toạ độ (Web dùng reverse geocode qua `/locations`), thêm lựa chọn loại ca (§9 Giai đoạn 2) |
| 3 | Vừa | Thông báo kiểu mới (`RESCUE_MATCH_SUGGESTED`, `RESCUE_COMPLETION_*`, `FOLLOWUP_*`, `ADOPTION_RECLAIMED`…) hiện chữ nhưng **không bấm mở được** | Thêm điều hướng theo `type` và `data` (caseId, applicationId, followupId) |
| 4 | Thấp | Ca lạc/tìm thấy trên bản đồ hiển thị như ca cứu hộ thường | Đọc `caseType`, đổi biểu tượng/nhãn |
| 5 | Thấp | `baseUrl` mặc định trỏ Render free (ngủ) | Giữ, nhưng ghi rõ cách trỏ về BE local trong README |

### 7.3 Thiếu so với BE/Web (lỗi thời tới đâu)

Tính theo **use case dành cho người dùng phổ thông** (bỏ phần trung tâm/admin vốn để trên web):

- Có tổng cộng ~30 use case người dùng. App **làm được ~14**, **làm một phần ~4**, **thiếu ~12**.
- Phần thiếu tập trung ở đúng **ba chuỗi giá trị chính** của đề tài:
  1. **Đi cứu** (UC-12 → UC-18): nhận ca, tiến độ, báo cứu xong, xác nhận/khiếu nại, ca của tôi, giữ nuôi.
  2. **Lạc/tìm thấy** (UC-30 → UC-33).
  3. **Nhận nuôi thông minh và sau nhận nuôi** (UC-50, UC-51, UC-61, UC-62): hồ sơ người nhận nuôi, độ phù hợp, hỏi thăm, xin hỗ trợ.
- Thiếu nhỏ hơn: gắn cờ ca, công khai/riêng tư thú, xác nhận nhãn AI, bạn bè, trang trung tâm, banner, push.

**Kết luận:** nền móng app tốt (kiến trúc gọn, realtime, refresh token, phân trang dùng lại được), chỉ **thiếu tính năng chứ không phải viết lại**. Phần lớn việc là **thêm màn hình gọi API đã có**, Web đã có sẵn để tham khảo cách làm và câu chữ.

---

## 8. Bảng phủ tính năng

| Nhóm | BE | Web (`dev`) | Web (`feat/fe-features`) | Flutter |
|---|---|---|---|---|
| F1 Tài khoản | ✅ | ✅ | ✅ | ✅ |
| F2 Báo ca, điều phối | ✅ | ✅ | ✅ + gắn cờ, AI đọc ca | 🟡 xem + báo |
| F3 Lạc/tìm thấy | ✅ | ❌ | ✅ | ❌ |
| F4 Hồ sơ thú | ✅ | ✅ | ✅ + công khai/riêng tư, báo lạc | ✅ (thiếu công khai/riêng tư) |
| F5 Nhận nuôi, độ phù hợp | ✅ | 🟡 (lỗi 422) | ✅ | 🟡 (lỗi 422, không có độ phù hợp) |
| F6 Sau nhận nuôi | ✅ | 🟡 | ✅ | ❌ |
| F7 Trung tâm | ✅ | ✅ | ✅ | ❌ (không cần quản trị; nên có trang công khai) |
| F8 Cộng đồng | ✅ | ✅ | ✅ + xác nhận AI | ✅ (thiếu xác nhận AI) |
| F9 Liên lạc | ✅ | ✅ thông báo, ❌ chat | ✅ chat, bạn bè | ✅ chat, 🟡 thông báo, ❌ bạn bè, push |
| F10 Quản trị | ✅ | ✅ | ✅ + ca bị gắn cờ, số liệu hỏi thăm | — |

---

## 9. Kế hoạch cho nhóm Flutter

### 9.1 Nguyên tắc

- **App dành cho người dùng phổ thông.** Không làm màn hình quản trị trung tâm/admin trên app; những việc đó để web.
- **Ưu tiên theo chuỗi giá trị đề tài**, không theo độ dễ: cứu hộ → lạc/tìm thấy → nhận nuôi và theo dõi.
- **Bám Web làm mẫu:** Web đã có đủ màn hình, câu chữ tiếng Việt, cách xử lý lỗi. Trước mỗi tính năng, mở file tương ứng trên Web (ghi ở từng mục) để copy luồng và câu chữ.
- **Dùng dữ liệu demo** (§10) để kiểm từng màn: tài khoản `demo.user1` đã có sẵn dữ liệu cho gần như mọi kịch bản.
- Mỗi tính năng: 1 nhánh `feat/...`, 1 PR, kèm ảnh chụp màn hình; viết test cho phần `data/` khi đổi hợp đồng API.

### 9.2 Lộ trình (02/12/2026 → đầu tháng 1/2027)

#### Giai đoạn 0 — Chạy được và sửa lỗi chặn (02–04/12, ~2 ngày)

| Việc | Endpoint | Xong khi |
|---|---|---|
| Cài Flutter SDK, chạy app với **BE local + dữ liệu demo** (§10), đăng nhập `demo.user1` | — | Thấy 3 cuộc chat, 5 thú, thông báo |
| **Sửa lỗi 422 nộp đơn**: lấy độ phù hợp, hiện cảnh báo, ô xác nhận, gửi `acknowledgedWarnings` | `GET /pets/{id}/match`, `POST /adoptions` | Nộp được đơn cho bé có cảnh báo; bé không cảnh báo nộp như cũ |
| Điều hướng mọi loại thông báo mới | `GET /notifications` | Bấm thông báo gợi ý ghép, hỏi thăm, báo cáo hoàn tất đều mở đúng màn |

Tham khảo Web: `app/(public)/nhan-nuoi/[petId]/page.tsx`, `components/matching/PetMatchCard.tsx`.

#### Giai đoạn 1 — Chuỗi đi cứu (05–13/12, ~6 ngày) — quan trọng nhất

| Màn / việc | Endpoint | Xong khi |
|---|---|---|
| **Nhận ca** từ chi tiết ca (xác nhận lưu ý an toàn), **gia hạn**, **trả ca** (lý do) | `POST /rescue-cases/{id}/claim`, `/claim/extend`, `/claim/release`, `GET /users/me/rescue-claims` | Người khác nhận ca → người báo nhận thông báo |
| **Tiến độ**: xem và đăng cập nhật có ảnh | `GET/POST /rescue-cases/{id}/updates` | Cập nhật hiện ngay trong chi tiết ca |
| **Báo cứu xong**: ảnh bằng chứng, kết quả (thả lại / tạm giữ / giao trạm / giữ nuôi), ghi chú | `POST /rescue-cases/{id}/complete` | Ca chuyển trạng thái, người báo được báo |
| **Xác nhận / khiếu nại** báo cáo (cho người báo) | `POST /rescue-cases/completions/{id}/confirm`, `/dispute` | Kịch bản `demo.user1` ca R-D0030 làm được |
| **Ca của tôi** (2 tab: đang giúp / đã báo) | `GET /users/me/rescue-cases`, `/users/me/rescue-claims` | Mở ca từ danh sách và từ thông báo |
| **Giữ nuôi** bé đã cứu | `POST /rescue-cases/{id}/keep-pet` | Bé xuất hiện ở Thú của tôi |
| Báo ca: gửi **phường/tỉnh**, **ca trùng** và **sơ cứu** khi báo, tuỳ chọn **đăng kèm bài** | `GET /locations/...`, `GET /rescue-cases/possible-duplicates`, `GET /rescue-cases/first-aid` | Ca báo từ app có địa chỉ chữ, hiện đúng tỉnh trong hàng chờ trung tâm |
| **Gắn cờ** ca (không phải người báo, không phải người xử lý) | `POST /rescue-cases/{id}/flags`, `DELETE .../flags/me` | Có "Bạn đã báo · Rút lại" |

Tham khảo Web: `components/rescue-case/RescueCaseViewDetail.tsx`, `RescueCaseCreate.tsx`, `CaseModeration.tsx`, `app/(public)/ca-cua-toi/page.tsx`.

#### Giai đoạn 2 — Lạc và tìm thấy (14–17/12, ~3 ngày)

| Màn / việc | Endpoint | Xong khi |
|---|---|---|
| Form báo ca có chọn **Bé cần cứu / Tôi lạc thú / Tôi nhặt được** (lạc: lúc thấy lần cuối; nhặt được: bé đang ở đâu; cả hai: dấu hiệu riêng) | `POST /rescue-cases` (`caseType`, `lastSeenAt`, `holdingStatus`, `distinctiveMarks`) | Ca hiện đúng loại trên bản đồ |
| **Báo lạc từ Thú của tôi** | `POST /pets/{id}/report-lost` | Thẻ thú có nhãn "Đang thất lạc" |
| **Gợi ý ghép** trong chi tiết ca: ảnh, điểm, khoảng cách, lý do; **Đúng bé nhà tôi** / **Không phải** | `GET /rescue-cases/{id}/matches`, `POST .../matches/{sid}/confirm`, `/reject` | Kịch bản Mực (R-D9002 ↔ R-D9003) đoàn tụ được |
| **Chuyển thành ca cứu hộ** cho ca nhặt được | `POST /rescue-cases/{id}/convert-to-rescue` | Ca hiện trong hàng chờ |
| Công khai / riêng tư thú | `PATCH /pets/{id}/visibility?visibility=` | Công tắc trên thẻ thú |

Tham khảo Web: `components/rescue-case/CaseMatchesPanel.tsx`, `components/pet/ReportLostDialog.tsx`, `app/(public)/thu-cua-toi/page.tsx`.

#### Giai đoạn 3 — Nhận nuôi thông minh và sau nhận nuôi (18–24/12, ~5 ngày)

| Màn / việc | Endpoint | Xong khi |
|---|---|---|
| **Hồ sơ người nhận nuôi** (form ngắn, gợi ý từ thú đang nuôi, đồng ý chia sẻ) | `GET/PUT /users/me/adopter-profile`, `GET .../suggestion` | Lưu được; mức phù hợp các bé đổi theo |
| **Độ phù hợp** trên trang bé (chưa đăng nhập / chưa có hồ sơ → lời mời) | `GET /pets/{id}/match` | Thấy mức, lý do, cần chuẩn bị; không lộ điểm số |
| **Lịch hỏi thăm** dưới đơn đã đón, **Trả lời ngay** (5 câu), **tắt/bật** | `GET /adoptions/{id}/followups`, `POST /followups/{id}/answers`, `PATCH /adoptions/{id}/followup-preference` | Kịch bản bé Lu tuần 2 trả lời được |
| **Tôi cần hỗ trợ** / **Không nuôi được nữa** | `POST /adoptions/{id}/support-request`, `/return-request` | Trung tâm thấy việc mới trên web |

Tham khảo Web: `components/matching/AdopterProfileForm.tsx`, `components/followup/FollowupQuestions.tsx` (câu hỏi giống hệt email), `components/adoption/MyAdoptions.tsx`.

#### Giai đoạn 4 — Hoàn thiện (25–30/12, ~4 ngày)

| Việc | Endpoint | Ghi chú |
|---|---|---|
| Xác nhận / sửa / bỏ qua nhãn AI cho bài của mình | `GET /posts/{id}/analysis`, `PATCH .../confirm`, `POST .../reject`, `/retry` | Nhỏ, demo đẹp |
| Bạn bè: danh sách, lời mời, đồng ý/từ chối, gửi lời mời từ hồ sơ người khác | `/friends`, `/friends/requests…` | |
| Trang trung tâm công khai (từ trang bé) | `GET /organizations/{id}`, `/overview` | |
| Banner trang chủ app | `GET /banners/active` | |
| Push qua Firebase (tuỳ chọn) | `POST /users/me/push-token` | Cần chốt có làm không (§12) |

#### Giai đoạn 5 — Đóng băng và tập demo (31/12 → đầu 1/2027)

- Không thêm tính năng; chỉ sửa lỗi.
- Chạy hết kịch bản trong `scripts/demo-data/README.md` trên điện thoại thật, quay video dự phòng.
- Build APK trỏ về BE trên Render (`API_BASE_URL` mặc định), ghi lại phiên bản; trước giờ demo kiểm tra trigger giữ BE thức đã chạy.

### 9.3 Phạm vi: làm đủ, không cắt

**Đã chốt (02/12):** nhóm Flutter **hoàn thiện toàn bộ Giai đoạn 0–4**, không dừng giữa chừng.

- Nếu một giai đoạn trễ, **không bỏ việc** mà dồn sang giai đoạn sau và rút ngắn thời gian đóng băng; báo sớm để chia lại người.
- Thứ tự làm vẫn giữ như trên, vì phần đầu là phần làm nên khác biệt của đề tài: **sửa lỗi 422 → chuỗi đi cứu → lạc/tìm thấy → độ phù hợp và hỏi thăm → phần hoàn thiện**.
- Push notification (Giai đoạn 4) vẫn chờ chốt ở [§12](#12-câu-hỏi-còn-mở); các việc khác của Giai đoạn 4 là bắt buộc.

### 9.4 Mẹo kỹ thuật cho nhóm Flutter

- Thêm endpoint vào `lib/src/core/network/api_endpoints.dart`; giữ mẫu `datasource → repository → controller → screen` như các feature hiện có.
- Lỗi BE trả `errorCode` (ví dụ `MATCH_WARNING_NOT_ACKNOWLEDGED`, `ADOPTER_PROFILE_REQUIRED`, `RESCUE_SAFETY_NOT_ACKNOWLEDGED`): bắt theo mã, không theo câu chữ.
- Ảnh: luôn `POST /media/upload/temp` lấy `mediaId`, rồi gửi `mediaIds`/`proofId`; BE tự chuyển ảnh khỏi thư mục tạm.
- Giờ giấc: BE trả `LocalDateTime` theo giờ Việt Nam, không có múi giờ; khi gửi `lastSeenAt` dùng dạng `yyyy-MM-ddTHH:mm:ss`.
- Thông báo realtime đã có trong WebSocket (`type: "notification"`), không cần gọi lại liên tục.

---

## 10. Bắt đầu làm việc

### 10.1 Chạy cả hệ thống trên máy

```bash
# 1. Backend
git clone https://github.com/DuyLe1612/pet-rescue-api.git && cd pet-rescue-api
cp .env.example .env            # điền JWT_SECRET tối thiểu
docker-compose up -d            # PostgreSQL+PostGIS, Redis, RabbitMQ, MongoDB
./gradlew bootRun               # http://localhost:8080, Swagger: /swagger-ui.html

# 2. Dữ liệu demo (chi tiết: scripts/demo-data/README.md)
psql "$DB_URL" -v ON_ERROR_STOP=1 -f scripts/demo-data/seed-postgres.sql
mongosh "$MONGO_URI" scripts/demo-data/seed-mongo.js

# 3. Web
git clone https://github.com/Nartt11/paw-home-ui.git && cd paw-home-ui && git switch dev
echo "NEXT_PUBLIC_API_URL=http://localhost:8080/api/v1" > .env
npm install && npm run dev      # http://localhost:3000

# 4. Flutter
git clone https://github.com/Nartt11/paw-home-flutter.git && cd paw-home-flutter
flutter pub get
flutter run --dart-define=API_BASE_URL=http://10.0.2.2:8080   # máy ảo Android trỏ về máy thật
```

### 10.2 Tài khoản demo

Mật khẩu chung: `Demo@12345`. Kịch bản từng bước nằm trong `scripts/demo-data/README.md`.

| Tài khoản | Vai trò | Dùng để thử |
|---|---|---|
| `demo.user1@petrescue.demo` | Người dùng | Xác nhận ca R-D0030, đi cứu R-D0049, 5 thú (Mực đang lạc, có gợi ý ghép), đơn xin bé Ki, hỏi thăm bé Lu, bài có AI chờ xác nhận, 3 cuộc chat |
| `demo.owner1@petrescue.demo` | Chủ Trạm Mái Ấm Sài Gòn | 5 đơn ở mọi mức phù hợp, đơn chờ đón, việc đỏ/vàng, nhật ký thu hồi, hàng chờ, ca trạm đang nhận |
| `demo.admin@petrescue.demo` | Admin | Trung tâm chờ duyệt, khiếu nại R-D0008, ca bị gắn cờ, AI, banner, số liệu |

### 10.3 Tài liệu nên đọc tiếp

| Tài liệu | Nội dung |
|---|---|
| `README.md` (BE) | Tổng quan kỹ thuật, ảnh chụp demo |
| `docs/architecture.md` | Lớp, CQRS, transaction, xác thực |
| `scripts/demo-data/README.md` | Kịch bản demo theo tài khoản |
| `docs/fe-be-status.md` | Việc FE còn mở (bản 11/2026) |
| Swagger `/swagger-ui.html` | Mọi endpoint, request, response |
| `paw-home-flutter/docs/screens_spec.md` | Đặc tả màn hình app |

### 10.4 Quy ước

- Commit, PR, issue, bình luận GitHub **bằng tiếng Anh**; trao đổi nội bộ tiếng Việt được.
- Commit theo dạng `feat(scope): ...`, `fix(scope): ...`, `docs: ...`; một commit một việc.
- Tài liệu (`docs/`) đi trên nhánh `docs` của BE.
- BE: Controller chỉ gọi Port; `@Transactional` chỉ đặt ở domain service và query adapter (xem `docs/architecture.md`).
- Giao diện: bấm dòng mở chi tiết; thao tác phá huỷ để trong ⋮ và luôn hỏi lại; dùng câu chữ tiếng Việt có dấu, dễ hiểu.

---

## 11. Thuật ngữ

| Từ | Nghĩa |
|---|---|
| Ca (rescue case) | Một lần báo về một con vật: cần cứu (`RESCUE`), đi lạc (`LOST`) hay nhặt được (`FOUND`) |
| Nhận ca (claim) | Một người hoặc trung tâm nhận đi giúp ca; cá nhân giữ ca có hạn |
| Báo cáo hoàn tất (completion) | Người cứu báo đã xong, kèm ảnh và kết quả; chờ người báo xác nhận |
| Tiếp nhận (intake) | Trung tâm biến con vật được cứu thành hồ sơ thú của trạm |
| Gắn cờ (flag) | Người dùng nói ca sai, đã có người lo, hoặc trùng |
| AI đọc ca (triage) | AI ước mức khẩn và tóm tắt tình trạng của ca; chỉ được nâng mức, không hạ |
| Gợi ý ghép (match suggestion) | Cặp ca lạc ↔ nhặt được có thể là cùng một bé |
| Đặc điểm thú (traits) | Thông tin hành vi, chi phí, chăm sóc của bé dùng để ghép đôi |
| Hồ sơ người nhận nuôi (adopter profile) | Thông tin nhà, gia đình, thời gian, ngân sách của người muốn nhận nuôi |
| Độ phù hợp (match) | Mức hợp giữa người và bé, có lý do, cảnh báo, việc cần chuẩn bị |
| Hỏi thăm (follow-up) | Câu hỏi gửi ở ngày 2, tuần 2, tháng 3, tháng 6 sau khi đón bé |
| Việc sau nhận nuôi (alert) | Việc đỏ/vàng cho trung tâm khi câu trả lời đáng lo |
| Thu hồi (reclaim) | Trung tâm đón bé về khi bé không an toàn |

---

## 12. Câu hỏi còn mở

**Đã chốt (02/12):**

- **Phạm vi Flutter:** hoàn thiện toàn bộ Giai đoạn 0–4 (xem [§9.3](#93-phạm-vi-làm-đủ-không-cắt)).
- **BE khi demo:** chạy trên Render, có trigger gọi trước để giữ máy thức.

**Còn mở:**

1. **App có cần push thật không?** Nếu có: cần dự án Firebase và kiểm tra phía gửi của BE; nếu không, thông báo trong app + WebSocket là đủ cho demo.
2. **Bật AI khi demo?** Cần khoá API và model đã chốt; nếu không bật, dữ liệu demo vẫn có sẵn kết quả AI để trình bày.
3. **Merge Web `feat/fe-features` khi nào?** Nên merge trước khi nhóm Flutter bắt đầu Giai đoạn 1, để hai bên cùng tham khảo một bản.
4. **Nhóm Flutter có mấy người?** Lộ trình §9 tính cho 1–2 người làm song song; ít hơn thì cần thêm giờ mỗi ngày để kịp đủ phạm vi.
