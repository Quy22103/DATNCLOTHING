package com.example.datn.config;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

// Cấu hình cổng thanh toán VNPay (môi trường SANDBOX dùng để thử nghiệm, không trừ tiền thật)
@Component
@Getter
public class VnPayConfig {
    // Mã website (vnp_TmnCode) và khóa bí mật do VNPay gửi qua email khi đăng ký sandbox
    @Value("${app.vnpay.tmn-code:}")
    private String tmnCode;
    @Value("${app.vnpay.hash-secret:}")
    private String hashSecret;
    @Value("${app.vnpay.pay-url:https://sandbox.vnpayment.vn/paymentv2/vpcpay.html}")
    private String payUrl;
    // Trang của FRONTEND mà VNPay đưa khách quay lại sau khi thanh toán
    @Value("${app.vnpay.return-url:http://localhost:5173/thanh-toan/vnpay-ket-qua}")
    private String returnUrl;

    public boolean daCauHinh() {
        return tmnCode != null && !tmnCode.isBlank() && hashSecret != null && !hashSecret.isBlank();
    }
}