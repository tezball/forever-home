package com.example.foreverhome.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Pet photo web storage")
class PetPhotoStorageTest {

    @TempDir
    Path photosDir;

    @Test
    @DisplayName("given oversized jpeg, when stored as a pet photo, then disk file is web-sized jpeg")
    void givenOversizedJpeg_whenStoredAsPetPhoto_thenDiskFileIsWebSizedJpeg() throws IOException {
        S3StorageService storage = newStorage();
        PetPhotoProcessor processor = new PetPhotoProcessor(1600, 0.80f);
        MockMultipartFile upload = new MockMultipartFile(
                "file", "camera.jpg", "image/jpeg", jpeg(2400, 1200));

        storage.assertValidUpload(upload);
        byte[] webJpeg = processor.toWebJpeg(upload.getBytes());
        storage.storeBytes(webJpeg, "pets/CHIP123/1.jpg");

        Path stored = storage.resolveKey("pets/CHIP123/1.jpg");
        assertThat(Files.isRegularFile(stored)).isTrue();
        BufferedImage image = ImageIO.read(stored.toFile());
        assertThat(image.getWidth()).isEqualTo(1600);
        assertThat(image.getHeight()).isEqualTo(800);
        assertThat(storage.getPublicUrl("pets/CHIP123/1.jpg"))
                .isEqualTo("http://localhost:8080/forever-home-images/pets/CHIP123/1.jpg");
    }

    @Test
    @DisplayName("given upload over 5MB, when validating, then original size cap still applies")
    void givenUploadOverFiveMb_whenValidating_thenOriginalSizeCapStillApplies() {
        S3StorageService storage = newStorage();
        byte[] tooLarge = new byte[5_242_881];
        tooLarge[0] = (byte) 0xFF;
        tooLarge[1] = (byte) 0xD8;
        tooLarge[2] = (byte) 0xFF;
        MockMultipartFile upload = new MockMultipartFile("file", "huge.jpg", "image/jpeg", tooLarge);

        assertThatThrownBy(() -> storage.assertValidUpload(upload))
                .isInstanceOf(S3StorageService.StorageException.class)
                .hasMessageContaining("5MB");
    }

    private S3StorageService newStorage() {
        return new S3StorageService(
                photosDir.toString(),
                "http://localhost:8080",
                "/forever-home-images",
                5_242_880L,
                "image/jpeg,image/png,image/gif,image/webp"
        );
    }

    private static byte[] jpeg(int width, int height) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.BLUE);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "jpg", output);
        return output.toByteArray();
    }
}
