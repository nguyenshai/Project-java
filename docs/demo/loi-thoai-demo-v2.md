# Dàn ý quay demo trực tiếp · ChatApp V2

**RushDL-13 · Thuyết trình tiếng Việt · Khoảng 6–7 phút cho luồng chính**

- **User, khoảng 4 phút** · Đăng nhập (F02) → Bạn bè và trạng thái (F06, F08) → Nhắn tin và tìm kiếm (F11) → Nhóm mã hóa (F12) → Gửi báo cáo (F10).
- **Admin, khoảng 2–3 phút** · Mở báo cáo vừa gửi (F16) → Quản lý người dùng (F13) → Lịch sử và đăng ký mới (F14, F17) → Nhóm chat (F15) → Hai biểu đồ (F18, F21).
- Các chức năng ghi **Quay thêm** có thao tác riêng để bạn chèn khi cần. Các đoạn **Nói** là câu gợi ý để vừa bấm vừa trình bày.

## Chuẩn bị và mở đầu

- Chạy máy chủ và hai ứng dụng theo [hướng dẫn release](../../release/README.txt). Dùng cơ sở dữ liệu demo riêng đã nạp dữ liệu mẫu.
- Chuẩn bị ba cửa sổ User. Để cửa sổ Maya ở màn hình đăng nhập, đăng nhập sẵn Noah (`noahp`) và để Ethan (`ethanp`) ngoại tuyến. Mở thêm một cửa sổ Admin. Tài khoản Maya là `mayachen`, tài khoản Admin là `admin`. Mật khẩu mẫu là `chatapp123`.
- Bắt đầu quay ở màn hình đăng nhập User. “Em xin chào thầy cô và các bạn. Em là Châu Vũ Trung, đại diện nhóm RushDL-13. Em sẽ demo phân hệ người dùng trước, sau đó chuyển sang phân hệ quản trị. Cả hai cùng kết nối tới một máy chủ dùng PostgreSQL.”

## Phân hệ User · Người dùng

### Tài khoản

#### F01 · Đăng ký tài khoản · Quay thêm

- **Thao tác** · Ở màn hình đăng nhập, mở **Create account**, nhập thông tin cho một tài khoản demo mới và gửi biểu mẫu. Cho thấy ứng dụng tự đăng nhập sau khi đăng ký thành công, rồi bấm **Sign Out** để về màn hình đăng nhập cho F02.
- **Nói** · “Người dùng có thể tạo tài khoản và vào ứng dụng ngay sau khi đăng ký.”

#### F02 · Đăng nhập

- **Thao tác** · Nhập `mayachen`, bấm **Sign in** và giữ màn hình **Chat** để thấy tên Maya ở thanh bên.
- **Nói** · “Em đăng nhập bằng tài khoản mẫu Maya. Ứng dụng mở danh sách các cuộc trò chuyện của tài khoản này.”

#### F03 · Chỉnh sửa hồ sơ · Quay thêm

- **Thao tác** · Mở **Account → Edit profile**, sửa địa chỉ của tài khoản demo, bấm **Save changes** và chỉ vào thông tin vừa cập nhật.
- **Nói** · “Người dùng có thể cập nhật thông tin cá nhân trong mục Account.”

#### F04 · Quên mật khẩu qua email · Quay thêm

- **Thao tác** · Khi SMTP đã được cấu hình, dùng một tài khoản demo có hộp thư bạn truy cập được. Mở **Forgot password?**, nhập email và bấm **Send new password**. Cho thấy email đến và che mật khẩu tạm khi quay.
- **Nói** · “Máy chủ tạo mật khẩu tạm và gửi đến email của tài khoản.”

#### F05 · Đổi mật khẩu · Quay thêm

- **Thao tác** · Với tài khoản tạo riêng cho đoạn quay này, vào **Account → Change password**, nhập mật khẩu hiện tại và mật khẩu mới, rồi cho thấy thông báo thành công.
- **Nói** · “Để đổi mật khẩu, người dùng xác nhận lại mật khẩu hiện tại.”

### Bạn bè

#### F06 · Danh sách và quản lý bạn bè

- **Thao tác** · Ở Maya, mở **Friend → Friends**, lọc theo `Noah` rồi xóa bộ lọc để thấy cả Noah **Online** và Ethan **Offline**. Chỉ vào **Chat**, **Unfriend** và **Block**. Nếu muốn thử gửi lời mời, dùng **Friend → Find people → Add friend** với một tài khoản demo chưa kết bạn.
- **Nói** · “Danh sách cho thấy ai đang trực tuyến và cho phép mở chat hoặc quản lý quan hệ bạn bè.”

#### F07 · Lời mời kết bạn · Quay thêm

- **Thao tác** · Mở **Friend → Requests** và chỉ vào hai danh sách **Received** và **Sent**. Chọn một lời mời đến để minh họa **Accept** hoặc **Decline**.
- **Nói** · “Maya có thể xem lời mời đã gửi và xử lý các lời mời nhận được.”

#### F08 · Bạn bè đang trực tuyến

- **Thao tác** · Mở **Friend → Online**, chỉ vào Noah và bấm **Chat** ở hàng Noah để sang đoạn nhắn tin. Nếu muốn cho thấy cách tạo nhóm từ đây, chọn người trong danh sách và chỉ vào **Create group**.
- **Nói** · “Tab Online giúp Maya tìm nhanh bạn đang mở ứng dụng.”

#### F09 · Tìm người dùng · Quay thêm

- **Thao tác** · Mở **Friend → Find people**, tìm `noahp` theo tên đăng nhập, rồi thử `Noah Patel` theo tên hiển thị. Chỉ vào **Chat** và **Create group** trên kết quả.
- **Nói** · “Có thể tìm theo tên hoặc tên đăng nhập. Người đã chặn Maya được ẩn khỏi kết quả.”

### Nhắn tin và nhóm

#### F11 · Nhắn tin, lịch sử và tìm kiếm

- **Trực tuyến** · Ở Maya, gửi Noah `Bạn sẵn sàng demo Java chưa?` và cho thấy **Delivered**. Đổi sang Noah, mở chat với Maya, trả lời `Mình chuẩn bị xong rồi!` rồi quay lại Maya để thấy phản hồi.
- **Ngoại tuyến** · Khi Ethan chưa đăng nhập, gửi `Mình gửi dàn ý trước giờ học nhé` và giữ trạng thái **Waiting** trên màn hình. Sau đó đăng nhập Ethan và mở chat với Maya để thấy tin đã đến.
- **Lịch sử và tìm kiếm** · Ở chat với Noah, mở **Search in chat**, nhập `demo Java` và chỉ vào kết quả được tô sáng. Có thể nhập cùng cụm vào **Search all messages** rồi mở kết quả để minh họa tìm trên nhiều cuộc trò chuyện.
- **Quay thêm** · Dùng một tin nhắn thử để minh họa **Delete for me** hoặc một cuộc chat thử để minh họa **Clear history**. Khi đã cấu hình AI, dùng **Suggest → Insert** hoặc **Improve → Replace draft** trong chat riêng.
- **Nói** · “Tin nhắn đến ngay khi Noah đang trực tuyến. Với Ethan đang ngoại tuyến, máy chủ lưu tin để Ethan xem khi đăng nhập. Em cũng có thể tìm lại tin cũ theo từ khóa.”

#### F12 · Tạo nhóm, quản lý thành viên và mã hóa

- **Tạo nhóm** · Ở Maya, mở **Group → Create group**, đặt tên `RushDL V2 Live`, thêm `noahp`, rồi bấm **Create group**. Chỉ vào thành viên và vai trò trên trang chi tiết.
- **Mã hóa và chat nhóm** · Bật **Encrypted group → Turn on**, bấm **Open chat** và gửi `Nhóm mình diễn tập lúc 2 giờ nhé`. Mở nhóm ở cửa sổ Noah để cho thấy nhãn **Encrypted** và đúng tin nhắn vừa gửi.
- **Quay thêm** · Trên nhóm demo, dùng **Rename**, **Add member** để thêm Ethan, **Make admin** cho Noah và **Remove** để bỏ Ethan khi nhóm còn đủ ba người. Dùng Maya để thao tác với quyền quản trị nhóm.
- **Nói** · “Maya tạo nhóm và bật mã hóa cho tin mới. Ứng dụng mã hóa trước khi gửi. Noah giải mã được vì là thành viên của nhóm.”

### Báo cáo tin nhắn

#### F10 · Gửi báo cáo spam

- **Thao tác** · Ở Noah, gửi Maya một tin riêng `Quảng cáo thử nghiệm RushDL`. Ở Maya, bấm vào tin vừa nhận → **Report spam** → chọn lý do → **Report**. Giữ thông báo **Report sent** trước khi đổi cửa sổ.
- **Nói** · “Maya chọn một tin nhắn để báo cáo. Bây giờ em chuyển sang Admin để mở đúng báo cáo vừa gửi.”

## Phân hệ Admin · Quản trị viên

Đăng nhập `admin` ở cửa sổ Admin. Với màn hình có bộ lọc thời gian, chọn năm ở **Period**. Các biểu đồ hiển thị từng tháng trong năm đó.

### Kiểm duyệt

#### F16 · Xem và xử lý báo cáo spam

- **Thao tác** · Mở **Spam Reports → Reports**, lọc theo `noahp` nếu cần, rồi mở báo cáo của Maya. Chỉ vào người gửi báo cáo, tài khoản bị báo cáo, lý do, nội dung `Quảng cáo thử nghiệm RushDL` và nút **Lock account**.
- **Nói** · “Đây là báo cáo Maya vừa gửi. Quản trị viên có đủ chi tiết để xem xét và có thể khóa tài khoản từ màn hình này.”

### Tài khoản và nhóm

#### F13 · Quản lý tài khoản người dùng

- **Thao tác** · Mở **Users**, lọc theo `maya`, thử sắp xếp bằng tiêu đề cột, rồi bấm vào hàng Maya. Mở **Login History** hoặc **Friends & Groups** để cho thấy dữ liệu theo tài khoản.
- **Quay thêm** · Dùng tài khoản tạo riêng để minh họa **Add user**, **Edit user**, **Update password**, khóa hoặc mở khóa, và xóa tài khoản.
- **Nói** · “Ở đây Admin có thể lọc danh sách, mở hồ sơ và xem lịch sử hoặc các quan hệ của từng người dùng.”

#### F14 · Lịch sử đăng nhập toàn hệ thống

- **Thao tác** · Mở **Account History → Sign-ins**. Chỉ vào thời gian đăng nhập, tên đăng nhập và họ tên. Nếu đang ghi trong đúng năm, tìm lượt đăng nhập Maya vừa tạo.
- **Nói** · “Màn hình này tổng hợp lượt đăng nhập của các tài khoản theo thời gian.”

#### F17 · Danh sách tài khoản đăng ký mới

- **Thao tác** · Trong **Account History**, chuyển sang **New Accounts**, chọn một năm có dữ liệu mẫu ở **Period**, rồi thử lọc theo tên hoặc sắp xếp theo ngày tạo.
- **Nói** · “Tab New Accounts cho biết những tài khoản được đăng ký trong năm đang chọn.”

#### F15 · Theo dõi nhóm chat

- **Thao tác** · Mở **Chat Groups**, tìm `RushDL V2 Live` và mở nhóm vừa tạo từ User. Chuyển giữa **Members** và **Group admins**.
- **Nói** · “Nhóm vừa tạo ở User đã xuất hiện ở đây. Admin xem được danh sách thành viên và quản trị viên của nhóm.”

### Thống kê

#### F18 · Biểu đồ đăng ký theo tháng

- **Thao tác** · Mở **Analytics → Overview**, chọn **Registrations** và chỉ vào trục tháng cùng số tài khoản đăng ký.
- **Nói** · “Biểu đồ này tổng hợp lượt đăng ký theo từng tháng trong năm.”

#### F21 · Biểu đồ người dùng hoạt động theo tháng

- **Thao tác** · Giữ cùng năm và đổi chỉ số sang **Active users**. Dừng một nhịp để biểu đồ cập nhật.
- **Nói** · “Mỗi tài khoản có mở ứng dụng được tính một lần trong tháng tương ứng.”

#### F19 · Thống kê số bạn · Quay thêm

- **Thao tác** · Mở **Analytics → Friend Counts**, chỉ vào hai cột số bạn trực tiếp và bạn của bạn. Nếu còn thời gian, thử bộ lọc số bạn trực tiếp.
- **Nói** · “Admin xem được số bạn trực tiếp và số bạn của bạn theo từng tài khoản.”

#### F20 · Thống kê hoạt động theo tài khoản · Quay thêm

- **Thao tác** · Mở **Analytics → Activity**, chọn năm ở **Period** và chỉ vào số lần mở ứng dụng, số người đã chat cùng và số nhóm đã chat.
- **Nói** · “Màn hình này cho thấy từng tài khoản đã sử dụng hệ thống như thế nào trong năm.”

## Kết thúc

Giữ màn hình **Analytics**. “Phần User vừa minh họa nhắn tin, nhóm mã hóa và báo cáo. Phần Admin cho thấy cách tiếp nhận báo cáo, quản lý tài khoản và xem thống kê từ cùng một hệ thống. Em cảm ơn thầy cô và các bạn đã theo dõi.”
