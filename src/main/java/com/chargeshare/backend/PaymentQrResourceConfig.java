package com.chargeshare.backend;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;
import java.nio.file.Paths;

@Configuration
public class PaymentQrResourceConfig implements WebMvcConfigurer {

    private final Path qrUploadDir;
    private final Path photoUploadDir;

    public PaymentQrResourceConfig(
            @Value("${chargeshare.upload-dir:uploads}") String uploadDir) {
        this.qrUploadDir = Paths.get(uploadDir, "payment-qr")
                .toAbsolutePath()
                .normalize();
        this.photoUploadDir = Paths.get(uploadDir, "charger-photos")
                .toAbsolutePath()
                .normalize();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/payment-qr/**")
                .addResourceLocations(qrUploadDir.toUri().toString());
        registry.addResourceHandler("/charger-photos/**")
                .addResourceLocations(photoUploadDir.toUri().toString());
    }
}
