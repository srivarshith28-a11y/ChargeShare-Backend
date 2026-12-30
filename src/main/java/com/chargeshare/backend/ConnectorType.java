package com.chargeshare.backend;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public enum ConnectorType {
    TYPE_2_AC("Type 2 (AC)"),
    CCS2_DC("CCS2 (DC)"),
    CHADEMO("CHAdeMO"),
    GBT("GB/T"),
    BHARAT_AC_001("Bharat AC-001"),
    BHARAT_DC_001("Bharat DC-001"),
    OTHER("Other");

    private final String label;

    ConnectorType(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public Map<String, String> toOption() {
        return Map.of("code", name(), "label", label);
    }

    public static List<Map<String, String>> allOptions() {
        return Arrays.stream(values())
                .map(ConnectorType::toOption)
                .toList();
    }

    public static ConnectorType fromValue(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Connector type cannot be blank.");
        }

        String normalized = raw.trim().toUpperCase(Locale.ROOT)
                .replace('-', '_')
                .replace(' ', '_');

        for (ConnectorType type : values()) {
            if (type.name().equals(normalized)
                    || type.label.equalsIgnoreCase(raw.trim())) {
                return type;
            }
        }

        throw new IllegalArgumentException(
                "Unsupported connector type: " + raw.trim()
        );
    }
}
