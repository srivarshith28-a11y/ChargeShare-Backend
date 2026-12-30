package com.chargeshare.backend;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/host/profile")
@CrossOrigin(origins = {
    "http://localhost:5173",
    "http://localhost:5174",
    "http://localhost:5175",
    "http://localhost:5176",
    "https://charge-share-frontend.vercel.app"
})
public class HostProfileController {

    private final HostAccountRepository hostAccountRepository;

    public HostProfileController(HostAccountRepository hostAccountRepository) {
        this.hostAccountRepository = hostAccountRepository;
    }

    public record UpdateProfileRequest(
        @NotBlank @Size(max = 100) String fullName,
        @NotBlank @Size(max = 20) String mobileNumber
    ) {}

    @GetMapping
    public ResponseEntity<?> getProfile(Authentication authentication) {
        HostAccount host = requireHost(authentication);
        return ResponseEntity.ok(toProfileMap(host, null));
    }

    @PutMapping
    public ResponseEntity<?> updateProfile(
            @Valid @RequestBody UpdateProfileRequest request,
            Authentication authentication) {

        HostAccount host = requireHost(authentication);
        String normalizedMobile = PhoneNumberUtil.normalizeIndianMobile(
                request.mobileNumber()
        );

        host.setFullName(request.fullName().trim());
        host.setMobileNumber(normalizedMobile);
        HostAccount saved = hostAccountRepository.save(host);

        return ResponseEntity.ok(
                toProfileMap(saved, "Host profile updated successfully.")
        );
    }

    private HostAccount requireHost(Authentication authentication) {
        boolean isHost = authentication != null
                && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                    .anyMatch(a -> "ROLE_HOST".equals(a.getAuthority()));

        if (!isHost) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Only logged-in hosts can access host profile."
            );
        }

        return hostAccountRepository.findByEmailIgnoreCase(authentication.getName())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED,
                        "Host account not found. Please log in again."
                ));
    }

    private Map<String, Object> toProfileMap(HostAccount host, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (message != null) {
            body.put("message", message);
        }
        body.put("hostId", host.getId());
        body.put("fullName", host.getFullName());
        body.put("email", host.getEmail());
        body.put("mobileNumber", host.getMobileNumber());
        return body;
    }
}
