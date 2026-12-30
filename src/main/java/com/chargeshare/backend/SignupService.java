package com.chargeshare.backend;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class SignupService {
    private final HostAccountRepository hosts;
    private final CustomerAccountRepository customers;
    private final JwtService jwt;
    private final PasswordEncoder encoder;
    private static final Pattern EMAIL = Pattern.compile(
            "^[a-z0-9._%+-]{1,64}@(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    public SignupService(HostAccountRepository hosts, CustomerAccountRepository customers,
                         JwtService jwt, PasswordEncoder encoder) {
        this.hosts = hosts;
        this.customers = customers;
        this.jwt = jwt;
        this.encoder = encoder;
    }

    public record Form(String fullName, String email, String mobileNumber, String password) {}
    public record Draft(String role, String name, String email, String mobile, String passwordHash) {}

    public Draft prepare(String role, Form form) {
        if (form == null || form.fullName() == null || form.fullName().isBlank()
                || form.fullName().trim().length() > 100 || form.email() == null
                || form.mobileNumber() == null || form.mobileNumber().length() > 20
                || form.password() == null || form.password().isBlank() || form.password().length() < 8
                || form.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Check your name and contact details. Passwords need at least 8 characters and at most 72 UTF-8 bytes.");
        }
        String email = form.email().trim().toLowerCase(Locale.ROOT);
        if (email.length() > ("CUSTOMER".equals(role) ? 150 : 255)
                || !EMAIL.matcher(email).matches() || email.startsWith(".")
                || email.contains(".@") || email.contains("..")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a valid email address.");
        }
        String phone = PhoneNumberUtil.normalizeIndianMobile(form.mobileNumber());
        available(role, email, phone);
        return new Draft(role, form.fullName().trim(), email, phone, encoder.encode(form.password()));
    }

    void available(String role, String email, String phone) {
        boolean taken = switch (role) {
            case "HOST" -> hosts.existsByEmailIgnoreCase(email) || hosts.existsByMobileNumber(phone);
            case "CUSTOMER" -> customers.existsByEmailIgnoreCase(email) || customers.existsByMobileNumber(phone);
            default -> throw new IllegalArgumentException("Unknown account role");
        };
        if (taken) throw conflict();
    }

    // Both channels use this lock. Repository saveAndFlush finishes before the next local signup.
    public synchronized Map<String,Object> create(Draft draft, String channel) {
        available(draft.role(), draft.email(), draft.mobile());
        String message = "Account created. " + ("SMS".equals(channel) ? "Mobile number" : "Email address") + " verified.";
        try {
            if ("HOST".equals(draft.role())) {
                HostAccount host = new HostAccount(draft.name(), draft.email(), draft.passwordHash(), draft.mobile());
                host.setSignupChannel(channel);
                host = hosts.saveAndFlush(host);
                return Map.of("message", message, "hostId", host.getId(), "fullName", host.getFullName(),
                        "email", host.getEmail(), "mobileNumber", host.getMobileNumber(),
                        "token", jwt.generateToken(host));
            }
            CustomerAccount customer = new CustomerAccount(draft.name(), draft.email(), draft.passwordHash());
            customer.setMobileNumber(draft.mobile());
            customer.setSignupChannel(channel);
            customer = customers.saveAndFlush(customer);
            return Map.of("message", message, "customerId", customer.getId(), "fullName", customer.getFullName(),
                    "email", customer.getEmail(), "mobileNumber", customer.getMobileNumber(),
                    "token", jwt.generateToken(customer.getEmail(), "CUSTOMER", customer.getId()));
        } catch (DataIntegrityViolationException e) {
            throw conflict();
        }
    }

    private static ResponseStatusException conflict() {
        return new ResponseStatusException(HttpStatus.CONFLICT,
                "This email or mobile number is already registered for that role. Try logging in.");
    }
}
