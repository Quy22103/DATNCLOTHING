package com.example.datn.config;

import lombok.Getter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
@Getter
public class PaymentConfig {
    @Value("${app.payment.bank-code:MB}")
    private String bankCode;
    @Value("${app.payment.bank-name:}")
    private String bankName;
    @Value("${app.payment.account-no:}")
    private String accountNo;
    @Value("${app.payment.account-name:}")
    private String accountName;
    @Value("${app.payment.webhook-key:}")
    private String webhookKey;
    @Value("${app.payment.expire-minutes:5}")
    private int expireMinutes;
    @Value("${app.payment.demo:false}")
    private boolean demo;

    @Value("${app.payment.demo-base-url:}")
    private String demoBaseUrl;

    public boolean daCauHinh() {
        return accountNo != null && !accountNo.isBlank() && bankCode != null && !bankCode.isBlank();
    }
}