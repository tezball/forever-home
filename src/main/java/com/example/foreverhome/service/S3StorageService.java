package com.example.foreverhome.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

/**
 * Stores uploaded images on the local filesystem, the same way IslandStay keeps photos
 * on a compose volume and serves them from the app.
 *
 * Callers still use storage keys (for example {@code pets/{microchip}/1.jpg}). Public URLs
 * are built from {@code app.base-url} and {@code app.photos.public-path}.
 */
@Service
public class S3StorageService {

    private static final Logger logger = LoggerFactory.getLogger(S3StorageService.class);
    private static final String BUCKET_NAME = "forever-home-images";

    private final Path photosDir;
    private final String publicBaseUrl;
    private final String publicPath;
    private final long maxFileSize;
    private final List<String> allowedContentTypes;

    public S3StorageService(
            @Value("${app.photos.dir:./data/photos}") String photosDir,
            @Value("${app.base-url:http://localhost:8080}") String baseUrl,
            @Value("${app.photos.public-path:/forever-home-images}") String publicPath,
            @Value("${aws.s3.max-file-size:5242880}") long maxFileSize,
            @Value("${aws.s3.allowed-content-types:image/jpeg,image/png,image/gif,image/webp}") String allowedContentTypes) {
        this.photosDir = Path.of(photosDir).toAbsolutePath().normalize();
        this.publicBaseUrl = trimTrailingSlash(baseUrl);
        this.publicPath = normalizePublicPath(publicPath);
        this.maxFileSize = maxFileSize;
        this.allowedContentTypes = Arrays.asList(allowedContentTypes.split(","));
        try {
            Files.createDirectories(this.photosDir);
        } catch (IOException e) {
            throw new StorageException("Failed to create photo directory " + this.photosDir, e);
        }
        logger.info("Filesystem image storage directory: {}", this.photosDir);
    }

    /**
     * Uploads a file and returns the storage key (not the full URL).
     *
     * @param file   the file to upload
     * @param folder the folder path (e.g., "pets/{petId}")
     * @return the storage key for the uploaded file
     * @throws StorageException if the upload fails
     */
    public String uploadFile(MultipartFile file, String folder) {
        validateFile(file);

        String extension = getFileExtension(file.getOriginalFilename());
        String key = folder + "/" + UUID.randomUUID() + extension;

        return uploadFileWithKey(file, key);
    }

    /**
     * Uploads a file with a specific key (not the full URL).
     *
     * @param file the file to upload
     * @param key  the full storage key (e.g., "pets/CHIP123/1.jpg")
     * @return the storage key for the uploaded file
     * @throws StorageException if the upload fails
     */
    public String uploadFileWithKey(MultipartFile file, String key) {
        validateFile(file);
        Path target = resolveKey(key);

        try {
            logger.info("Storing image on disk: key={}, contentType={}, size={}",
                    key, file.getContentType(), file.getSize());

            Files.createDirectories(target.getParent());
            Path partial = target.resolveSibling(target.getFileName() + ".part");
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, partial, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);

            logger.info("Successfully stored image: key={}", key);
            return key;
        } catch (IOException e) {
            logger.error("IO error storing file: key={}", key, e);
            throw new StorageException("Failed to upload file", e);
        }
    }

    /**
     * Validates an incoming upload against size and type limits without storing it.
     * Pet photo processing uses this so the 5MB cap still applies to the original file.
     */
    public void assertValidUpload(MultipartFile file) {
        validateFile(file);
    }

    /**
     * Stores already-processed image bytes at the given key.
     *
     * @param bytes image bytes to write
     * @param key   the full storage key (e.g., "pets/CHIP123/1.jpg")
     * @return the storage key
     */
    public String storeBytes(byte[] bytes, String key) {
        if (bytes == null || bytes.length == 0) {
            throw new StorageException("File is empty");
        }
        if (bytes.length > maxFileSize) {
            throw new StorageException("File size exceeds maximum allowed size of " + (maxFileSize / 1024 / 1024) + "MB");
        }
        Path target = resolveKey(key);
        try {
            logger.info("Storing processed image on disk: key={}, size={}", key, bytes.length);
            Files.createDirectories(target.getParent());
            Path partial = target.resolveSibling(target.getFileName() + ".part");
            Files.write(partial, bytes);
            Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            logger.info("Successfully stored image: key={}", key);
            return key;
        } catch (IOException e) {
            logger.error("IO error storing file: key={}", key, e);
            throw new StorageException("Failed to upload file", e);
        }
    }

    /**
     * Deletes a stored file using its key.
     *
     * @param s3Key the storage key of the file to delete
     */
    public void deleteFile(String s3Key) {
        if (s3Key == null || s3Key.isBlank()) {
            logger.warn("Attempted to delete file with null or blank key");
            return;
        }

        try {
            Path target = resolveKey(s3Key);
            logger.info("Deleting image from disk: key={}", s3Key);
            Files.deleteIfExists(target);
            logger.info("Successfully deleted image: key={}", s3Key);
        } catch (IOException e) {
            logger.error("IO error deleting file: key={}", s3Key, e);
            throw new StorageException("Failed to delete file", e);
        }
    }

    /**
     * Constructs a public URL for a stored key.
     *
     * @param s3Key the storage key
     * @return the URL for accessing the file
     */
    public String getPublicUrl(String s3Key) {
        if (s3Key == null || s3Key.isBlank()) {
            return null;
        }
        return publicBaseUrl + publicPath + "/" + s3Key;
    }

    /**
     * Checks if a file exists on disk.
     *
     * @param s3Key the storage key to check
     * @return true if the file exists, false otherwise
     */
    public boolean fileExists(String s3Key) {
        if (s3Key == null || s3Key.isBlank()) {
            return false;
        }
        try {
            return Files.isRegularFile(resolveKey(s3Key));
        } catch (StorageException e) {
            logger.warn("Error checking if file exists: key={}, error={}", s3Key, e.getMessage());
            return false;
        }
    }

    /**
     * Resolves a storage key to a file under the photos directory.
     *
     * @param key the storage key
     * @return the absolute file path
     */
    public Path resolveKey(String key) {
        if (key == null || key.isBlank()) {
            throw new StorageException("Storage key is empty");
        }
        String normalizedKey = key.replace('\\', '/');
        if (normalizedKey.startsWith("/") || normalizedKey.contains("..")) {
            throw new StorageException("Invalid storage key");
        }
        Path resolved = photosDir.resolve(normalizedKey).normalize();
        if (!resolved.startsWith(photosDir)) {
            throw new StorageException("Invalid storage key");
        }
        return resolved;
    }

    public Path getPhotosDir() {
        return photosDir;
    }

    public String getPublicPath() {
        return publicPath;
    }

    /**
     * Gets the public path prefix formerly used as the S3 bucket name.
     *
     * @return forever-home-images
     */
    public String getBucketName() {
        return BUCKET_NAME;
    }

    private void validateFile(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new StorageException("File is empty");
        }

        if (file.getSize() > maxFileSize) {
            throw new StorageException("File size exceeds maximum allowed size of " + (maxFileSize / 1024 / 1024) + "MB");
        }

        // Validate content type using magic bytes (not client-supplied Content-Type header)
        String detectedContentType = detectContentTypeFromMagicBytes(file);
        if (detectedContentType == null || !allowedContentTypes.contains(detectedContentType)) {
            throw new StorageException("File type not allowed. Allowed types: " + String.join(", ", allowedContentTypes));
        }
    }

    /**
     * Detects the actual content type of a file by reading its magic bytes (file signature).
     * This prevents Content-Type spoofing attacks where malicious files are disguised as images.
     *
     * @param file the file to analyze
     * @return the detected content type, or null if unrecognized
     * @throws StorageException if the file cannot be read
     */
    private String detectContentTypeFromMagicBytes(MultipartFile file) {
        try {
            byte[] header = new byte[12];
            int bytesRead = file.getInputStream().read(header);
            if (bytesRead < 4) {
                return null;
            }

            // JPEG: FF D8 FF
            if (header[0] == (byte) 0xFF && header[1] == (byte) 0xD8 && header[2] == (byte) 0xFF) {
                return "image/jpeg";
            }

            // PNG: 89 50 4E 47 0D 0A 1A 0A
            if (header[0] == (byte) 0x89 && header[1] == 0x50 && header[2] == 0x4E && header[3] == 0x47 &&
                header[4] == 0x0D && header[5] == 0x0A && header[6] == 0x1A && header[7] == 0x0A) {
                return "image/png";
            }

            // GIF: 47 49 46 38 (GIF87a or GIF89a)
            if (header[0] == 0x47 && header[1] == 0x49 && header[2] == 0x46 && header[3] == 0x38) {
                return "image/gif";
            }

            // WebP: 52 49 46 46 ... 57 45 42 50 (RIFF....WEBP)
            if (header[0] == 0x52 && header[1] == 0x49 && header[2] == 0x46 && header[3] == 0x46 &&
                bytesRead >= 12 && header[8] == 0x57 && header[9] == 0x45 && header[10] == 0x42 && header[11] == 0x50) {
                return "image/webp";
            }

            logger.warn("Unrecognized file format with magic bytes: [{}, {}, {}, {}]",
                    String.format("%02X", header[0]), String.format("%02X", header[1]),
                    String.format("%02X", header[2]), String.format("%02X", header[3]));
            return null;
        } catch (IOException e) {
            logger.error("Error reading file magic bytes", e);
            throw new StorageException("Failed to read file for content type detection", e);
        }
    }

    private String getFileExtension(String filename) {
        if (filename == null || !filename.contains(".")) {
            return "";
        }
        return filename.substring(filename.lastIndexOf("."));
    }

    private static String trimTrailingSlash(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }

    private static String normalizePublicPath(String publicPath) {
        if (publicPath == null || publicPath.isBlank()) {
            return "/forever-home-images";
        }
        String path = publicPath.startsWith("/") ? publicPath : "/" + publicPath;
        return path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
    }

    public static class StorageException extends RuntimeException {
        public StorageException(String message) {
            super(message);
        }

        public StorageException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
