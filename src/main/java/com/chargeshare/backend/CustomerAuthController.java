
package com.chargeshare.backend;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/customer-auth")
@CrossOrigin(origins = {
    "http://localhost:5173",
    "http://localhost:5174",
    "http://localhost:5175",
    "http://localhost:5176",
    "https://charge-share-frontend.vercel.app"
})
public class CustomerAuthController {

    private final CustomerAccountRepository customerRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final OtpService otpService;

    public CustomerAuthController(
            CustomerAccountRepository customerRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            OtpService otpService) {
        this.customerRepository = customerRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.otpService = otpService;
    }

    public record CustomerAuthResponse(
            String message,
            Long customerId,
            String fullName,
            String email,
            String token) {
    }

    public record SignupRequest(
            String fullName,
            String email,
            String password) {
    }

    public record SignupOtpVerifyRequest(
            String fullName,
            String email,
            String password,
            String otp) {
    }

    public record LoginRequest(
            String email,
            String password) {
    }

    public record OtpVerifyRequest(
            String email,
            String otp) {
    }

    public record OtpChallengeResponse(
            String message,
            String email,
            boolean otpRequired,
            int expiresInSeconds,
            int cooldownSeconds) {
    }

    // --------------------------------------------------
    // VALIDATE SIGNUP DETAILS
    // --------------------------------------------------

    private String validateSignup(SignupRequest request) {

        if (request == null
                || request.fullName() == null
                || request.fullName().isBlank()
                || request.email() == null
                || request.email().isBlank()
                || request.password() == null
                || request.password().length() < 8) {

            return "Name and email are required. Password must contain at least 8 characters.";
        }

        String email = request.email().trim();

        if (!Pattern.matches(
                "^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$",
                email)) {

            return "Please enter a valid email address.";
        }

        return null;
    }

    // --------------------------------------------------
    // CUSTOMER SIGNUP - REQUEST OTP
    // --------------------------------------------------

    @PostMapping("/signup/otp/request")
    public ResponseEntity<?> requestSignupOtp(
            @RequestBody SignupRequest request) {

        return issueSignupOtp(request);
    }

    // --------------------------------------------------
    // CUSTOMER SIGNUP - RESEND OTP
    // --------------------------------------------------

    @PostMapping("/signup/otp/resend")
    public ResponseEntity<?> resendSignupOtp(
            @RequestBody SignupRequest request) {

        return issueSignupOtp(request);
    }

    private ResponseEntity<?> issueSignupOtp(
            SignupRequest request) {

        String validationError = validateSignup(request);

        if (validationError != null) {
            return ResponseEntity.badRequest().body(
                Map.of("message", validationError)
            );
        }

        String email = request.email().trim().toLowerCase(Locale.ROOT);

        if (customerRepository.existsByEmailIgnoreCase(email)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(
                Map.of("message", "An account with this email already exists.")
            );
        }

        OtpService.OtpChallengeInfo info = otpService.requestOtp(
            email,
            "CUSTOMER",
            request.fullName().trim()
        );

        return ResponseEntity.ok(
            new OtpChallengeResponse(
                "Customer signup verification code sent to " + email + ".",
                email,
                true,
                info.expiresInSeconds(),
                info.cooldownSeconds()
            )
        );
    }

    // --------------------------------------------------
    // CUSTOMER SIGNUP - VERIFY OTP AND CREATE ACCOUNT
    // --------------------------------------------------

    @PostMapping("/signup/otp/verify")
    public ResponseEntity<?> verifySignupOtp(
            @RequestBody SignupOtpVerifyRequest request) {

        if (request == null) {
            return ResponseEntity.badRequest().body(
                Map.of("message", "Signup details are required.")
            );
        }

        SignupRequest signupRequest = new SignupRequest(
            request.fullName(),
            request.email(),
            request.password()
        );

        String validationError = validateSignup(signupRequest);

        if (validationError != null) {
            return ResponseEntity.badRequest().body(
                Map.of("message", validationError)
            );
        }

        if (request.otp() == null || request.otp().isBlank()) {
            return ResponseEntity.badRequest().body(
                Map.of("message", "Enter the 6-digit verification code.")
            );
        }

        String email = request.email().trim().toLowerCase(Locale.ROOT);

        if (customerRepository.existsByEmailIgnoreCase(email)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(
                Map.of("message", "An account with this email already exists.")
            );
        }

        // Verify OTP before creating the account.
        otpService.verifyOtp(
            email,
            "CUSTOMER",
            request.otp()
        );

        // Create customer only after successful OTP verification.
        CustomerAccount customer = new CustomerAccount(
            request.fullName().trim(),
            email,
            passwordEncoder.encode(request.password())
        );

        customer = customerRepository.save(customer);

        String token = jwtService.generateToken(
            customer.getEmail(),
            "CUSTOMER",
            customer.getId()
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(
            new CustomerAuthResponse(
                "Customer account created and verified successfully.",
                customer.getId(),
                customer.getFullName(),
                customer.getEmail(),
                token
            )
        );
    }

    // --------------------------------------------------
    // CUSTOMER DIRECT SIGNUP (EXISTING ENDPOINT)
    // --------------------------------------------------

    @PostMapping("/signup")
    public ResponseEntity<?> signup(
            @RequestBody SignupRequest request) {

        String validationError = validateSignup(request);

        if (validationError != null) {
            return ResponseEntity.badRequest().body(
                Map.of("message", validationError)
            );
        }

        String fullName = request.fullName().trim();
        String email = request.email().trim().toLowerCase(Locale.ROOT);

        if (customerRepository.existsByEmailIgnoreCase(email)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(
                Map.of("message", "An account with this email already exists.")
            );
        }

        CustomerAccount customer = new CustomerAccount(
            fullName,
            email,
            passwordEncoder.encode(request.password())
        );

        customer = customerRepository.save(customer);

        String token = jwtService.generateToken(
            customer.getEmail(),
            "CUSTOMER",
            customer.getId()
        );

        return ResponseEntity.status(HttpStatus.CREATED).body(
            new CustomerAuthResponse(
                "Customer account created successfully.",
                customer.getId(),
                customer.getFullName(),
                customer.getEmail(),
                token
            )
        );
    }

    // --------------------------------------------------
    // CUSTOMER LOGIN - REQUEST OTP
    // --------------------------------------------------

    @PostMapping("/otp/request")
    public ResponseEntity<?> requestLoginOtp(
            @RequestBody LoginRequest request) {

        if (request == null
                || request.email() == null
                || request.email().isBlank()
                || request.password() == null
                || request.password().isBlank()) {

            return ResponseEntity.badRequest().body(
                Map.of("message", "Email and password are required.")
            );
        }

        CustomerAccount customer = authenticateCustomer(request);

        if (customer == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                Map.of("message", "Invalid email or password.")
            );
        }

        OtpService.OtpChallengeInfo info = otpService.requestOtp(
            customer.getEmail(),
            "CUSTOMER",
            customer.getFullName()
        );

        return ResponseEntity.ok(
            new OtpChallengeResponse(
                "A 6-digit verification code was sent to "
                    + customer.getEmail() + ".",
                customer.getEmail(),
                true,
                info.expiresInSeconds(),
                info.cooldownSeconds()
            )
        );
    }

    // --------------------------------------------------
    // CUSTOMER LOGIN - RESEND OTP
    // --------------------------------------------------

    @PostMapping("/otp/resend")
    public ResponseEntity<?> resendLoginOtp(
            @RequestBody LoginRequest request) {

        return requestLoginOtp(request);
    }

    // --------------------------------------------------
    // CUSTOMER LOGIN - VERIFY OTP
    // --------------------------------------------------

    @PostMapping("/otp/verify")
    public ResponseEntity<?> verifyLoginOtp(
            @RequestBody OtpVerifyRequest request) {

        if (request == null
                || request.email() == null
                || request.email().isBlank()
                || request.otp() == null
                || request.otp().isBlank()) {

            return ResponseEntity.badRequest().body(
                Map.of("message",
                    "Email and 6-digit verification code are required.")
            );
        }

        String email = request.email().trim().toLowerCase(Locale.ROOT);

        CustomerAccount customer = customerRepository
                .findByEmailIgnoreCase(email)
                .orElse(null);

        if (customer == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(
                Map.of("message",
                    "Customer account not found for this email.")
            );
        }

        otpService.verifyOtp(
            email,
            "CUSTOMER",
            request.otp()
        );

        String token = jwtService.generateToken(
            customer.getEmail(),
            "CUSTOMER",
            customer.getId()
        );

        return ResponseEntity.ok(
            new CustomerAuthResponse(
                "Customer login verified successfully.",
                customer.getId(),
                customer.getFullName(),
                customer.getEmail(),
                token
            )
        );
    }

    // --------------------------------------------------
    // CUSTOMER PASSWORD AUTHENTICATION
    // --------------------------------------------------

    private CustomerAccount authenticateCustomer(
            LoginRequest request) {

        if (request == null
                || request.email() == null
                || request.email().isBlank()
                || request.password() == null
                || request.password().isBlank()) {
            return null;
        }

        String email = request.email().trim().toLowerCase(Locale.ROOT);

        var customerOptional =
                customerRepository.findByEmailIgnoreCase(email);

        if (customerOptional.isEmpty()
                || !passwordEncoder.matches(
                    request.password(),
                    customerOptional.get().getPassword())) {

            return null;
        }

        return customerOptional.get();
    }
}
