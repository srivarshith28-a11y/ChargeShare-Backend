package com.chargeshare.backend;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;

@Service
public class OtpService {

    public static final int EXPIRY_MINUTES = 5;
    public static final int MAX_ATTEMPTS = 5;
    public static final int RESEND_COOLDOWN_SECONDS = 60;
    public static final int RATE_LIMIT_WINDOW_MINUTES = 15;
    public static final int MAX_REQUESTS_PER_WINDOW = 5;

    private final OtpVerificationRepository otpRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final SecureRandom secureRandom = new SecureRandom();

    public record OtpChallengeInfo(
            int expiresInSeconds,
            int cooldownSeconds
    ) {}

    public OtpService(
            OtpVerificationRepository otpRepository,
            PasswordEncoder passwordEncoder,
            EmailService emailService) {
        this.otpRepository = otpRepository;
        this.passwordEncoder = passwordEncoder;
        this.emailService = emailService;
    }

    @Transactional
    public OtpChallengeInfo requestOtp(
            String rawEmail,
            String accountRole,
            String recipientName) {

        String email = normalizeEmail(rawEmail);
        String role = normalizeRole(accountRole);
        LocalDateTime now = LocalDateTime.now();

        var latestOpt = otpRepository
                .findTopByEmailIgnoreCaseAndAccountRoleOrderByCreatedAtDescIdDesc(email, role);

        if (latestOpt.isPresent()) {
            LocalDateTime nextAllowedAt = latestOpt.get().getCreatedAt()
                    .plusSeconds(RESEND_COOLDOWN_SECONDS);
            if (nextAllowedAt.isAfter(now)) {
                long waitSeconds = Math.max(
                        1L,
                        Duration.between(now, nextAllowedAt).toSeconds()
                );
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Please wait " + waitSeconds
                                + " seconds before requesting another verification code."
                );
            }
        }

        LocalDateTime windowStart = now.minusMinutes(RATE_LIMIT_WINDOW_MINUTES);
        long recentRequests = otpRepository
                .countByEmailIgnoreCaseAndAccountRoleAndCreatedAtAfter(
                        email, role, windowStart
                );

        if (recentRequests >= MAX_REQUESTS_PER_WINDOW) {
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Too many verification code requests. Please wait a few minutes and try again."
            );
        }

        otpRepository.invalidateActiveOtps(email, role);

        String otpCode = String.format(java.util.Locale.ROOT, "%06d", secureRandom.nextInt(1_000_000));

        OtpVerification record = new OtpVerification();
        record.setEmail(email);
        record.setAccountRole(role);
        record.setOtpHash(passwordEncoder.encode(otpCode));
        record.setExpiresAt(now.plusMinutes(EXPIRY_MINUTES));
        record.setAttempts(0);
        record.setMaxAttempts(MAX_ATTEMPTS);
        record.setUsed(false);

        otpRepository.save(record);

        emailService.sendOtpEmail(email, recipientName, mailRole(role), otpCode, EXPIRY_MINUTES);

        return new OtpChallengeInfo(EXPIRY_MINUTES * 60, RESEND_COOLDOWN_SECONDS);
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void verifyOtp(
            String rawEmail,
            String accountRole,
            String rawOtp) {

        String email = normalizeEmail(rawEmail);
        String role = normalizeRole(accountRole);

        if (rawOtp == null || !rawOtp.trim().matches("^\\d{6}$")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Enter the 6-digit verification code sent to your email."
            );
        }

        String otpCode = rawOtp.trim();
        LocalDateTime now = LocalDateTime.now();

        OtpVerification record = otpRepository
                .findTopByEmailIgnoreCaseAndAccountRoleOrderByCreatedAtDescIdDesc(email, role)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "No active verification code found. Please request a new OTP."
                ));

        if (record.isUsed()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "This verification code has already been used or invalidated. Please request a new OTP."
            );
        }

        if (!record.getExpiresAt().isAfter(now)) {
            record.setUsed(true);
            otpRepository.save(record);
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Verification code has expired. Please request a new OTP."
            );
        }

        if (record.getAttempts() >= record.getMaxAttempts()) {
            record.setUsed(true);
            otpRepository.save(record);
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "Maximum incorrect OTP attempts reached. Please request a new OTP."
            );
        }

        if (!passwordEncoder.matches(otpCode, record.getOtpHash())) {
            int updatedAttempts = record.getAttempts() + 1;
            record.setAttempts(updatedAttempts);
            if (updatedAttempts >= record.getMaxAttempts()) {
                record.setUsed(true);
                otpRepository.save(record);
                throw new ResponseStatusException(
                        HttpStatus.TOO_MANY_REQUESTS,
                        "Maximum incorrect OTP attempts reached. Please request a new OTP."
                );
            }
            otpRepository.save(record);
            int remaining = record.getMaxAttempts() - updatedAttempts;
            throw new ResponseStatusException(
                    HttpStatus.UNAUTHORIZED,
                    "Incorrect verification code. " + remaining
                            + (remaining == 1 ? " attempt" : " attempts") + " remaining."
            );
        }

        record.setUsed(true);
        record.setVerifiedAt(now);
        otpRepository.save(record);
    }

    private String normalizeEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Email address is required."
            );
        }
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String mailRole(String role) {
        return role.endsWith("_SIGNUP") ? role.substring(0, role.length() - 7) : role;
    }

    private String normalizeRole(String role) {
        if ("HOST_SIGNUP".equals(role) || "CUSTOMER_SIGNUP".equals(role)) return role;
        if (!"HOST".equals(role) && !"CUSTOMER".equals(role)) {
            throw new IllegalArgumentException("Unsupported account role for OTP.");
        }
        return role;
    }
}
