package com.example.datn.service;

import com.example.datn.config.PaymentConfig;
import com.example.datn.dto.QrThanhToanResponse;
import com.example.datn.dto.SepayWebhookRequest;
import com.example.datn.entity.HoaDon;
import com.example.datn.repository.HoaDonRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@Service
@RequiredArgsConstructor
public class ThanhToanService {
    public static final String QR = "Chuyển khoản QR";
    public static final String VNPAY = "Thanh toán VNPay";
    public static final String CHO_THANH_TOAN = "Chờ thanh toán";
    public static final String DA_THANH_TOAN = "Đã thanh toán";
    public static final String CAN_HOAN_TIEN = "Cần hoàn tiền";
    private static final String DA_HUY = "Đã hủy";
    private static final String CHO_XAC_NHAN = "Chờ xác nhận";

    // Mã đơn dạng HD + 6 số ngày + 6 số ngẫu nhiên, ví dụ HD260518123456
    private static final Pattern MA_DON = Pattern.compile("HD\\d{12}", Pattern.CASE_INSENSITIVE);

    private final HoaDonRepository hdRepo;
    private final DonHangKhachService donHangKhach;
    private final PaymentConfig cfg;

    // ---------------- Khách hàng xem mã QR / trạng thái ----------------

    @Transactional(readOnly = true)
    public QrThanhToanResponse thongTin(Integer idKh, String ma) {
        HoaDon h = hdRepo.findByMaHoaDonAndKhachHang_Id(ma, idKh)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy đơn hàng"));
        if (!QR.equals(h.getPhuongThucThanhToan())) {
            throw new RuntimeException("Đơn hàng này không thanh toán bằng mã QR");
        }

        boolean daThanhToan = DA_THANH_TOAN.equals(h.getTrangThaiThanhToan());
        boolean daHuy = DA_HUY.equals(h.getTrangThai());
        long conLai = 0;
        if (!daThanhToan && !daHuy && h.getNgayTao() != null) {
            LocalDateTime han = h.getNgayTao().plusMinutes(cfg.getExpireMinutes());
            conLai = Math.max(0, Duration.between(LocalDateTime.now(), han).getSeconds());
        }

        long soTien = h.getTongTien().setScale(0, RoundingMode.HALF_UP).longValueExact();
        String noiDung = h.getMaHoaDon();
        String qrUrl = "https://img.vietqr.io/image/" + cfg.getBankCode() + "-" + cfg.getAccountNo()
                + "-compact2.png?amount=" + soTien
                + "&addInfo=" + enc(noiDung)
                + "&accountName=" + enc(cfg.getAccountName());

        return new QrThanhToanResponse(h.getMaHoaDon(), BigDecimal.valueOf(soTien), cfg.getBankName(),
                cfg.getAccountNo(), cfg.getAccountName(), noiDung, qrUrl, h.getTrangThaiThanhToan(),
                daThanhToan, daHuy, conLai, cfg.isDemo());
    }

    // Chỉ dùng khi demo (app.payment.demo=true): đánh dấu đã thanh toán mà không cần chuyển tiền thật
    @Transactional
    public void giaLap(Integer idKh, String ma) {
        if (!cfg.isDemo()) throw new RuntimeException("Tính năng giả lập thanh toán đang tắt");
        HoaDon h = hdRepo.findByMaHoaDonAndKhachHang_Id(ma, idKh)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy đơn hàng"));
        if (!QR.equals(h.getPhuongThucThanhToan())) {
            throw new IllegalArgumentException("Chỉ được giả lập thanh toán VietQR");
        }
        if (DA_HUY.equals(h.getTrangThai())) throw new RuntimeException("Đơn hàng đã bị hủy");
        if (hdRepo.capNhatThanhToan(h.getId(), CHO_THANH_TOAN, DA_THANH_TOAN,
                "DEMO" + System.currentTimeMillis(), "Giả lập") == 0) {
            throw new RuntimeException("Đơn hàng không ở trạng thái chờ thanh toán");
        }
    }

    // ---------------- Webhook từ SePay ----------------

    public boolean khoaHopLe(String authorization) {
        String key = cfg.getWebhookKey();
        if (key == null || key.isBlank() || authorization == null) return false;
        String expected = "Apikey " + key;
        return java.security.MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8), authorization.trim().getBytes(StandardCharsets.UTF_8));
    }

    @Transactional
    public void xuLyWebhook(SepayWebhookRequest w) {
        if (w == null || w.id() == null || !"in".equalsIgnoreCase(w.transferType())) return;   // chỉ xét tiền vào

        if (cfg.getAccountNo() != null && !cfg.getAccountNo().isBlank()
                && w.accountNumber() != null && !cfg.getAccountNo().equals(w.accountNumber())) {
            log.warn("SePay: bỏ qua giao dịch {} vì sai số tài khoản", w.id());
            return;
        }

        String maGd = "SP" + w.id();
        if (hdRepo.existsByMaGiaoDich(maGd)) return;              // SePay gọi lại cùng một giao dịch

        String ma = timMaDon(w);
        if (ma == null) return;                                   // chuyển khoản không liên quan đơn hàng nào
        HoaDon h = hdRepo.findByMaHoaDon(ma.toUpperCase()).orElse(null);
        if (h == null || !QR.equals(h.getPhuongThucThanhToan())) return;

        BigDecimal nhan = w.transferAmount() == null ? BigDecimal.ZERO : w.transferAmount();
        if (nhan.compareTo(h.getTongTien()) < 0) {
            log.warn("SePay: đơn {} chuyển thiếu tiền (nhận {} / cần {}), cần xử lý thủ công",
                    ma, nhan, h.getTongTien());
            return;
        }

        // Đơn đã bị hủy (quá hạn) mà tiền vẫn về -> đánh dấu để cửa hàng hoàn tiền
        String moi = DA_HUY.equals(h.getTrangThai()) ? CAN_HOAN_TIEN : DA_THANH_TOAN;
        int n = hdRepo.capNhatThanhToan(h.getId(), CHO_THANH_TOAN, moi, maGd, "VietQR - " + w.gateway());
        if (n == 0) log.warn("SePay: đơn {} không còn ở trạng thái chờ thanh toán, giao dịch {} cần kiểm tra", ma, maGd);
    }

    private String timMaDon(SepayWebhookRequest w) {
        for (String s : new String[]{w.code(), w.content()}) {
            if (s == null) continue;
            Matcher m = MA_DON.matcher(s);
            if (m.find()) return m.group();
        }
        return null;
    }

    // ---------------- Tự hủy đơn QR quá hạn ----------------

    @Scheduled(fixedDelay = 15_000, initialDelay = 30_000)
    public void huyDonQuaHan() {
        LocalDateTime han = LocalDateTime.now().minusMinutes(cfg.getExpireMinutes());

        // Đơn QR: chuyển sang "Đã hủy" (vẫn lưu lại để đối soát nếu tiền về muộn)
        for (Integer id : hdRepo.findQuaHan(QR, CHO_THANH_TOAN, CHO_XAC_NHAN, han)) {
            try {
                if (donHangKhach.huyQuaHan(id, han)) log.info("Đã hủy đơn QR quá hạn thanh toán, id={}", id);
            } catch (RuntimeException e) {
                log.warn("Không hủy được đơn QR quá hạn id={}: {}", id, e.getMessage());
            }
        }

        // VNPay hết hạn: chỉ đơn cũ đã trừ kho mới cần hoàn hàng khi xóa.
        for (Integer id : hdRepo.findQuaHan(VNPAY, CHO_THANH_TOAN, CHO_XAC_NHAN, han)) {
            try {
                if (donHangKhach.xoaQuaHanVnPay(id, han)) log.info("Đã xóa đơn VNPay quá hạn thanh toán, id={}", id);
            } catch (RuntimeException e) {
                log.warn("Không xóa được đơn VNPay quá hạn id={}: {}", id, e.getMessage());
            }
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s == null ? "" : s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}