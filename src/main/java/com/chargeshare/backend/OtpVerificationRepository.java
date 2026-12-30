package com.chargeshare.backend;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface OtpVerificationRepository extends JpaRepository<OtpVerification, Long> {

    Optional<OtpVerification> findTopByEmailIgnoreCaseAndAccountRoleOrderByCreatedAtDescIdDesc(
            String email,
            String accountRole
    );

    long countByEmailIgnoreCaseAndAccountRoleAndCreatedAtAfter(
            String email,
            String accountRole,
            LocalDateTime since
    );

    @Modifying
    @Query("""
        UPDATE OtpVerification o
        SET o.used = true
        WHERE LOWER(o.email) = LOWER(:email)
          AND o.accountRole = :accountRole
          AND o.used = false
        """)
    void invalidateActiveOtps(
            @Param("email") String email,
            @Param("accountRole") String accountRole
    );
}
