package com.chargeshare.backend;

import java.util.List;
import java.util.Map;

public class ChargerResponse {

    public record PhotoItem(
            Long id,
            String imageUrl,
            int displayOrder
    ) {}

    private Long id;
    private String name;
    private String city;
    private String address;
    private Double latitude;
    private Double longitude;
    private String vehicleType;
    private double pricePerHour;
    private boolean available;
    private String paymentQrPath;
    private Double powerOutputKw;
    private List<String> connectorTypes;
    private List<Map<String, String>> connectors;
    private List<PhotoItem> photos;
    private String hostName;
    private String hostMobileNumber;
    private boolean hostContactAvailable;

    public static ChargerResponse fromCharger(
            Charger charger,
            List<ChargerPhoto> photoEntities,
            boolean includeHostContact) {

        ChargerResponse dto = new ChargerResponse();
        dto.id = charger.getId();
        dto.name = charger.getName();
        dto.city = charger.getCity();
        dto.address = charger.getAddress();
        dto.latitude = charger.getLatitude();
        dto.longitude = charger.getLongitude();
        dto.vehicleType = charger.getVehicleType();
        dto.pricePerHour = charger.getPricePerHour();
        dto.available = charger.isAvailable();
        dto.paymentQrPath = charger.getPaymentQrPath();
        dto.powerOutputKw = charger.getPowerOutputKw();

        List<ConnectorType> types = charger.getConnectorTypes() == null
                ? List.of()
                : List.copyOf(charger.getConnectorTypes());
        dto.connectorTypes = types.stream().map(ConnectorType::name).toList();
        dto.connectors = types.stream().map(ConnectorType::toOption).toList();

        dto.photos = photoEntities == null
                ? List.of()
                : photoEntities.stream()
                    .map(photo -> new PhotoItem(
                            photo.getId(),
                            photo.getImageUrl(),
                            photo.getDisplayOrder()
                    ))
                    .toList();

        HostAccount host = charger.getHost();
        boolean hasMobile = host != null
                && host.getMobileNumber() != null
                && !host.getMobileNumber().isBlank();
        dto.hostContactAvailable = hasMobile;

        if (includeHostContact && host != null) {
            dto.hostName = host.getFullName();
            dto.hostMobileNumber = hasMobile ? host.getMobileNumber() : null;
        }

        return dto;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getCity() { return city; }
    public String getAddress() { return address; }
    public Double getLatitude() { return latitude; }
    public Double getLongitude() { return longitude; }
    public String getVehicleType() { return vehicleType; }
    public double getPricePerHour() { return pricePerHour; }
    public boolean isAvailable() { return available; }
    public String getPaymentQrPath() { return paymentQrPath; }
    public Double getPowerOutputKw() { return powerOutputKw; }
    public List<String> getConnectorTypes() { return connectorTypes; }
    public List<Map<String, String>> getConnectors() { return connectors; }
    public List<PhotoItem> getPhotos() { return photos; }
    public String getHostName() { return hostName; }
    public String getHostMobileNumber() { return hostMobileNumber; }
    public boolean isHostContactAvailable() { return hostContactAvailable; }
}
