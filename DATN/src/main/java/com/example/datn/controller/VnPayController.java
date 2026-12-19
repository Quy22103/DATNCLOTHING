package com.example.datn.controller;

import com.example.datn.service.VnPayService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequiredArgsConstructor
public class VnPayController {
    private final VnPayService service;

    // Khách bấm thanh toán: trả về đường dẫn sang trang thanh toán của VNPay
    @PostMapping("/api/user/thanh-toan/{ma}/vnpay")
    public Map<String, String> taoUrl(@AuthenticationPrincipal Jwt jwt, @PathVariable String ma,
                                      HttpServletRequest req) {
        String url = service.taoUrlThanhToan(Integer.valueOf(jwt.getSubject()), ma, ipKhach(req));
        return Map.of("paymentUrl", url);
    }

    // Trang kết quả của frontend gọi vào đây để kiểm tra chữ ký và ghi nhận thanh toán
    @GetMapping("/api/public/thanh-toan/vnpay-return")
    public Map<String, Object> ketQua(@RequestParam Map<String, String> params) {
        VnPayService.KetQua kq = service.xuLyKetQua(params);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("thanhCong", kq.thanhCong());
        res.put("maHoaDon", kq.maHoaDon());
        res.put("soTien", kq.soTien());
        res.put("thongBao", kq.thongBao());
        res.put("daHuy", kq.daHuy());               // đơn đã bị xóa do quá hạn -> frontend về trang chủ
        res.put("conLaiGiay", kq.conLaiGiay());     // thời gian còn lại để thanh toán lại
        return res;
    }

    // VNPay gọi từ máy chủ của họ (cần địa chỉ công khai, ví dụ ngrok) để báo kết quả
    @GetMapping("/api/public/thanh-toan/vnpay-ipn")
    public Map<String, String> ipn(@RequestParam Map<String, String> params) {
        try {
            VnPayService.KetQua kq = service.xuLyKetQua(params);
            return Map.of("RspCode", kq.rspCode(), "Message", kq.rspMessage());
        } catch (RuntimeException e) {
            return Map.of("RspCode", "99", "Message", "Unknown error");
        }
    }

    private static String ipKhach(HttpServletRequest req) {
        String ip = req.getHeader("X-Forwarded-For");
        if (ip == null || ip.isBlank()) ip = req.getRemoteAddr();
        ip = ip.split(",")[0].trim();
        return ip.contains(":") ? "127.0.0.1" : ip;      // VNPay không nhận địa chỉ IPv6
    }
}