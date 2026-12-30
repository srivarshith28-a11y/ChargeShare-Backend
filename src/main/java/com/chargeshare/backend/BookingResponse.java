package com.chargeshare.backend;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public class BookingResponse {

    private Long id;
    private Long chargerId;
    private String chargerName;
    private String city;
    private String address;
    private String vehicleType;
    private Double powerOutputKw;
    private List<String> connectorTypes;
    private List<Map<String, String>> connectors;
    private String customerName;
    private String customerEmail;
    private String hostName;
    private String hostEmail;
    private String hostMobileNumber;
    private LocalDateTime startTime;
    private LocalDateTime endTime;
    private double totalPrice;
    private String status;
    private String paymentStatus;
    private String paymentQrPath;
    private LocalDateTime createdAt;

    public BookingResponse() {
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getChargerId() { return chargerId; }
    public void setChargerId(Long chargerId) { this.chargerId = chargerId; }

    public String getChargerName() { return chargerName; }
    public void setChargerName(String chargerName) { this.chargerName = chargerName; }

    public String getCity() { return city; }
    public void setCity(String city) { this.city = city; }

    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }

    public String getVehicleType() { return vehicleType; }
    public void setVehicleType(String vehicleType) { this.vehicleType = vehicleType; }

    public Double getPowerOutputKw() { return powerOutputKw; }
    public void setPowerOutputKw(Double powerOutputKw) { this.powerOutputKw = powerOutputKw; }

    public List<String> getConnectorTypes() { return connectorTypes; }
    public void setConnectorTypes(List<String> connectorTypes) { this.connectorTypes = connectorTypes; }

    public List<Map<String, String>> getConnectors() { return connectors; }
    public void setConnectors(List<Map<String, String>> connectors) { this.connectors = connectors; }

    public String getCustomerName() { return customerName; }
    public void setCustomerName(String customerName) { this.customerName = customerName; }

    public String getCustomerEmail() { return customerEmail; }
    public void setCustomerEmail(String customerEmail) { this.customerEmail = customerEmail; }

    public String getHostName() { return hostName; }
    public void setHostName(String hostName) { this.hostName = hostName; }

    public String getHostEmail() { return hostEmail; }
    public void setHostEmail(String hostEmail) { this.hostEmail = hostEmail; }

    public String getHostMobileNumber() { return hostMobileNumber; }
    public void setHostMobileNumber(String hostMobileNumber) { this.hostMobileNumber = hostMobileNumber; }

    public LocalDateTime getStartTime() { return startTime; }
    public void setStartTime(LocalDateTime startTime) { this.startTime = startTime; }

    public LocalDateTime getEndTime() { return endTime; }
    public void setEndTime(LocalDateTime endTime) { this.endTime = endTime; }

    public double getTotalPrice() { return totalPrice; }
    public void setTotalPrice(double totalPrice) { this.totalPrice = totalPrice; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public String getPaymentStatus() { return paymentStatus; }
    public void setPaymentStatus(String paymentStatus) {
        this.paymentStatus = paymentStatus;
    }

    public String getPaymentQrPath() { return paymentQrPath; }
    public void setPaymentQrPath(String paymentQrPath) {
        this.paymentQrPath = paymentQrPath;
    }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}
