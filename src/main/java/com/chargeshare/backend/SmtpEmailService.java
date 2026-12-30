package com.chargeshare.backend;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SmtpEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(SmtpEmailService.class);

    private final JavaMailSender mailSender;
    private final String smtpUsername;
    private final String smtpPassword;
    private final String mailFrom;

    public SmtpEmailService(
            JavaMailSender mailSender,
            @Value("${spring.mail.username:}") String smtpUsername,
            @Value("${spring.mail.password:}") String smtpPassword,
            @Value("${chargeshare.mail.from:}") String mailFrom) {
        this.mailSender = mailSender;
        this.smtpUsername = smtpUsername == null ? "" : smtpUsername.trim();
        this.smtpPassword = smtpPassword == null ? "" : smtpPassword.trim();
        this.mailFrom = mailFrom == null ? "" : mailFrom.trim();
    }

    @Override
    public void sendOtpEmail(
            String toEmail,
            String recipientName,
            String accountRole,
            String otpCode,
            int expiryMinutes) {

        if (smtpUsername.isBlank() || smtpPassword.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Email OTP delivery is not configured on the server. Set SMTP_HOST, SMTP_PORT, SMTP_USERNAME, SMTP_PASSWORD, and MAIL_FROM."
            );
        }

        String fromAddress = mailFrom.isBlank() ? smtpUsername : mailFrom;
        String displayName = (recipientName == null || recipientName.isBlank())
                ? "there"
                : recipientName.trim();
        String roleTitle = "HOST".equalsIgnoreCase(accountRole) ? "Host" : "Customer";

        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(fromAddress);
        message.setTo(toEmail);
        message.setSubject("ChargeShare " + roleTitle + " Login Verification Code");
        message.setText(
                "Hello " + displayName + ",\n\n"
                        + "Your ChargeShare " + roleTitle.toLowerCase() + " verification code is: " + otpCode + "\n\n"
                        + "This code expires in " + expiryMinutes + " minutes.\n"
                        + "If you did not request this login, you can safely ignore this email.\n\n"
                        + "— ChargeShare Team"
        );

        try {
            mailSender.send(message);
        } catch (MailException exception) {
            log.error("Failed to send OTP email to recipient role={}", accountRole);
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Unable to send verification email. Please check SMTP configuration and try again."
            );
        }
    }
}
