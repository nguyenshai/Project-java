# Dàn ý quay demo trực tiếp · ChatApp V2

**RushDL-13 · Khoảng 6–7 phút · Vừa thao tác vừa thuyết trình bằng tiếng Việt**

Mốc thời gian chỉ để chia nhịp. Mỗi phần có thao tác, kết quả cần giữ trên màn hình và ý chính để nói bằng lời của bạn.

## Chuẩn bị trước khi bấm quay

- Dùng cơ sở dữ liệu demo riêng đã nạp `script/create_database.sql` và `script/sample_data.sql`. Cấu hình và chạy các JAR theo [hướng dẫn release](../../release/README.txt). Chờ log `Server listening on port 5555` nếu bạn dùng cổng mặc định.
- Chuẩn bị ba cửa sổ User và một cửa sổ Admin. User 1 dành cho `mayachen`, User 2 đăng nhập sẵn `noahp`, User 3 để ở màn hình đăng nhập cho `ethanp`. Admin dùng `admin`. Các tài khoản mẫu dùng mật khẩu `chatapp123`.
- Đặt sẵn các cửa sổ cạnh nhau hoặc tập chuyển qua lại. Thu màn hình ứng dụng và mic cùng lúc. Giữ file cấu hình ngoài vùng quay.

## 00:00 | Giới thiệu và đăng nhập

- **Thao tác** · Bắt đầu ở màn hình đăng nhập User, đăng nhập bằng `mayachen`, rồi mở **Friend → Friends**.
- **Cho thấy** · Maya đăng nhập thành công. Trong danh sách bạn bè, Noah đang **Online** và Ethan đang **Offline**. Nếu còn thời gian, mở tab **Requests** để lướt qua lời mời đã nhận và đã gửi.
- **Nói** · “Em xin chào thầy cô và các bạn. Em là Châu Vũ Trung, đại diện nhóm RushDL-13. Đây là bản V2 của hệ thống chat, gồm ứng dụng người dùng và quản trị viên chạy qua cùng một máy chủ với PostgreSQL.”

## 00:45 | Nhắn tin trực tuyến và tìm kiếm

- **Thao tác** · Từ danh sách bạn của Maya, bấm **Chat** ở hàng Noah. Gửi `Bạn sẵn sàng demo Java chưa?`. Chuyển sang cửa sổ Noah, mở chat với Maya và trả lời `Mình chuẩn bị xong rồi!`. Quay về Maya, bấm **Search in chat**, nhập `demo Java` và chỉ vào kết quả được tô sáng. Nếu muốn trình bày tìm kiếm toàn bộ, nhập cùng cụm vào **Search all messages** rồi mở kết quả.
- **Cho thấy** · Maya thấy **Delivered**, Noah nhận tin trong cửa sổ của mình, và Maya thấy lời đáp xuất hiện. Giữ lại kết quả tìm kiếm vài giây.
- **Nói** · “Hai tài khoản đang mở ở hai cửa sổ. Tin nhắn đến ngay và cuộc trò chuyện cập nhật khi Noah trả lời. Khi cần xem lại, em tìm theo cụm từ rồi nhảy đến đúng đoạn chat.”

## 02:00 | Gửi tin khi người nhận ngoại tuyến

- **Thao tác** · Ở Maya, tắt ô tìm kiếm nếu đang mở, rồi mở chat với Ethan. Gửi `Mình gửi dàn ý trước giờ học nhé.`. Chờ thấy **Waiting**. Sau đó đăng nhập `ethanp` ở cửa sổ User 3 và mở chat với Maya.
- **Cho thấy** · Tin mới có trạng thái **Waiting** trước khi Ethan đăng nhập, rồi xuất hiện trong cuộc trò chuyện của Ethan.
- **Nói** · “Ethan đang ngoại tuyến nên tin nhắn ở trạng thái Waiting. Máy chủ giữ lại tin nhắn để Ethan đọc sau khi đăng nhập.”

## 02:45 | Tạo nhóm và bật mã hóa

- **Thao tác** · Ở Maya, vào **Group → Create group**. Đặt tên `RushDL V2 Live`, tìm `noahp`, bấm **Add**, rồi bấm **Create group**. Trên trang chi tiết, bật **Encrypted group → Turn on**. Bấm **Open chat** và gửi `Nhóm mình diễn tập lúc 2 giờ nhé.`. Chuyển sang Noah và mở nhóm mới trong **Chat**.
- **Cho thấy** · Nhóm có Maya và Noah. Cả hai cửa sổ thấy nhãn **Encrypted** và Noah đọc được đúng câu Maya vừa gửi.
- **Nói** · “Maya tạo nhóm và có quyền bật mã hóa cho tin nhắn mới. Ứng dụng mã hóa ở phía người gửi. Máy chủ lưu nội dung đã mã hóa và Noah giải mã được vì là thành viên.”

## 04:00 | Báo cáo spam từ User sang Admin

- **Thao tác** · Ở Noah, quay về chat riêng với Maya và gửi tin mẫu `Quảng cáo thử nghiệm RushDL.`. Ở Maya, bấm vào đúng tin nhận được → **Report spam** → chọn lý do → **Report**. Giữ thông báo **Report sent**, rồi chuyển sang cửa sổ Admin. Đăng nhập `admin`, mở **Spam Reports** và bấm vào báo cáo vừa gửi. Có thể lọc theo `noahp` nếu cần.
- **Cho thấy** · Phía Admin hiển thị Maya là người báo cáo, Noah là người bị báo cáo, cùng lý do và đúng nội dung tin mẫu. Chỉ vào **Lock account** để giới thiệu thao tác xử lý.
- **Nói** · “Maya gửi báo cáo từ ứng dụng người dùng. Sang ứng dụng quản trị, em mở đúng báo cáo vừa tạo để kiểm tra ai gửi, lý do và nội dung trước khi xử lý.”

## 05:15 | Quản trị tài khoản và thống kê

- **Thao tác** · Mở **Users** và thử lọc theo `maya`. Chuyển qua **Account History → Sign-ins** rồi **New Accounts**. Mở **Chat Groups** và tìm nhóm vừa tạo. Cuối cùng vào **Analytics**, xem biểu đồ **Registrations** rồi đổi sang **Active users**. Nếu còn thời gian, mở **Friend Counts** và **Activity**.
- **Cho thấy** · Bộ lọc trả về tài khoản Maya, nhóm mới có trong danh sách Admin, và biểu đồ thay đổi khi chọn chỉ số khác.
- **Nói** · “Quản trị viên có thể tìm tài khoản, xem lịch sử đăng nhập và theo dõi nhóm. Mục Analytics tổng hợp lượt đăng ký và số tài khoản hoạt động theo từng tháng trong năm được chọn.”

## 06:20 | Kết thúc

- **Thao tác** · Giữ màn hình **Analytics** trong khi kết thúc.
- **Nói** · “Phần demo vừa rồi đi từ nhắn tin, lập nhóm và báo cáo ở phía người dùng đến kiểm duyệt và thống kê ở phía quản trị. Em cảm ơn thầy cô và các bạn đã theo dõi.”

## Nếu muốn quay thêm

- **Gợi ý AI** · Nếu máy chủ đã cấu hình dịch vụ AI, dùng **Suggest** trong chat riêng trước phần nhóm mã hóa. Chờ kết quả rồi bấm **Insert** để đưa gợi ý vào ô soạn thảo.
- **Quên mật khẩu** · Nếu SMTP đã sẵn sàng, dùng một tài khoản thử riêng có hộp thư bạn truy cập được. Mở **Forgot password?**, yêu cầu gửi lại và cho thấy email đã đến. Che mật khẩu tạm trên màn hình.
