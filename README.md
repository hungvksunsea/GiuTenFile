# Giữ Tên File

App Android quản lý file, gửi file qua Zalo mà **giữ nguyên tên file gốc** (kể cả tên tiếng Việt có dấu).
Viết cho OPPO Find X10 / ColorOS, chạy được trên mọi máy Android 8.0 trở lên.

## Vì sao tên file bị đổi?

Khi chia sẻ, Android không gửi "file" mà chỉ gửi một **địa chỉ `content://`**. Zalo phải tự đoán tên file từ:

1. Cột `DISPLAY_NAME` do app gửi cung cấp;
2. Cột `_data` (đường dẫn thật);
3. Đoạn cuối của địa chỉ URI.

Nếu app gửi (ví dụ app Tệp của ColorOS hoặc kho media) dùng địa chỉ kiểu `.../file/1000012345`
hoặc trả thông tin không đầy đủ, Zalo sẽ lấy số ID hoặc một tên tự sinh làm tên file.

**Giữ Tên File** dùng cơ chế chia sẻ riêng, nên cả 3 nguồn trên đều trả đúng tên thật:

```
content://vn.khachung.giuten.namekeep/f/storage/emulated/0/Download/Hợp đồng thuê.pdf
```

## Tính năng

| Tính năng | Mô tả |
|---|---|
| Duyệt file | Xem Bộ nhớ trong, Download, Documents, DCIM, Thẻ nhớ; lọc theo tên; sắp xếp theo tên hoặc mới nhất |
| Gửi 1 chạm | Chạm vào file rồi chọn **Gửi qua Zalo**; app mở thẳng Zalo với đúng tên file |
| Gửi nhiều file | Giữ lâu để chọn nhiều file rồi bấm **Gửi Zalo** |
| Đổi tên khi gửi | Gửi file với tên mới, **file gốc không bị đổi** |
| Nhận từ app khác | Trong app Tệp của ColorOS: Chia sẻ → **"Giữ tên → Gửi Zalo"** → kiểm tra/sửa tên → gửi |
| Không cần quyền | Nút **Chọn file…** dùng bộ chọn file của hệ thống |
| Ảnh/video gửi dạng FILE | Giữ tên và không bị Zalo nén chất lượng (bật sẵn, tắt được trong Cài đặt) |
| Chế độ tương thích | Trả thêm đường dẫn thật cho Zalo, chỉ bật nếu vẫn sai tên |

## Cách build APK (miễn phí, không cần cài gì trên máy tính)

1. Tạo tài khoản tại github.com, rồi tạo **New repository** (để Private cũng được).
2. Bấm **uploading an existing file** và kéo **toàn bộ nội dung** thư mục này vào, kể cả thư mục `.github`.
   - Nếu trình duyệt bỏ qua thư mục ẩn `.github`: bấm **Add file → Create new file**, đặt tên
     `.github/workflows/build.yml` rồi dán nội dung file đó vào.
3. Bấm **Commit**. GitHub sẽ tự build trong khoảng 3–5 phút (theo dõi ở tab **Actions**).
4. Vào mục **Releases** ở cột phải, tải file **GiuTenFile.apk** về điện thoại rồi cài.
   - ColorOS sẽ hỏi quyền "Cài ứng dụng không rõ nguồn gốc": cho phép trình duyệt / app Tệp.

## Sử dụng lần đầu

1. Mở app → bấm **Cấp quyền truy cập tệp** → bật "Cho phép quản lý tất cả tệp".
2. ColorOS: nên vào Cài đặt → Pin → cho phép app chạy nền nếu gửi file lớn.
3. Gửi thử 1 file PDF có tên tiếng Việt sang "Cloud của tôi" trên Zalo để kiểm tra.

## Dịch Nhanh (module `dichnhanh/`)
App dịch chữ trên màn hình mọi app (chạm bong bóng **VI**) và thuyết minh tiếng Anh → tiếng Việt khi nghe ở app khác (nhấn giữ bong bóng). APK: `DichNhanh.apk` trong Releases. Android 10+.

## Két Riêng (module `ketrieng/`)
App cất ảnh, video và tệp quan trọng **tách hẳn khỏi Thư viện ảnh**. APK: `KetRieng.apk` trong Releases. Android 10+.

| Tính năng | Mô tả |
|---|---|
| Nơi lưu | Vùng nhớ riêng của app – Thư viện ảnh, app Tệp, máy tính cắm cáp đều không thấy |
| Mã hoá | AES-256-GCM, khoá chính được bọc bằng Android Keystore (chip bảo mật) |
| Khoá | Mã PIN 4–8 số (lưu dạng băm PBKDF2) + vân tay/khuôn mặt; tự khoá khi rời app; sai 5 lần phải chờ |
| Chống lộ | Chặn chụp/ghi màn hình, ẩn nội dung trong danh sách app gần đây |
| Cất vào két | Chụp ảnh/quay video thẳng vào két; chọn ảnh/tệp; hoặc Chia sẻ → "Két Riêng" từ app khác; tuỳ chọn xoá bản gốc |
| Xem | Ảnh (phóng to, vuốt), video, PDF, văn bản ngay trong app; tệp khác mở bằng app ngoài qua bản tạm |
| Quản lý | Thư mục, tìm theo tên, chọn nhiều → chia sẻ / xuất ra / chuyển thư mục / đổi tên / xoá |
| Sao lưu | Xuất toàn bộ ra 1 tệp `.ketbak` mã hoá bằng mật khẩu riêng; khôi phục trên máy mới |
