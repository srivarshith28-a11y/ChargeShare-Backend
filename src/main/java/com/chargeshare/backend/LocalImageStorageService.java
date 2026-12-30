package com.chargeshare.backend;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;

@Service
@ConditionalOnProperty(
        name = "chargeshare.image-storage.provider",
        havingValue = "local"
)
public class LocalImageStorageService implements ImageStorageService {

    private final Path photoDir;

    public LocalImageStorageService(
            @Value("${chargeshare.upload-dir:uploads}") String uploadDir) {
        this.photoDir = Paths.get(uploadDir, "charger-photos")
                .toAbsolutePath()
                .normalize();
    }

    @Override
    public StoredImage uploadChargerPhoto(
            byte[] imageBytes,
            String contentType,
            String extension,
            Long chargerId) {

        String filename = "charger-" + chargerId + "-" + UUID.randomUUID() + extension;
        Path destination = photoDir.resolve(filename).normalize();
        if (!destination.startsWith(photoDir)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid storage path.");
        }

        try {
            Files.createDirectories(photoDir);
            Files.write(destination, imageBytes);
            return new StoredImage("/charger-photos/" + filename, filename);
        } catch (IOException exception) {
            throw new ResponseStatusException(
                    HttpStatus.INTERNAL_SERVER_ERROR,
                    "Unable to save parking photo locally."
            );
        }
    }

    @Override
    public void deleteImage(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            return;
        }
        Path target = photoDir.resolve(storageKey).normalize();
        if (!target.startsWith(photoDir)) {
            return;
        }
        try {
            Files.deleteIfExists(target);
        } catch (IOException ignored) {
        }
    }
}
