package com.chargeshare.backend;

public interface EmailService {

    void sendOtpEmail(
            String toEmail,
            String recipientName,
            String accountRole,
            String otpCode,
            int expiryMinutes
    );
}
