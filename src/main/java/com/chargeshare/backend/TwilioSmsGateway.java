package com.chargeshare.backend;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;

/** Twilio Verify owns code generation, delivery and validation. */
@Service
public class TwilioSmsGateway {
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6)).build();
    private final String serviceSid;
    private final String authorization;

    public TwilioSmsGateway(
            @Value("${TWILIO_ACCOUNT_SID:}") String accountSid,
            @Value("${TWILIO_AUTH_TOKEN:}") String authToken,
            @Value("${TWILIO_VERIFY_SERVICE_SID:}") String serviceSid) {
        this.serviceSid = serviceSid.trim();
        String user = accountSid.trim();
        String token = authToken.trim();
        this.authorization = user.matches("AC[0-9a-fA-F]{32}") && !token.isEmpty()
                ? "Basic " + Base64.getEncoder().encodeToString(
                        (user + ":" + token).getBytes(StandardCharsets.UTF_8))
                : "";
    }

    public record Verification(String sid, Instant expiresAt) {}

    public Verification send(String mobile) {
        Map<String, Object> response = post("Verifications",
                "Channel=sms&To=" + encode(mobile));
        if (!"pending".equals(response.get("status"))
                || !matchesDestination(response, mobile)
                || !(response.get("sid") instanceof String sid)
                || !sid.matches("VE[0-9a-fA-F]{32}")) {
            throw unavailable();
        }
        // Use the provider's creation time so a resend does not extend an old code.
        try {
            Instant created = Instant.parse(String.valueOf(response.get("date_created")));
            return new Verification(sid, created.plusSeconds(600));
        } catch (java.time.DateTimeException e) {
            throw unavailable();
        }
    }

    public boolean approved(String mobile, String sid, String code) {
        Map<String, Object> response = post("VerificationCheck",
                "VerificationSid=" + encode(sid) + "&Code=" + encode(code));
        return "approved".equals(response.get("status"))
                && sid.equals(response.get("sid")) && matchesDestination(response, mobile);
    }

    private boolean matchesDestination(Map<String, Object> response, String mobile) {
        return serviceSid.equals(response.get("service_sid"))
                && mobile.equals(response.get("to"))
                && "sms".equalsIgnoreCase(String.valueOf(response.get("channel")));
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private Map<String, Object> post(String endpoint, String body) {
        if (authorization.isEmpty() || !serviceSid.matches("VA[0-9a-fA-F]{32}")) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "SMS is not configured. Choose email or check the backend Twilio settings.");
        }
        URI uri = URI.create("https://verify.twilio.com/v2/Services/" + serviceSid + "/" + endpoint);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(15))
                .header("Authorization", authorization)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        } catch (IOException e) {
            throw unavailable();
        }
        int status = response.statusCode();
        if (status == 429) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "SMS limit reached. Wait before trying again or choose email.");
        }
        if (status == 404 && "VerificationCheck".equals(endpoint)) {
            throw new ResponseStatusException(HttpStatus.GONE,
                    "This SMS code is no longer active. Request a new code.");
        }
        if (status < 200 || status >= 300) {
            // Do not expose provider responses, telephone numbers or credentials.
            throw unavailable();
        }
        try {
            return JsonParserFactory.getJsonParser().parseMap(response.body());
        } catch (RuntimeException e) {
            throw unavailable();
        }
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                "SMS verification is unavailable. Try email or check Twilio Verify logs.");
    }
}
