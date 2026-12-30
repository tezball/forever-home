package com.example.foreverhome.controller;

import com.example.foreverhome.service.S3StorageService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Locale;

/**
 * Serves stored images from the filesystem, matching IslandStay's pattern of the app
 * reading photo files from its photos directory.
 */
@RestController
public class StoredImageController {

    private final S3StorageService storageService;

    public StoredImageController(S3StorageService storageService) {
        this.storageService = storageService;
    }

    @GetMapping("/forever-home-images/**")
    public ResponseEntity<Resource> serve(HttpServletRequest request) {
        String prefix = storageService.getPublicPath() + "/";
        String uri = request.getRequestURI();
        if (uri == null || !uri.startsWith(prefix)) {
            return ResponseEntity.notFound().build();
        }

        String key = URLDecoder.decode(uri.substring(prefix.length()), StandardCharsets.UTF_8);
        Path file;
        try {
            file = storageService.resolveKey(key);
        } catch (S3StorageService.StorageException e) {
            return ResponseEntity.notFound().build();
        }

        if (!Files.isRegularFile(file)) {
            return ResponseEntity.notFound().build();
        }

        return ResponseEntity.ok()
                .contentType(mediaTypeFor(file.getFileName().toString()))
                .cacheControl(CacheControl.maxAge(Duration.ofMinutes(5)).cachePublic())
                .body(new FileSystemResource(file));
    }

    private static MediaType mediaTypeFor(String filename) {
        String lower = filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            return MediaType.IMAGE_PNG;
        }
        if (lower.endsWith(".gif")) {
            return MediaType.IMAGE_GIF;
        }
        if (lower.endsWith(".webp")) {
            return MediaType.parseMediaType("image/webp");
        }
        return MediaType.IMAGE_JPEG;
    }
}
