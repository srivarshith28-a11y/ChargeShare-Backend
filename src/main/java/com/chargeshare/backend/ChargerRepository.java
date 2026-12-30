package com.chargeshare.backend;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ChargerRepository extends JpaRepository<Charger, Long> {

    // Search available chargers by city and vehicle type
    List<Charger> findByCityContainingIgnoreCaseAndVehicleTypeIgnoreCaseAndAvailableTrue(
            String city,
            String vehicleType
    );

    // Search available chargers with support for Car / Bike / Both and optional connector filter
    @Query("""
        SELECT DISTINCT c
        FROM Charger c
        LEFT JOIN FETCH c.host
        LEFT JOIN c.connectorTypes ct
        WHERE c.available = true
          AND LOWER(c.city) LIKE LOWER(CONCAT('%', :city, '%'))
          AND (
            LOWER(:vehicleType) = 'both'
            OR LOWER(c.vehicleType) = LOWER(:vehicleType)
            OR LOWER(c.vehicleType) = 'both'
          )
          AND (:connectorType IS NULL OR ct = :connectorType)
        ORDER BY c.id DESC
        """)
    List<Charger> searchAvailableChargers(
            @Param("city") String city,
            @Param("vehicleType") String vehicleType,
            @Param("connectorType") ConnectorType connectorType
    );

    // Find chargers belonging to the logged-in host
    List<Charger> findByHost_EmailIgnoreCase(String email);

    @Query("""
        SELECT c
        FROM Charger c
        LEFT JOIN FETCH c.host h
        WHERE LOWER(h.email) = LOWER(:email)
        ORDER BY c.id DESC
        """)
    List<Charger> findByHostEmailWithHost(@Param("email") String email);

    @Query("""
        SELECT c
        FROM Charger c
        LEFT JOIN FETCH c.host
        WHERE c.id = :id
        """)
    Optional<Charger> findByIdWithHost(@Param("id") Long id);
}
