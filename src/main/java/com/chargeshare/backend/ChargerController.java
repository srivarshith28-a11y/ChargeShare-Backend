package com.chargeshare.backend;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/chargers")
@CrossOrigin(origins = {
    "http://localhost:5173",
    "http://localhost:5174",
    "http://localhost:5175",
    "http://localhost:5176",
    "https://charge-share-frontend.vercel.app"
})
public class ChargerController {

    private static final long MAX_QR_SIZE = 5 * 1024 * 1024;
    private static final int MAX_PHOTOS_PER_CHARGER = 6;

    private static final Path QR_UPLOAD_DIR =
            Paths.get("uploads", "payment-qr")
                    .toAbsolutePath()
                    .normalize();

    private final ChargerRepository chargerRepository;
    private final ChargerPhotoRepository chargerPhotoRepository;
    private final ImageValidationService imageValidationService;
    private final ImageStorageService imageStorageService;

    public ChargerController(
            ChargerRepository chargerRepository,
            ChargerPhotoRepository chargerPhotoRepository,
            ImageValidationService imageValidationService,
            ImageStorageService imageStorageService) {
        this.chargerRepository = chargerRepository;
        this.chargerPhotoRepository = chargerPhotoRepository;
        this.imageValidationService = imageValidationService;
        this.imageStorageService = imageStorageService;
    }

    private boolean isLoggedInHost(Authentication authentication) {
        return authentication != null
                && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                    .anyMatch(authority ->
                        "ROLE_HOST".equals(authority.getAuthority()));
    }

    private boolean isLoggedInCustomer(Authentication authentication) {
        return authentication != null
                && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                    .anyMatch(authority ->
                        "ROLE_CUSTOMER".equals(authority.getAuthority()));
    }

    @GetMapping("/connectors")
    public List<Map<String, String>> getConnectorOptions() {
        return ConnectorType.allOptions();
    }

    // Search available chargers publicly (never exposes host contact information).
    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<?> searchChargers(
            @RequestParam String city,
            @RequestParam String vehicleType,
            @RequestParam(required = false) String connectorType) {

        String trimmedCity = city == null ? "" : city.trim();
        String trimmedVehicleType = vehicleType == null
                ? ""
                : vehicleType.trim().toLowerCase(Locale.ROOT);

        if (trimmedCity.isEmpty() || trimmedVehicleType.isEmpty()) {
            return ResponseEntity.ok(List.of());
        }

        ConnectorType connectorFilter = null;
        if (connectorType != null && !connectorType.isBlank()) {
            try {
                connectorFilter = ConnectorType.fromValue(connectorType);
            } catch (IllegalArgumentException exception) {
                return ResponseEntity.badRequest()
                        .body(Map.of("error", exception.getMessage()));
            }
        }

        List<Charger> chargers = chargerRepository.searchAvailableChargers(
                trimmedCity,
                trimmedVehicleType,
                connectorFilter
        );

        return ResponseEntity.ok(toResponses(chargers, false));
    }

    // Charger details: exposes host contact information ONLY to logged-in customers or owning host.
    @GetMapping("/{chargerId:[0-9]+}")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getChargerDetails(
            @PathVariable Long chargerId,
            Authentication authentication) {

        if (chargerId == null || chargerId <= 0) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "A valid charger ID is required."));
        }

        Charger charger = chargerRepository.findByIdWithHost(chargerId).orElse(null);
        if (charger == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Charger not found."));
        }

        boolean isOwningHost = isLoggedInHost(authentication)
                && charger.getHost() != null
                && charger.getHost().getEmail() != null
                && charger.getHost().getEmail().equalsIgnoreCase(authentication.getName());

        boolean includeHostContact = isLoggedInCustomer(authentication) || isOwningHost;

        List<ChargerPhoto> photos = chargerPhotoRepository
                .findByChargerIdOrderByDisplayOrderAscIdAsc(chargerId);

        return ResponseEntity.ok(
                ChargerResponse.fromCharger(charger, photos, includeHostContact)
        );
    }

    // Return only chargers owned by the logged-in host.
    @GetMapping("/mine")
    @Transactional(readOnly = true)
    public ResponseEntity<?> getMyChargers(
            Authentication authentication) {

        if (!isLoggedInHost(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of(
                        "error",
                        "Only logged-in hosts can access their chargers."
                    ));
        }

        String hostEmail = authentication.getName();
        List<Charger> chargers = chargerRepository.findByHostEmailWithHost(hostEmail);

        return ResponseEntity.ok(toResponses(chargers, true));
    }

    // Upload one or more parking area photos for a host-owned charger.
    @PostMapping(
        value = "/{chargerId:[0-9]+}/photos",
        consumes = "multipart/form-data"
    )
    @Transactional
    public ResponseEntity<?> uploadChargerPhotos(
            @PathVariable Long chargerId,
            @RequestParam("files") List<MultipartFile> files,
            Authentication authentication) {

        if (!isLoggedInHost(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Only logged-in hosts can upload parking photos."));
        }

        if (chargerId == null || chargerId <= 0) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "A valid charger ID is required."));
        }

        Charger charger = chargerRepository.findByIdWithHost(chargerId).orElse(null);
        if (charger == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Charger not found."));
        }

        if (charger.getHost() == null
                || !charger.getHost().getEmail().equalsIgnoreCase(authentication.getName())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "You can only upload photos for your own charger."));
        }

        if (files == null || files.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Please select at least one JPEG, PNG, or WebP photo."));
        }

        long existingCount = chargerPhotoRepository.countByChargerId(chargerId);
        if (existingCount + files.size() > MAX_PHOTOS_PER_CHARGER) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                        "error",
                        "You can upload up to " + MAX_PHOTOS_PER_CHARGER + " parking photos per charger."
                    ));
        }

        // Validate every file before storing any of them.
        List<ImageValidationService.ValidatedImage> validatedImages = new ArrayList<>();
        for (MultipartFile file : files) {
            validatedImages.add(imageValidationService.validatePhoto(file));
        }

        List<ChargerPhoto> existingPhotos = chargerPhotoRepository
                .findByChargerIdOrderByDisplayOrderAscIdAsc(chargerId);
        int nextOrder = existingPhotos.isEmpty()
                ? 0
                : existingPhotos.get(existingPhotos.size() - 1).getDisplayOrder() + 1;

        List<ChargerPhoto> savedPhotos = new ArrayList<>();
        for (ImageValidationService.ValidatedImage validated : validatedImages) {
            ImageStorageService.StoredImage stored = imageStorageService.uploadChargerPhoto(
                    validated.bytes(),
                    validated.contentType(),
                    validated.extension(),
                    chargerId
            );
            ChargerPhoto photo = new ChargerPhoto(
                    charger,
                    stored.imageUrl(),
                    stored.storageKey(),
                    nextOrder++
            );
            savedPhotos.add(chargerPhotoRepository.save(photo));
        }

        List<ChargerPhoto> allPhotos = chargerPhotoRepository
                .findByChargerIdOrderByDisplayOrderAscIdAsc(chargerId);
        List<ChargerResponse.PhotoItem> photoItems = allPhotos.stream()
                .map(p -> new ChargerResponse.PhotoItem(
                        p.getId(), p.getImageUrl(), p.getDisplayOrder()
                ))
                .toList();

        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "message", savedPhotos.size() + " parking photo(s) uploaded successfully.",
                "chargerId", chargerId,
                "photos", photoItems
        ));
    }

    // Delete a single parking area photo owned by the host.
    @DeleteMapping("/{chargerId:[0-9]+}/photos/{photoId:[0-9]+}")
    @Transactional
    public ResponseEntity<?> deleteChargerPhoto(
            @PathVariable Long chargerId,
            @PathVariable Long photoId,
            Authentication authentication) {

        if (!isLoggedInHost(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "Only logged-in hosts can delete parking photos."));
        }

        Charger charger = chargerRepository.findByIdWithHost(chargerId).orElse(null);
        if (charger == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Charger not found."));
        }

        if (charger.getHost() == null
                || !charger.getHost().getEmail().equalsIgnoreCase(authentication.getName())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "You can only delete photos for your own charger."));
        }

        ChargerPhoto photo = chargerPhotoRepository
                .findByIdAndChargerId(photoId, chargerId)
                .orElse(null);
        if (photo == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Photo not found for this charger."));
        }

        String storageKey = photo.getStorageKey();
        chargerPhotoRepository.delete(photo);
        imageStorageService.deleteImage(storageKey);

        List<ChargerResponse.PhotoItem> remaining = chargerPhotoRepository
                .findByChargerIdOrderByDisplayOrderAscIdAsc(chargerId)
                .stream()
                .map(p -> new ChargerResponse.PhotoItem(
                        p.getId(), p.getImageUrl(), p.getDisplayOrder()
                ))
                .toList();

        return ResponseEntity.ok(Map.of(
                "message", "Parking photo deleted successfully.",
                "chargerId", chargerId,
                "photos", remaining
        ));
    }

    // Upload or replace the payment QR image for a host-owned charger.
    @PostMapping(
        value = "/{chargerId}/payment-qr",
        consumes = "multipart/form-data"
    )
    @Transactional
    public ResponseEntity<?> uploadPaymentQr(
            @PathVariable Long chargerId,
            @RequestParam("file") MultipartFile file,
            Authentication authentication) {

        if (!isLoggedInHost(authentication)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of(
                        "error",
                        "Only logged-in hosts can upload payment QR codes."
                    ));
        }

        if (chargerId == null || chargerId <= 0) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                        "error",
                        "A valid charger ID is required."
                    ));
        }

        Charger charger = chargerRepository.findById(chargerId)
                .orElse(null);

        if (charger == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "Charger not found."));
        }

        if (charger.getHost() == null
                || !charger.getHost().getEmail()
                    .equalsIgnoreCase(authentication.getName())) {

            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of(
                        "error",
                        "You can only upload a QR code for your own charger."
                    ));
        }

        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                        "error",
                        "Please select a QR image."
                    ));
        }

        if (file.getSize() > MAX_QR_SIZE) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                        "error",
                        "QR image must be 5 MB or smaller."
                    ));
        }

        String contentType = file.getContentType();

        Map<String, String> allowedTypes = Map.of(
                "image/png", ".png",
                "image/jpeg", ".jpg"
        );

        if (contentType == null
                || !allowedTypes.containsKey(contentType)) {
            return ResponseEntity.badRequest()
                    .body(Map.of(
                        "error",
                        "Only PNG and JPEG QR images are allowed."
                    ));
        }

        String filename = UUID.randomUUID()
                + allowedTypes.get(contentType);

        Path destination = QR_UPLOAD_DIR.resolve(filename).normalize();

        if (!destination.startsWith(QR_UPLOAD_DIR)) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "Invalid file path."));
        }

        try {
            Files.createDirectories(QR_UPLOAD_DIR);

            try (var inputStream = file.getInputStream()) {
                Files.copy(
                        inputStream,
                        destination,
                        StandardCopyOption.REPLACE_EXISTING
                );
            }

            String qrPath = "/payment-qr/" + filename;
            charger.setPaymentQrPath(qrPath);
            chargerRepository.save(charger);

            return ResponseEntity.ok(Map.of(
                    "message", "Payment QR uploaded successfully.",
                    "chargerId", charger.getId().toString(),
                    "paymentQrPath", qrPath
            ));

        } catch (IOException exception) {
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Map.of(
                        "error",
                        "Unable to save the QR image."
                    ));
        }
    }

    private List<ChargerResponse> toResponses(
            List<Charger> chargers,
            boolean includeHostContact) {

        if (chargers.isEmpty()) {
            return List.of();
        }

        List<Long> chargerIds = chargers.stream().map(Charger::getId).toList();
        Map<Long, List<ChargerPhoto>> photosByChargerId = new LinkedHashMap<>();
        for (ChargerPhoto photo : chargerPhotoRepository
                .findByChargerIdInOrderByDisplayOrderAscIdAsc(chargerIds)) {
            photosByChargerId
                    .computeIfAbsent(photo.getCharger().getId(), ignored -> new ArrayList<>())
                    .add(photo);
        }

        return chargers.stream()
                .map(charger -> ChargerResponse.fromCharger(
                        charger,
                        photosByChargerId.getOrDefault(charger.getId(), List.of()),
                        includeHostContact
                ))
                .toList();
    }
}
