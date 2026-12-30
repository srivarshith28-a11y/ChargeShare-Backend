package com.chargeshare.backend;

import org.springframework.dao.IncorrectResultSizeDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One local backend. A provider verification can belong to only one role,
 * purpose and set of credentials at a time. No raw passwords or codes are cached.
 * Email login stays in AuthController and CustomerAuthController.
 */
@RestController
@RequestMapping("/api/{scope:auth|customer-auth}")
public class SmsLoginController {
    private final HostAccountRepository hosts;
    private final CustomerAccountRepository customers;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final TwilioSmsGateway gateway;
    private final OtpService emailOtp;
    private final SignupService registrations;

    public SmsLoginController(HostAccountRepository hosts, CustomerAccountRepository customers,
            PasswordEncoder encoder, JwtService jwt, TwilioSmsGateway gateway,
            OtpService emailOtp, SignupService registrations) {
        this.hosts = hosts;
        this.customers = customers;
        this.encoder = encoder;
        this.jwt = jwt;
        this.gateway = gateway;
        this.emailOtp = emailOtp;
        this.registrations = registrations;
    }

    public record Login(String mobileNumber, String password) {}
    public record Check(String mobileNumber, String challengeId, String otp) {}
    public record Challenge(String challengeId, String destination, int expiresInSeconds,
                            int cooldownSeconds, String message) {}
    private record Account(String scope, Long id, String email, String mobile, String passwordHash) {}
    private enum Flow { SMS_LOGIN, SMS_SIGNUP, EMAIL_SIGNUP }
    private record Intent(String scope, Flow flow, Account account, SignupService.Draft draft) {
        String key() {
            return switch (flow) {
                case EMAIL_SIGNUP -> scope + ":" + draft.email();
                case SMS_SIGNUP -> draft.mobile();
                case SMS_LOGIN -> account.mobile();
            };
        }
    }
    private record Pending(Intent intent, String challengeId, String sid, Instant expiresAt) {}
    private static final class Window {
        final ArrayDeque<Instant> sends = new ArrayDeque<>();
        Pending pending;
        int attempts;
        boolean busy;
    }
    // Protect the in-memory state, never hold the lock while contacting providers.
    private final Map<String, Window> windows = new HashMap<>();
    private final ArrayDeque<Instant> smsSends = new ArrayDeque<>();
    private final ArrayDeque<Instant> mailSends = new ArrayDeque<>();

    @PostMapping({"/sms/otp/request", "/sms/otp/resend"})
    public Challenge send(@PathVariable("scope") String scope, @RequestBody Login login) {
        if (login == null || login.password() == null || login.password().isBlank()
                || login.password().length() > 256) throw invalidLogin();
        String phone = normalized(login.mobileNumber());
        Account account = account(scope, phone);
        if (!encoder.matches(login.password(), account.passwordHash())) throw invalidLogin();
        return issue(new Intent(scope, Flow.SMS_LOGIN, account, null), null);
    }

    @PostMapping("/signup/sms/otp/request")
    public Challenge smsSignup(@PathVariable("scope") String scope, @RequestBody SignupService.Form form) {
        return signup(scope, form, Flow.SMS_SIGNUP);
    }

    @PostMapping("/signup/otp/request")
    public Challenge emailSignup(@PathVariable("scope") String scope, @RequestBody SignupService.Form form) {
        return signup(scope, form, Flow.EMAIL_SIGNUP);
    }

    private Challenge signup(String scope, SignupService.Form form, Flow flow) {
        String role = switch (scope) {
            case "auth" -> "HOST";
            case "customer-auth" -> "CUSTOMER";
            default -> throw invalidLogin();
        };
        return issue(new Intent(scope, flow, null, registrations.prepare(role, form)), null);
    }

    @PostMapping("/signup/sms/otp/resend")
    public Challenge resendSms(@PathVariable("scope") String scope, @RequestBody Check request) {
        return resend(scope, request, Flow.SMS_SIGNUP);
    }

    @PostMapping("/signup/otp/resend")
    public Challenge resendEmail(@PathVariable("scope") String scope, @RequestBody Check request) {
        return resend(scope, request, Flow.EMAIL_SIGNUP);
    }

    private Challenge resend(String scope, Check request, Flow flow) {
        Pending previous;
        synchronized (windows) {
            previous = lookup(scope, request, flow).pending;
        }
        var draft = previous.intent().draft();
        registrations.available(draft.role(), draft.email(), draft.mobile());
        return issue(previous.intent(), previous);
    }

    // Twilio can reuse a code within its validity window. Reject a different
    // operation on the same phone until the original is verified or expires.
    private boolean compatible(Intent old, Intent next) {
        if (old.flow() != next.flow() || !old.scope().equals(next.scope())) return false;
        if (old.flow() == Flow.SMS_LOGIN) return old.account().equals(next.account());
        var a = old.draft();
        var b = next.draft();
        return a.email().equals(b.email()) && a.mobile().equals(b.mobile()) && a.name().equals(b.name());
    }

    private Challenge issue(Intent intent, Pending previous) {
        boolean email = intent.flow() == Flow.EMAIL_SIGNUP;
        String key = intent.key();
        Window window;
        synchronized (windows) {
            Instant now = Instant.now();
            Instant cutoff = now.minusSeconds(900);
            windows.values().removeIf(w -> !w.busy && (w.sends.isEmpty()
                    || !w.sends.getLast().isAfter(cutoff)));
            var sends = email ? mailSends : smsSends;
            prune(sends, cutoff);
            if (sends.size() >= 30) throw limited();
            window = windows.computeIfAbsent(key, ignored -> new Window());
            if (previous != null && window.pending != previous) throw expired();
            prune(window.sends, cutoff);
            if (window.busy || window.sends.size() >= 5) throw limited();
            if (!window.sends.isEmpty() && window.sends.getLast().plusSeconds(60).isAfter(now)) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                        "Wait 60 seconds between requests for this destination.");
            }
            if (!email && window.pending != null && window.pending.expiresAt().isAfter(now)) {
                if (!compatible(window.pending.intent(), intent)) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT,
                            "A different SMS verification is active. Complete it, wait for expiry or choose email.");
                }
                if (window.attempts >= 5) throw limited();
            }
            window.busy = true;
            window.sends.addLast(now);
            sends.addLast(now);
        }

        try {
            String sid;
            Instant expiry;
            String destination;
            if (email) {
                var draft = intent.draft();
                var start = Instant.now();
                var info = emailOtp.requestOtp(draft.email(), draft.role() + "_SIGNUP", draft.name());
                expiry = start.plusSeconds(info.expiresInSeconds());
                sid = UUID.randomUUID().toString();
                destination = draft.email();
            } else {
                var verification = gateway.send(key);
                sid = verification.sid();
                expiry = verification.expiresAt();
                destination = "+91 ******" + key.substring(key.length() - 4);
            }
            synchronized (windows) {
                int seconds = (int) Math.min(email ? 300 : 600,
                        expiry.getEpochSecond() - Instant.now().getEpochSecond());
                if (seconds <= 0) throw expired();
                if (window.pending == null || !sid.equals(window.pending.sid())) window.attempts = 0;
                String id = UUID.randomUUID().toString();
                window.pending = new Pending(intent, id, sid, expiry);
                return new Challenge(id, destination, seconds, 60,
                        email ? "Check your inbox for the signup code." : "Check your phone for the SMS code.");
            }
        } finally {
            synchronized (windows) { window.busy = false; }
        }
    }

    @PostMapping("/sms/otp/verify")
    public Map<String, Object> verify(@PathVariable("scope") String scope, @RequestBody Check request) {
        return check(scope, request, Flow.SMS_LOGIN);
    }

    @PostMapping("/signup/sms/otp/verify")
    public Map<String, Object> verifySmsSignup(@PathVariable("scope") String scope, @RequestBody Check request) {
        return check(scope, request, Flow.SMS_SIGNUP);
    }

    @PostMapping("/signup/otp/verify")
    public Map<String, Object> verifyEmailSignup(@PathVariable("scope") String scope, @RequestBody Check request) {
        return check(scope, request, Flow.EMAIL_SIGNUP);
    }

    // Bounded scan over at most 60 windows. Caller holds the windows lock.
    private Window lookup(String scope, Check request, Flow flow) {
        if (request == null || request.challengeId() == null) throw expired();
        for (Window window : windows.values()) {
            Pending p = window.pending;
            if (p != null && p.challengeId().equals(request.challengeId())
                    && p.intent().scope().equals(scope) && p.intent().flow() == flow) return window;
        }
        throw expired();
    }

    private Map<String,Object> check(String scope, Check request, Flow flow) {
        if (request == null || request.otp() == null || !request.otp().matches("[0-9]{6}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter the six-digit code.");
        }
        Window window;
        Pending challenge;
        synchronized (windows) {
            window = lookup(scope, request, flow);
            challenge = window.pending;
            if (flow == Flow.SMS_LOGIN && !challenge.intent().key().equals(normalized(request.mobileNumber()))) {
                throw expired();
            }
            if (!challenge.expiresAt().isAfter(Instant.now())) throw expired();
            if (window.busy || window.attempts >= 5) throw limited();
            window.busy = true;
            window.attempts++;
        }
        try {
            var intent = challenge.intent();
            var draft = intent.draft();
            if (flow == Flow.EMAIL_SIGNUP) {
                emailOtp.verifyOtp(draft.email(), draft.role() + "_SIGNUP", request.otp());
            } else if (!gateway.approved(intent.key(), challenge.sid(), request.otp())) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Incorrect or expired SMS code.");
            }
            synchronized (windows) { window.pending = null; }
            if (!challenge.expiresAt().isAfter(Instant.now())) throw expired();
            if (draft != null) return registrations.create(draft, flow == Flow.SMS_SIGNUP ? "SMS" : "EMAIL");
            // Recheck the identity, credentials and registered number before minting a JWT.
            if ("auth".equals(scope)) {
                HostAccount host = hosts.findById(intent.account().id()).orElseThrow(SmsLoginController::expired);
                if (!intent.account().equals(hostIdentity(host))) throw expired();
                return Map.of("message", "Host login verified.", "hostId", host.getId(),
                        "fullName", host.getFullName(), "email", host.getEmail(),
                        "mobileNumber", host.getMobileNumber(), "token", jwt.generateToken(host));
            }
            CustomerAccount customer = customers.findById(intent.account().id())
                    .orElseThrow(SmsLoginController::expired);
            if (!intent.account().equals(customerIdentity(customer))) throw expired();
            return Map.of("message", "Customer login verified.", "customerId", customer.getId(),
                    "fullName", customer.getFullName(), "email", customer.getEmail(),
                    "mobileNumber", customer.getMobileNumber(),
                    "token", jwt.generateToken(customer.getEmail(), "CUSTOMER", customer.getId()));
        } finally {
            synchronized (windows) { window.busy = false; }
        }
    }

    private Account account(String scope, String phone) {
        try {
            if ("auth".equals(scope)) {
                return hosts.findByMobileNumber(phone).map(this::hostIdentity)
                        .orElseThrow(SmsLoginController::invalidLogin);
            }
            if ("customer-auth".equals(scope)) {
                return customers.findByMobileNumber(phone).map(this::customerIdentity)
                        .orElseThrow(SmsLoginController::invalidLogin);
            }
            throw invalidLogin();
        } catch (IncorrectResultSizeDataAccessException duplicate) {
            // Legacy hosts may share a number. Never select one arbitrarily.
            throw invalidLogin();
        }
    }

    private Account hostIdentity(HostAccount host) {
        return new Account("auth", host.getId(), host.getEmail(), host.getMobileNumber(), host.getPassword());
    }
    private Account customerIdentity(CustomerAccount customer) {
        return new Account("customer-auth", customer.getId(), customer.getEmail(),
                customer.getMobileNumber(), customer.getPassword());
    }
    private static void prune(ArrayDeque<Instant> queue, Instant cutoff) {
        while (!queue.isEmpty() && !queue.getFirst().isAfter(cutoff)) queue.removeFirst();
    }
    private static String normalized(String raw) {
        if (raw == null || raw.length() > 24) throw invalidLogin();
        return PhoneNumberUtil.normalizeIndianMobile(raw);
    }
    private static ResponseStatusException invalidLogin() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid mobile number or password.");
    }
    private static ResponseStatusException expired() {
        return new ResponseStatusException(HttpStatus.GONE, "Verification expired or replaced. Please start again.");
    }
    private static ResponseStatusException limited() {
        return new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                "Verification limit reached. Please try again later.");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, String>> error(ResponseStatusException exception) {
        return ResponseEntity.status(exception.getStatusCode())
                .body(Map.of("message", exception.getReason() == null
                        ? "Unable to complete verification." : exception.getReason()));
    }
}
