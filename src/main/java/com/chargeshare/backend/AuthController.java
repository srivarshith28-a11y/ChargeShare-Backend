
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

    public record LoginRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank String password
    ) {}

    public record OtpVerifyRequest(
        @NotBlank @Email @Size(max = 255) String email,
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
            "Direct signup is disabled. Please use email OTP verification."
        );
    }

    // --------------------------------------------------
    // HOST SIGNUP: REQUEST OTP
    // --------------------------------------------------

    @PostMapping("/signup/otp/request")
    public OtpChallengeResponse requestSignupOtp(
            @Valid @RequestBody SignupRequest request) {

        String email = normalizeEmail(request.email());

        validateNewHostEmail(email);

        String normalizedMobile =
            PhoneNumberUtil.normalizeIndianMobile(request.mobileNumber());

        OtpService.OtpChallengeInfo info = otpService.requestOtp(
            email,
            "HOST",
            request.fullName().trim()
        );

        return new OtpChallengeResponse(
            "A signup verification code was sent to " + email + ".",
            email,
            true,
            info.expiresInSeconds(),
            info.cooldownSeconds()
        );
    }

    // --------------------------------------------------
    // HOST SIGNUP: RESEND OTP
    // --------------------------------------------------

    @PostMapping("/signup/otp/resend")
    public OtpChallengeResponse resendSignupOtp(
            @Valid @RequestBody SignupRequest request) {

        return requestSignupOtp(request);
    }

    // --------------------------------------------------
    // HOST SIGNUP: VERIFY OTP AND CREATE ACCOUNT
    // --------------------------------------------------

    @PostMapping("/signup/otp/verify")
    public AuthResponse verifySignupOtp(
            @Valid @RequestBody SignupVerifyRequest request) {

        String email = normalizeEmail(request.email());

        validateNewHostEmail(email);

        String normalizedMobile =
            PhoneNumberUtil.normalizeIndianMobile(request.mobileNumber());

        // Verify OTP before saving the account.
        otpService.verifyOtp(email, "HOST", request.otp());

        HostAccount account = new HostAccount(
            request.fullName().trim(),
            email,
            passwordEncoder.encode(request.password()),
            normalizedMobile
        );

        HostAccount saved = hostAccountRepository.save(account);

        String token = jwtService.generateToken(saved);

        return new AuthResponse(
            "Host account created and email verified successfully.",
            saved.getId(),
            saved.getFullName(),
            saved.getEmail(),
            saved.getMobileNumber(),
            token
        );
    }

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
    // HOST LOGIN: REQUEST OTP
    // --------------------------------------------------

    @PostMapping("/otp/request")
    public OtpChallengeResponse requestLoginOtp(
            @Valid @RequestBody LoginRequest request) {

        HostAccount account = authenticateHostCredentials(request);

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

        String email = normalizeEmail(request.email());

        HostAccount account = hostAccountRepository
            .findByEmailIgnoreCase(email)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Host account not found for this email."
            ));

        otpService.verifyOtp(email, "HOST", request.otp());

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
    // HELPER METHODS
    // --------------------------------------------------

    private void validateNewHostEmail(String email) {
        if (hostAccountRepository.existsByEmailIgnoreCase(email)) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "An account with this email already exists."
            );
        }
    }

    private HostAccount authenticateHostCredentials(
            LoginRequest request) {

        String email = normalizeEmail(request.email());

        HostAccount account = hostAccountRepository
            .findByEmailIgnoreCase(email)
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid email or password."
            ));

        if (!passwordEncoder.matches(
                request.password(),
                account.getPassword())) {

            throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid email or password."
            );
        }

        return account;
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
