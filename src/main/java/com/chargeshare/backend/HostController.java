package com.chargeshare.backend;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@RestController
@RequestMapping("/api/chargers")
@CrossOrigin(origins = {
    "http://localhost:5173",
    "http://localhost:5174",
    "http://localhost:5175",
    "http://localhost:5176",
    "https://charge-share-frontend.vercel.app"
})
public class HostController {

    private static final double MIN_POWER_KW = 0.5;
    private static final double MAX_POWER_KW = 350.0;

    private final ChargerRepository chargerRepository;
    private final HostAccountRepository hostAccountRepository;
    private final ChargerPhotoRepository chargerPhotoRepository;

    public HostController(
            ChargerRepository chargerRepository,
            HostAccountRepository hostAccountRepository,
            ChargerPhotoRepository chargerPhotoRepository) {
        this.chargerRepository = chargerRepository;
        this.hostAccountRepository = hostAccountRepository;
        this.chargerPhotoRepository = chargerPhotoRepository;
    }

    public record ChargerRequest(
        @NotBlank String name,
        @NotBlank String city,
        @NotBlank String address,
        @NotBlank String vehicleType,
        @NotNull @Min(1) Double pricePerHour,
        Double latitude,
        Double longitude,
        Double powerOutputValue,
        String powerOutputUnit,
        Double powerOutputKw,
        List<String> connectorTypes,
        Boolean available
    ) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ChargerResponse registerCharger(
            @Valid @RequestBody ChargerRequest request,
            Authentication authentication) {

        HostAccount host = requireHostAccount(authentication);

        String vehicleType = validateVehicleType(request.vehicleType());
        validateCoordinates(request.latitude(), request.longitude());
        double normalizedPowerKw = resolvePowerOutputKw(request);
        Set<ConnectorType> connectors = resolveConnectors(request.connectorTypes());
        boolean available = request.available() == null || request.available();

        Charger charger = new Charger(
            request.name().trim(),
            request.city().trim(),
            request.address().trim(),
            vehicleType,
            request.pricePerHour(),
            available
        );

        charger.setLatitude(request.latitude());
        charger.setLongitude(request.longitude());
        charger.setPowerOutputKw(normalizedPowerKw);
        charger.setConnectorTypes(connectors);
        charger.setHost(host);

        Charger saved = chargerRepository.save(charger);
        return ChargerResponse.fromCharger(saved, List.of(), true);
    }

    @PutMapping("/{chargerId:[0-9]+}")
    @Transactional
    public ChargerResponse updateCharger(
            @PathVariable Long chargerId,
            @Valid @RequestBody ChargerRequest request,
            Authentication authentication) {

        HostAccount host = requireHostAccount(authentication);

        Charger charger = chargerRepository.findByIdWithHost(chargerId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND,
                        "Charger not found."
                ));

        if (charger.getHost() == null
                || !charger.getHost().getEmail().equalsIgnoreCase(host.getEmail())) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "You can only edit your own charger listings."
            );
        }

        String vehicleType = validateVehicleType(request.vehicleType());
        validateCoordinates(request.latitude(), request.longitude());
        double normalizedPowerKw = resolvePowerOutputKw(request);
        Set<ConnectorType> connectors = resolveConnectors(request.connectorTypes());

        charger.setName(request.name().trim());
        charger.setCity(request.city().trim());
        charger.setAddress(request.address().trim());
        charger.setVehicleType(vehicleType);
        charger.setPricePerHour(request.pricePerHour());
        charger.setLatitude(request.latitude());
        charger.setLongitude(request.longitude());
        charger.setPowerOutputKw(normalizedPowerKw);
        charger.setConnectorTypes(connectors);
        if (request.available() != null) {
            charger.setAvailable(request.available());
        }

        Charger saved = chargerRepository.save(charger);
        List<ChargerPhoto> photos = chargerPhotoRepository
                .findByChargerIdOrderByDisplayOrderAscIdAsc(chargerId);
        return ChargerResponse.fromCharger(saved, photos, true);
    }

    private HostAccount requireHostAccount(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication.getName() == null) {
            throw new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Please log in as a host first"
            );
        }

        boolean isHost = authentication.getAuthorities().stream()
            .anyMatch(authority -> "ROLE_HOST".equals(authority.getAuthority()));
        if (!isHost) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Only logged-in hosts can register or update chargers."
            );
        }

        return hostAccountRepository
            .findByEmailIgnoreCase(authentication.getName())
            .orElseThrow(() -> new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Host account not found. Please log in again."
            ));
    }

    private String validateVehicleType(String rawVehicleType) {
        String vehicleType = rawVehicleType.trim().toLowerCase(Locale.ROOT);
        if (!vehicleType.equals("car")
                && !vehicleType.equals("bike")
                && !vehicleType.equals("both")) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Vehicle type must be car, bike, or both"
            );
        }
        return vehicleType;
    }

    private void validateCoordinates(Double latitude, Double longitude) {
        if ((latitude == null) != (longitude == null)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Provide both latitude and longitude, or leave both empty."
            );
        }

        if (latitude != null
                && (!Double.isFinite(latitude)
                    || !Double.isFinite(longitude)
                    || latitude < -90.0
                    || latitude > 90.0
                    || longitude < -180.0
                    || longitude > 180.0)) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "The supplied coordinates are invalid."
            );
        }
    }

    private double resolvePowerOutputKw(ChargerRequest request) {
        Double kwValue;

        if (request.powerOutputValue() != null) {
            double rawVal = request.powerOutputValue();
            if (!Double.isFinite(rawVal) || rawVal <= 0) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Charger output power must be a positive number."
                );
            }
            String unit = request.powerOutputUnit() == null
                    ? "KW"
                    : request.powerOutputUnit().trim().toUpperCase(Locale.ROOT);

            if ("W".equals(unit) || "WATTS".equals(unit)) {
                kwValue = rawVal / 1000.0;
            } else if ("KW".equals(unit) || "KILOWATTS".equals(unit)) {
                kwValue = rawVal;
            } else {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Power unit must be W or kW."
                );
            }
        } else if (request.powerOutputKw() != null) {
            kwValue = request.powerOutputKw();
        } else {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Charger output power is required (0.5 kW to 350 kW)."
            );
        }

        if (!Double.isFinite(kwValue) || kwValue < MIN_POWER_KW || kwValue > MAX_POWER_KW) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Charger output power must be between 0.5 kW (500 W) and 350 kW (350,000 W)."
            );
        }

        return Math.round(kwValue * 100.0) / 100.0;
    }

    private Set<ConnectorType> resolveConnectors(List<String> rawConnectors) {
        if (rawConnectors == null || rawConnectors.isEmpty()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Select at least one socket / connector type."
            );
        }

        Set<ConnectorType> resolved = new LinkedHashSet<>();
        for (String item : rawConnectors) {
            try {
                resolved.add(ConnectorType.fromValue(item));
            } catch (IllegalArgumentException exception) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    exception.getMessage()
                );
            }
        }

        if (resolved.isEmpty()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Select at least one socket / connector type."
            );
        }

        return resolved;
    }
}
