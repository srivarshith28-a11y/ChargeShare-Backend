package com.chargeshare.backend;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.regex.Pattern;

public final class PhoneNumberUtil {

    private static final Pattern INDIAN_TEN_DIGIT_PATTERN =
            Pattern.compile("^[6-9][0-9]{9}$");

    private PhoneNumberUtil() {
    }

    public static String normalizeIndianMobile(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Mobile number is required."
            );
        }

        String cleaned = raw.trim().replaceAll("[\\s\\-()]", "");
        String tenDigits;

        if (cleaned.startsWith("+91")) {
            tenDigits = cleaned.substring(3);
        } else if (cleaned.startsWith("91") && cleaned.length() == 12) {
            tenDigits = cleaned.substring(2);
        } else if (cleaned.startsWith("0") && cleaned.length() == 11) {
            tenDigits = cleaned.substring(1);
        } else {
            tenDigits = cleaned;
        }

        if (!INDIAN_TEN_DIGIT_PATTERN.matcher(tenDigits).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Enter a valid 10-digit Indian mobile number (e.g. +919876543210)."
            );
        }

        return "+91" + tenDigits;
    }
}
