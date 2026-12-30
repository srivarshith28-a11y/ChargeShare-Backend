package com.chargeshare.backend;

public interface ImageStorageService {

    record StoredImage(
            String imageUrl,
            String storageKey
    ) {}

    StoredImage uploadChargerPhoto(
            byte[] imageBytes,
            String contentType,
            String extension,
            Long chargerId
    );

    void deleteImage(String storageKey);
}
