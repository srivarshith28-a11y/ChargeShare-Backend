package com.chargeshare.backend;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.json.JsonParserFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

@Service
@ConditionalOnProperty(
        name = "chargeshare.image-storage.provider",
        havingValue = "cloudinary",
        matchIfMissing = true
)
public class CloudinaryImageStorageService implements ImageStorageService {

    private static final Logger log = LoggerFactory.getLogger(CloudinaryImageStorageService.class);

    private final String cloudName;
    private final String apiKey;
    private final String apiSecret;
    private final String baseFolder;
    private final HttpClient httpClient = HttpClient.newHttpClient();

    public CloudinaryImageStorageService(
            @Value("${chargeshare.cloudinary.cloud-name:}") String cloudName,
            @Value("${chargeshare.cloudinary.api-key:}") String apiKey,
            @Value("${chargeshare.cloudinary.api-secret:}") String apiSecret,
            @Value("${chargeshare.cloudinary.folder:chargeshare/chargers}") String baseFolder) {
        this.cloudName = cloudName == null ? "" : cloudName.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.apiSecret = apiSecret == null ? "" : apiSecret.trim();
        this.baseFolder = baseFolder == null || baseFolder.isBlank()
                ? "chargeshare/chargers"
                : baseFolder.trim();
    }

    @Override
    public StoredImage uploadChargerPhoto(
            byte[] imageBytes,
            String contentType,
            String extension,
            Long chargerId) {

        ensureConfigured();

        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        String folder = baseFolder + "/charger-" + chargerId;
        String publicId = UUID.randomUUID().toString();

        TreeMap<String, String> paramsToSign = new TreeMap<>();
        paramsToSign.put("folder", folder);
        paramsToSign.put("public_id", publicId);
        paramsToSign.put("timestamp", timestamp);

        String signature = sign(paramsToSign);
        String boundary = "----ChargeShareBoundary" + UUID.randomUUID();
        byte[] body = buildMultipartBody(
                boundary,
                Map.of(
                        "api_key", apiKey,
                        "folder", folder,
                        "public_id", publicId,
                        "timestamp", timestamp,
                        "signature", signature
                ),
                "photo" + extension,
                contentType,
                imageBytes
        );

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.cloudinary.com/v1_1/" + cloudName + "/image/upload"))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();

        try {
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString()
            );

            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.error("Cloudinary upload failed with status={}", response.statusCode());
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Failed to upload image to persistent cloud storage."
                );
            }

            Map<String, Object> parsed = JsonParserFactory.getJsonParser()
                    .parseMap(response.body());
            String secureUrl = String.valueOf(parsed.getOrDefault("secure_url", ""));
            String storedPublicId = String.valueOf(parsed.getOrDefault("public_id", ""));

            if (secureUrl.isBlank() || storedPublicId.isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Image storage returned an incomplete response."
                );
            }

            return new StoredImage(secureUrl, storedPublicId);
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Unable to reach persistent image storage."
            );
        }
    }

    @Override
    public void deleteImage(String storageKey) {
        if (storageKey == null || storageKey.isBlank() || !isConfigured()) {
            return;
        }

        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        TreeMap<String, String> paramsToSign = new TreeMap<>();
        paramsToSign.put("public_id", storageKey);
        paramsToSign.put("timestamp", timestamp);
        String signature = sign(paramsToSign);

        String formBody = "public_id=" + urlEncode(storageKey)
                + "&timestamp=" + urlEncode(timestamp)
                + "&api_key=" + urlEncode(apiKey)
                + "&signature=" + urlEncode(signature);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.cloudinary.com/v1_1/" + cloudName + "/image/destroy"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(formBody))
                .build();

        try {
            httpClient.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException | InterruptedException exception) {
            if (exception instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.warn("Could not delete Cloudinary image key={}", storageKey);
        }
    }

    private boolean isConfigured() {
        return !cloudName.isBlank() && !apiKey.isBlank() && !apiSecret.isBlank();
    }

    private void ensureConfigured() {
        if (!isConfigured()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Persistent image storage is not configured. Set CLOUDINARY_CLOUD_NAME, CLOUDINARY_API_KEY, and CLOUDINARY_API_SECRET."
            );
        }
    }

    private String sign(TreeMap<String, String> sortedParams) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : sortedParams.entrySet()) {
            if (!sb.isEmpty()) {
                sb.append('&');
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue());
        }
        sb.append(apiSecret);

        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-1 unavailable", exception);
        }
    }

    private byte[] buildMultipartBody(
            String boundary,
            Map<String, String> fields,
            String filename,
            String contentType,
            byte[] fileBytes) {

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            for (Map.Entry<String, String> entry : fields.entrySet()) {
                String partHeader = "--" + boundary + "\r\n"
                        + "Content-Disposition: form-data; name=\"" + entry.getKey() + "\"\r\n\r\n"
                        + entry.getValue() + "\r\n";
                out.write(partHeader.getBytes(StandardCharsets.UTF_8));
            }

            String fileHeader = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                    + "Content-Type: " + contentType + "\r\n\r\n";
            out.write(fileHeader.getBytes(StandardCharsets.UTF_8));
            out.write(fileBytes);
            out.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            return out.toByteArray();
        } catch (IOException exception) {
            throw new IllegalStateException("Failed to build multipart request", exception);
        }
    }

    private String urlEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
