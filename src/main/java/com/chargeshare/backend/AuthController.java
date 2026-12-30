
package com.chargeshare.backend;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Locale;

@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = {
    "http://localhost:5173",
    "http://localhost:5174",
    "http://localhost:5175",
    "http://localhost:5176",
    "https://charge-share-frontend.vercel.app"
})
public class AuthController {

    private final HostAccountRepository hostAccountRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;

    public AuthController(
            HostAccountRepository hostAccountRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            OtpService otpService) {
        this.hostAccountRepository = hostAccountRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.otpService = otpService;
    }

    public record SignupRequest(
        @NotBlank @Size(max = 100) String fullName,
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 8, max = 72) String password,
        @NotBlank @Size(max = 20) String mobileNumber
    ) {}

    public record SignupVerifyRequest(
        @NotBlank @Size(max = 100) String fullName,
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 8, max = 72) String password,
        @NotBlank @Size(max = 20) String mobileNumber,
        @NotBlank String otp
    ) {}

    // Accept email address or mobile number.
    public record LoginRequest(
        @NotBlank @Size(max = 255) String email,
        @NotBlank String password
    ) {}

    public record OtpVerifyRequest(
        @NotBlank @Size(max = 255) String email,
        @NotBlank String otp
    ) {}

    public record OtpChallengeResponse(
        String message,
        String email,
        boolean otpRequired,
        int expiresInSeconds,
        int cooldownSeconds
    ) {}

    public record AuthResponse(
        String message,
        Long hostId,
        String fullName,
        String email,
        String mobileNumber,
        String token
    ) {}

    // --------------------------------------------------
    // BLOCK OLD PASSWORD-ONLY SIGNUP
    // --------------------------------------------------

    @PostMapping("/signup")
    public void oldSignup() {
        throw new ResponseStatusException(
            HttpStatus.GONE,
            "Direct signup is disabled. Please verify by SMS or email."
        );
    }

    // --------------------------------------------------
    // HOST SIGNUP: REQUEST OTP
    // --------------------------------------------------

    // Registration routes moved to SmsLoginController.

    // --------------------------------------------------
    // HOST SIGNUP: RESEND OTP
    // --------------------------------------------------



    // --------------------------------------------------
    // HOST SIGNUP: VERIFY OTP AND CREATE ACCOUNT
    // --------------------------------------------------



    // --------------------------------------------------
    // BLOCK OLD PASSWORD-ONLY LOGIN
    // --------------------------------------------------

    @PostMapping("/login")
    public void oldLogin() {
        throw new ResponseStatusException(
            HttpStatus.GONE,
            "Password-only login is disabled. Please use email OTP login."
        );
    }

    // --------------------------------------------------
    // HOST LOGIN: EMAIL OR MOBILE NUMBER
    // --------------------------------------------------

    @PostMapping("/otp/request")
    public OtpChallengeResponse requestLoginOtp(
            @Valid @RequestBody LoginRequest request) {

        HostAccount account = authenticateHostCredentials(request);

        // Always send OTP to the registered email.
        OtpService.OtpChallengeInfo info = otpService.requestOtp(
            account.getEmail(),
            "HOST",
            account.getFullName()
        );

        return new OtpChallengeResponse(
            "A 6-digit verification code was sent to "
                + account.getEmail() + ".",
            account.getEmail(),
            true,
            info.expiresInSeconds(),
            info.cooldownSeconds()
        );
    }

    // --------------------------------------------------
    // HOST LOGIN: RESEND OTP
    // --------------------------------------------------

    @PostMapping("/otp/resend")
    public OtpChallengeResponse resendLoginOtp(
            @Valid @RequestBody LoginRequest request) {

        return requestLoginOtp(request);
    }

    // --------------------------------------------------
    // HOST LOGIN: VERIFY OTP
    // --------------------------------------------------

    @PostMapping("/otp/verify")
    public AuthResponse verifyLoginOtp(
            @Valid @RequestBody OtpVerifyRequest request) {

        HostAccount account = findHostByIdentifier(
            request.email()
        );

        if (account == null) {
            throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid login details or verification code."
            );
        }

        // Verify OTP against the registered email,
        // even when the host entered a mobile number.
        otpService.verifyOtp(
            account.getEmail(),
            "HOST",
            request.otp()
        );

        String token = jwtService.generateToken(account);

        return new AuthResponse(
            "Host login verified successfully.",
            account.getId(),
            account.getFullName(),
            account.getEmail(),
            account.getMobileNumber(),
            token
        );
    }

    // --------------------------------------------------
    // VALIDATE UNIQUE HOST EMAIL
    // --------------------------------------------------

    private void validateNewHostEmail(String email) {

        if (hostAccountRepository.existsByEmailIgnoreCase(email)) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "An account with this email already exists."
            );
        }
    }

    // --------------------------------------------------
    // VALIDATE UNIQUE HOST MOBILE NUMBER
    // --------------------------------------------------

    private void validateNewHostMobile(String mobileNumber) {

        if (hostAccountRepository.existsByMobileNumber(
                mobileNumber)) {

            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "An account with this mobile number already exists."
            );
        }
    }

    // --------------------------------------------------
    // FIND HOST USING EMAIL OR MOBILE NUMBER
    // --------------------------------------------------

    private HostAccount findHostByIdentifier(
            String rawIdentifier) {

        String identifier = rawIdentifier.trim();

        if (identifier.contains("@")) {

            return hostAccountRepository
                .findByEmailIgnoreCase(
                    normalizeEmail(identifier)
                )
                .orElse(null);
        }

        String mobileNumber;

        try {
            mobileNumber =
                PhoneNumberUtil.normalizeIndianMobile(
                    identifier
                );
        } catch (ResponseStatusException exception) {
            return null;
        }

        return hostAccountRepository
            .findByMobileNumber(mobileNumber)
            .orElse(null);
    }

    // --------------------------------------------------
    // AUTHENTICATE HOST PASSWORD
    // --------------------------------------------------

    private HostAccount authenticateHostCredentials(
            LoginRequest request) {

        HostAccount account = findHostByIdentifier(
            request.email()
        );

        if (account == null ||
                !passwordEncoder.matches(
                    request.password(),
                    account.getPassword())) {

            throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid email, mobile number or password."
            );
        }

        return account;
    }

    // --------------------------------------------------
    // NORMALIZE EMAIL
    // --------------------------------------------------

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
