package com.example.datn.service;

import com.example.datn.config.PaymentConfig;
import com.example.datn.config.VnPayConfig;
import com.example.datn.entity.HoaDon;
import com.example.datn.repository.HoaDonRepository;
import com.example.datn.repository.GiamGiaRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.TreeMap;

@Slf4j
@Service
@RequiredArgsConstructor
public class VnPayService {
    private static final String DA_HUY = "Đã hủy";
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private final VnPayConfig cfg;
    private final PaymentConfig paymentCfg;
    private final HoaDonRepository hdRepo;
    private final DonHangKhachService donHangKhach;
    private final TonKhoDonHangService tonKho;
    private final GiamGiaRepository giamGia;

    /** Kết quả xử lý một lần VNPay gọi về (dùng chung cho IPN và trang kết quả). */
    public record KetQua(String rspCode, String rspMessage, String maHoaDon, long soTien,
                         boolean thanhCong, String thongBao, boolean daHuy, long conLaiGiay) {
        public KetQua(String rspCode, String rspMessage, String maHoaDon, long soTien,
                      boolean thanhCong, String thongBao) {
            this(rspCode, rspMessage, maHoaDon, soTien, thanhCong, thongBao, false, 0);
        }
    }

    // ---------------- Tạo đường dẫn thanh toán ----------------

    @Transactional(readOnly = true)
    public String taoUrlThanhToan(Integer idKh, String ma, String ipKhach) {
        if (!cfg.daCauHinh()) throw new RuntimeException("Cửa hàng chưa bật thanh toán VNPay");

        HoaDon h = hdRepo.findByMaHoaDonAndKhachHang_Id(ma, idKh)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy đơn hàng"));
        if (!ThanhToanService.VNPAY.equals(h.getPhuongThucThanhToan())) {
            throw new RuntimeException("Đơn hàng này không thanh toán bằng VNPay");
        }
        if (DA_HUY.equals(h.getTrangThai())) throw new RuntimeException("Đơn hàng đã bị hủy");
        if (!ThanhToanService.CHO_THANH_TOAN.equals(h.getTrangThaiThanhToan())) {
            throw new RuntimeException("Đơn hàng không ở trạng thái chờ thanh toán");
        }

        // Hạn thanh toán trên VNPay = hạn của đơn (cùng thời hạn với thanh toán QR)
        LocalDateTime han = h.getNgayTao().plusMinutes(paymentCfg.getExpireMinutes());
        long conLai = Duration.between(LocalDateTime.now(), han).getSeconds();
        if (conLai <= 0) throw new RuntimeException("Đơn hàng đã quá hạn thanh toán");

        long soTien = h.getTongTien().setScale(0, RoundingMode.HALF_UP).longValueExact();
        LocalDateTime bayGio = LocalDateTime.now(VN);

        Map<String, String> p = new TreeMap<>();
        p.put("vnp_Version", "2.1.0");
        p.put("vnp_Command", "pay");
        p.put("vnp_TmnCode", cfg.getTmnCode());
        p.put("vnp_Amount", String.valueOf(soTien * 100));          // VNPay yêu cầu nhân 100
        p.put("vnp_CurrCode", "VND");
        // Mỗi lần thanh toán một mã giao dịch riêng (VNPay không cho trùng), mã đơn nằm trước dấu "_"
        p.put("vnp_TxnRef", h.getMaHoaDon() + "_" + System.currentTimeMillis());
        p.put("vnp_OrderInfo", "Thanh toan don hang " + h.getMaHoaDon());
        p.put("vnp_OrderType", "other");
        p.put("vnp_Locale", "vn");
        p.put("vnp_ReturnUrl", cfg.getReturnUrl());
        p.put("vnp_IpAddr", ipKhach);
        p.put("vnp_CreateDate", bayGio.format(FMT));
        p.put("vnp_ExpireDate", bayGio.plusSeconds(conLai).format(FMT));

        String query = duLieuKy(p);
        return cfg.getPayUrl() + "?" + query + "&vnp_SecureHash=" + hmacSha512(cfg.getHashSecret(), query);
    }

    // ---------------- Xử lý kết quả VNPay trả về ----------------

    @Transactional
    public KetQua xuLyKetQua(Map<String, String> params) {
        if (!chuKyHopLe(params)) {
            return new KetQua("97", "Invalid signature", null, 0, false, "Chữ ký không hợp lệ");
        }
        if (!cfg.getTmnCode().equals(params.get("vnp_TmnCode"))) {
            return new KetQua("99", "Invalid merchant", null, 0, false, "Sai mã website");
        }

        String txnRef = params.getOrDefault("vnp_TxnRef", "");
        String ma = txnRef.contains("_") ? txnRef.substring(0, txnRef.indexOf('_')) : txnRef;
        // IPN, trình duyệt, xác nhận, hủy đơn và tác vụ hết hạn cùng khóa một hóa đơn.
        HoaDon h = hdRepo.findByMaForUpdate(ma).orElse(null);
        boolean vnpayThanhCong = "00".equals(params.get("vnp_ResponseCode"))
                && "00".equals(params.get("vnp_TransactionStatus"));
        if (h == null) {
            // Chữ ký hợp lệ mà không có đơn => đơn đã bị hệ thống xóa vì quá hạn thanh toán.
            if (vnpayThanhCong) {
                // Hiếm: tiền đã về nhưng đơn đã bị xóa. Cần đối soát và hoàn tiền thủ công trên cổng VNPay.
                log.error("VNPay: nhận tiền cho đơn {} đã bị xóa (mã GD {}), cần hoàn tiền thủ công",
                        ma, params.get("vnp_TransactionNo"));
            }
            return new KetQua("01", "Order not found", ma, 0, false,
                    vnpayThanhCong ? "Đơn đã hết hạn. Vui lòng liên hệ cửa hàng để đối soát và hoàn tiền."
                            : "Đơn hàng đã bị hủy do quá hạn thanh toán", true, 0);
        }
        if (!ThanhToanService.VNPAY.equals(h.getPhuongThucThanhToan())) {
            return new KetQua("01", "Order not found", ma, 0, false, "Không tìm thấy đơn hàng");
        }

        long soTienDon = h.getTongTien().setScale(0, RoundingMode.HALF_UP).longValueExact();
        long soTienVnPay;
        try {
            soTienVnPay = Long.parseLong(params.getOrDefault("vnp_Amount", ""));
        } catch (NumberFormatException e) {
            return new KetQua("04", "Invalid amount", ma, soTienDon, false, "Số tiền không hợp lệ");
        }
        if (soTienVnPay != Math.multiplyExact(soTienDon, 100L)) {
            log.warn("VNPay: đơn {} sai số tiền (VNPay {} / đơn {})", ma, soTienVnPay, soTienDon * 100);
            return new KetQua("04", "Invalid amount", ma, soTienDon, false, "Số tiền không khớp với đơn hàng");
        }

        if (!ThanhToanService.CHO_THANH_TOAN.equals(h.getTrangThaiThanhToan())) {
            boolean daTra = ThanhToanService.DA_THANH_TOAN.equals(h.getTrangThaiThanhToan());
            return new KetQua("02", "Order already confirmed", ma, soTienDon, daTra,
                    daTra ? "Đơn hàng đã được thanh toán" : "Đơn đã hủy. Liên hệ cửa hàng để kiểm tra hoàn tiền.",
                    DA_HUY.equals(h.getTrangThai()), 0);
        }
        if (!vnpayThanhCong) {
            if (DA_HUY.equals(h.getTrangThai())) {
                return new KetQua("02", "Order already confirmed", ma, soTienDon, false,
                        "Đơn hàng đã bị hủy", true, 0);
            }
            // Khách hủy / sai thẻ / hết hạn. Nếu đơn đã quá hạn 5 phút thì xóa ngay (không chờ job quét)
            LocalDateTime han = h.getNgayTao().plusMinutes(paymentCfg.getExpireMinutes());
            long conLai = Math.max(0, Duration.between(LocalDateTime.now(), han).getSeconds());
            if (conLai == 0) {
                LocalDateTime moc = LocalDateTime.now().minusMinutes(paymentCfg.getExpireMinutes());
                if (donHangKhach.xoaQuaHanVnPay(h.getId(), moc) || hdRepo.findById(h.getId()).isEmpty()) {
                    return new KetQua("00", "Confirm Success", ma, soTienDon, false,
                            "Đơn hàng đã bị hủy do quá hạn thanh toán", true, 0);
                }
            }
            // Còn hạn: đơn vẫn "Chờ thanh toán", khách có thể thanh toán lại trong thời gian còn lại
            return new KetQua("00", "Confirm Success", ma, soTienDon, false,
                    thongBaoLoi(params.get("vnp_ResponseCode")), false, conLai);
        }

        h.setMaGiaoDich("VNP" + params.getOrDefault("vnp_TransactionNo", ""));
        h.setPhuongThucThanhToanOnline("VNPay");
        if (!DA_HUY.equals(h.getTrangThai())) {
            var loi = tonKho.thuTruKho(h);
            if (loi.isEmpty()) {
                h.setTrangThaiThanhToan(ThanhToanService.DA_THANH_TOAN);
                return new KetQua("00", "Confirm Success", ma, soTienDon, true, "Thanh toán thành công");
            }
            // Tiền đã về nhưng hàng không đủ. Không trừ một phần, không nhận lại thanh toán.
            if (h.getGiamGia() != null) giamGia.hoanLuot(h.getGiamGia().getId());
            h.setTrangThai(DA_HUY);
            String ghiChu = "VNPay: " + loi.get() + ". Cần hoàn tiền. "
                    + (h.getGhiChu() == null ? "" : h.getGhiChu());
            h.setGhiChu(ghiChu.substring(0, Math.min(255, ghiChu.length())));
        }
        h.setTrangThaiThanhToan(ThanhToanService.CAN_HOAN_TIEN);
        log.warn("VNPay: đơn {} đã hủy, cần hoàn tiền giao dịch {}", ma, h.getMaGiaoDich());
        return new KetQua("00", "Confirm Success", ma, soTienDon, false,
                "VNPay đã nhận tiền nhưng đơn đã hủy hoặc không đủ hàng. Vui lòng liên hệ cửa hàng để hoàn tiền.",
                true, 0);
    }

    // ---------------- Ký và kiểm tra chữ ký ----------------

    // Sắp tham số theo tên, bỏ giá trị rỗng, mã hóa giá trị theo US-ASCII rồi nối bằng "&"
    private static String duLieuKy(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        new TreeMap<>(params).forEach((k, v) -> {
            if (v == null || v.isEmpty()) return;
            if (sb.length() > 0) sb.append('&');
            sb.append(k).append('=').append(URLEncoder.encode(v, StandardCharsets.US_ASCII));
        });
        return sb.toString();
    }

    private boolean chuKyHopLe(Map<String, String> params) {
        String nhan = params.get("vnp_SecureHash");
        if (nhan == null || nhan.isBlank()) return false;
        Map<String, String> p = new TreeMap<>();
        params.forEach((k, v) -> {
            if (k.startsWith("vnp_") && !k.equals("vnp_SecureHash") && !k.equals("vnp_SecureHashType")) p.put(k, v);
        });
        String tinh = hmacSha512(cfg.getHashSecret(), duLieuKy(p));
        return MessageDigest.isEqual(tinh.getBytes(StandardCharsets.UTF_8),
                nhan.toLowerCase().getBytes(StandardCharsets.UTF_8));
    }

    private static String hmacSha512(String key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA512");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA512"));
            StringBuilder sb = new StringBuilder();
            for (byte b : mac.doFinal(data.getBytes(StandardCharsets.UTF_8))) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Không tạo được chữ ký VNPay", e);
        }
    }

    private static String thongBaoLoi(String code) {
        if (code == null) return "Thanh toán không thành công";
        return switch (code) {
            case "24" -> "Bạn đã hủy giao dịch";
            case "11" -> "Giao dịch đã hết thời gian chờ thanh toán";
            case "51" -> "Tài khoản không đủ số dư";
            case "10", "13", "79" -> "Bạn nhập sai thông tin xác thực quá số lần cho phép";
            case "09" -> "Thẻ chưa đăng ký dịch vụ thanh toán trực tuyến";
            case "12" -> "Thẻ bị khóa";
            case "65" -> "Tài khoản đã vượt hạn mức giao dịch trong ngày";
            case "75" -> "Ngân hàng đang bảo trì";
            case "07" -> "Giao dịch bị nghi ngờ gian lận";
            default -> "Thanh toán không thành công (mã lỗi " + code + ")";
        };
    }
}