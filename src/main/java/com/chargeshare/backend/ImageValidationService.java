package com.chargeshare.backend;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Service
public class ImageValidationService {

    public static final long MAX_IMAGE_BYTES = 5L * 1024L * 1024L;

    private static final Set<String> FORBIDDEN_EXTENSIONS = Set.of(
            ".exe", ".bat", ".cmd", ".sh", ".ps1", ".js", ".mjs",
            ".msi", ".dll", ".php", ".html", ".htm", ".svg", ".jar", ".vbs"
    );

    public record ValidatedImage(
            byte[] bytes,
            String contentType,
            String extension
    ) {}

    public ValidatedImage validatePhoto(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Please choose an image file to upload."
            );
        }

        if (file.getSize() > MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Each parking photo must be 5 MB or smaller."
            );
        }

        String originalName = file.getOriginalFilename();
        if (originalName != null) {
            String lowerName = originalName.trim().toLowerCase(Locale.ROOT);
            for (String badExt : FORBIDDEN_EXTENSIONS) {
                if (lowerName.endsWith(badExt) || lowerName.contains(badExt + ".")) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Executable or script files are not allowed."
                    );
                }
            }
        }

        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Unable to read uploaded image file."
            );
        }

        if (bytes.length == 0 || bytes.length > MAX_IMAGE_BYTES) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Uploaded image must be between 1 byte and 5 MB."
            );
        }

        DetectedFormat detected = detectMagicFormat(bytes);
        if (detected == null) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Only valid JPEG, PNG, or WebP image files are accepted."
            );
        }

        String claimedType = file.getContentType() == null
                ? ""
                : file.getContentType().trim().toLowerCase(Locale.ROOT);

        if (!claimedType.isEmpty() && !detected.allowedMimeTypes.contains(claimedType)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "File content does not match its declared image type. Only JPEG, PNG, and WebP images are allowed."
            );
        }

        if (detected.verifyWithImageIo) {
            try {
                if (ImageIO.read(new ByteArrayInputStream(bytes)) == null) {
                    throw new ResponseStatusException(
                            HttpStatus.BAD_REQUEST,
                            "Uploaded file is not a valid readable image."
                    );
                }
            } catch (IOException exception) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Uploaded file is corrupted or unreadable."
                );
            }
        }

        return new ValidatedImage(bytes, detected.canonicalMimeType, detected.extension);
    }

    private DetectedFormat detectMagicFormat(byte[] bytes) {
        // JPEG: FF D8 FF
        if (bytes.length >= 3
                && (bytes[0] & 0xFF) == 0xFF
                && (bytes[1] & 0xFF) == 0xD8
                && (bytes[2] & 0xFF) == 0xFF) {
            return new DetectedFormat(
                    "image/jpeg",
                    ".jpg",
                    List.of("image/jpeg", "image/jpg"),
                    true
            );
        }

        // PNG: 89 50 4E 47 0D 0A 1A 0A
        if (bytes.length >= 8
                && (bytes[0] & 0xFF) == 0x89
                && bytes[1] == 0x50
                && bytes[2] == 0x4E
                && bytes[3] == 0x47
                && bytes[4] == 0x0D
                && bytes[5] == 0x0A
                && (bytes[6] & 0xFF) == 0x1A
                && bytes[7] == 0x0A) {
            return new DetectedFormat(
                    "image/png",
                    ".png",
                    List.of("image/png"),
                    true
            );
        }

        // WebP: RIFF....WEBP followed by VP8/VP8L/VP8X chunk
        if (bytes.length >= 16
                && bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P'
                && bytes[12] == 'V' && bytes[13] == 'P' && bytes[14] == '8') {
            return new DetectedFormat(
                    "image/webp",
                    ".webp",
                    List.of("image/webp"),
                    false
            );
        }

        return null;
    }

    private record DetectedFormat(
            String canonicalMimeType,
            String extension,
            List<String> allowedMimeTypes,
            boolean verifyWithImageIo
    ) {}
}
