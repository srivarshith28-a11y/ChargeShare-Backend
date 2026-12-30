package com.chargeshare.backend;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/customer-auth")
@CrossOrigin(origins = {
    "http://localhost:5173", "http://localhost:5174",
    "http://localhost:5175", "http://localhost:5176",
    "https://charge-share-frontend.vercel.app"
})
public class CustomerAuthController {
    private final CustomerAccountRepository customerRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;

    public CustomerAuthController(CustomerAccountRepository customerRepository,
            PasswordEncoder passwordEncoder, JwtService jwtService, OtpService otpService) {
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.otpService = otpService;
    }

    public record CustomerAuthResponse(String message, Long customerId,
            String fullName, String email, String token, String mobileNumber) {}
    public record SignupRequest(String fullName, String email, String password, String mobileNumber) {}
    public record SignupOtpVerifyRequest(String fullName, String email, String password,
            String mobileNumber, String otp) {}
    // Keep the existing JSON field name for frontend compatibility.
    public record LoginRequest(String email, String password) {}
    public record OtpVerifyRequest(String email, String otp) {}
    public record OtpChallengeResponse(String message, String email, boolean otpRequired,
            int expiresInSeconds, int cooldownSeconds) {}

    private String validateSignup(SignupRequest request) {
        if (request == null || request.fullName() == null || request.fullName().isBlank()
                || request.fullName().trim().length() > 100 || request.email() == null
                || request.email().isBlank() || request.password() == null
                || request.password().length() < 8
                || request.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Enter a valid name, email and password (at least 8 characters, maximum 72 UTF-8 bytes).");
        }
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        if (email.length() > 150 || !Pattern.matches(
                "^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$", email)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Please enter a valid email address.");
        }
        String mobile = PhoneNumberUtil.normalizeIndianMobile(request.mobileNumber());
        if (customerRepository.existsByEmailIgnoreCase(email)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists.");
        }
        if (customerRepository.existsByMobileNumber(mobile)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this mobile number already exists.");
        }
        return mobile;
    }

    @PostMapping("/signup")
    public void signup() {
        throw new ResponseStatusException(HttpStatus.GONE, "Direct signup is disabled. Please verify by SMS or email.");
    }

    @PostMapping("/login")
    public void login() {
        throw new ResponseStatusException(HttpStatus.GONE, "Password-only login is disabled. Please use email OTP login.");
    }

    // Registration routes moved to SmsLoginController.





    @PostMapping("/otp/request")
    public ResponseEntity<?> requestLoginOtp(@RequestBody LoginRequest request) {
        if (request == null || request.email() == null || request.email().isBlank()
                || request.password() == null || request.password().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Email or mobile number and password are required."));
        }
        CustomerAccount customer = findCustomerByIdentifier(request.email());
        if (customer == null || !passwordEncoder.matches(request.password(), customer.getPassword())) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Invalid email, mobile number or password."));
        }
        return issueOtp(customer.getEmail(), customer.getFullName(), "A 6-digit verification code was sent to ");
    }

    @PostMapping("/otp/resend")
    public ResponseEntity<?> resendLoginOtp(@RequestBody LoginRequest request) {
        return requestLoginOtp(request);
    }

    @PostMapping("/otp/verify")
    public ResponseEntity<?> verifyLoginOtp(@RequestBody OtpVerifyRequest request) {
        if (request == null || request.email() == null || request.email().isBlank()
                || request.otp() == null || request.otp().isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "Login identifier and 6-digit verification code are required."));
        }
        CustomerAccount customer = findCustomerByIdentifier(request.email());
        if (customer == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Invalid login details or verification code."));
        }
        otpService.verifyOtp(customer.getEmail(), "CUSTOMER", request.otp());
        return ResponseEntity.ok(authResponse(customer, "Customer login verified successfully."));
    }

    private CustomerAccount findCustomerByIdentifier(String rawIdentifier) {
        if (rawIdentifier == null || rawIdentifier.isBlank()) return null;
        String identifier = rawIdentifier.trim();
        if (identifier.contains("@")) {
            return customerRepository.findByEmailIgnoreCase(identifier.toLowerCase(Locale.ROOT)).orElse(null);
        }
        String mobile;
        try {
            mobile = PhoneNumberUtil.normalizeIndianMobile(identifier);
        } catch (ResponseStatusException exception) {
            return null;
        }
        return customerRepository.findByMobileNumber(mobile).orElse(null);
    }

    private ResponseEntity<?> issueOtp(String email, String name, String message) {
        OtpService.OtpChallengeInfo info = otpService.requestOtp(email, "CUSTOMER", name);
        return ResponseEntity.ok(new OtpChallengeResponse(message + email + ".", email, true,
                info.expiresInSeconds(), info.cooldownSeconds()));
    }

    private CustomerAuthResponse authResponse(CustomerAccount customer, String message) {
        String token = jwtService.generateToken(customer.getEmail(), "CUSTOMER", customer.getId());
        return new CustomerAuthResponse(message, customer.getId(), customer.getFullName(),
                customer.getEmail(), token, customer.getMobileNumber());
    }
}
