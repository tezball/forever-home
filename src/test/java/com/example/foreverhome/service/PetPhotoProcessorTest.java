package com.example.foreverhome.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("PetPhotoProcessor")
class PetPhotoProcessorTest {

    private PetPhotoProcessor processor;

    @BeforeEach
    void setUp() {
        processor = new PetPhotoProcessor(PetPhotoProcessor.DEFAULT_MAX_DIMENSION, PetPhotoProcessor.DEFAULT_JPEG_QUALITY);
    }

    @Test
    @DisplayName("given image larger than 1600px, when processed, then longest side is 1600")
    void givenLargeImage_whenProcessed_thenLongestSideIs1600() throws IOException {
        byte[] original = jpeg(2000, 1000, Color.BLUE);

        byte[] processed = processor.toWebJpeg(original);
        BufferedImage image = read(processed);

        assertThat(isJpeg(processed)).isTrue();
        assertThat(image.getWidth()).isEqualTo(1600);
        assertThat(image.getHeight()).isEqualTo(800);
    }

    @Test
    @DisplayName("given tall image larger than 1600px, when processed, then height is 1600")
    void givenTallImage_whenProcessed_thenHeightIs1600() throws IOException {
        byte[] original = jpeg(1000, 2000, Color.GREEN);

        BufferedImage image = read(processor.toWebJpeg(original));

        assertThat(image.getWidth()).isEqualTo(800);
        assertThat(image.getHeight()).isEqualTo(1600);
    }

    @Test
    @DisplayName("given image smaller than 1600px, when processed, then it is not upscaled")
    void givenSmallImage_whenProcessed_thenItIsNotUpscaled() throws IOException {
        byte[] original = jpeg(800, 600, Color.ORANGE);

        BufferedImage image = read(processor.toWebJpeg(original));

        assertThat(image.getWidth()).isEqualTo(800);
        assertThat(image.getHeight()).isEqualTo(600);
    }

    @Test
    @DisplayName("given png with transparency, when processed, then output is jpeg on white")
    void givenPngWithTransparency_whenProcessed_thenOutputIsJpeg() throws IOException {
        BufferedImage png = new BufferedImage(40, 20, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = png.createGraphics();
        graphics.setColor(new Color(255, 0, 0, 0));
        graphics.fillRect(0, 0, 40, 20);
        graphics.dispose();

        byte[] processed = processor.toWebJpeg(write(png, "png"));
        BufferedImage image = read(processed);

        assertThat(isJpeg(processed)).isTrue();
        assertThat(image.getWidth()).isEqualTo(40);
        assertThat(image.getHeight()).isEqualTo(20);
        Color pixel = new Color(image.getRGB(0, 0));
        assertThat(pixel.getRed()).isGreaterThan(240);
        assertThat(pixel.getGreen()).isGreaterThan(240);
        assertThat(pixel.getBlue()).isGreaterThan(240);
    }

    @Test
    @DisplayName("given gif, when processed, then output is jpeg")
    void givenGif_whenProcessed_thenOutputIsJpeg() throws IOException {
        byte[] processed = processor.toWebJpeg(write(solid(32, 24, Color.MAGENTA), "gif"));

        assertThat(isJpeg(processed)).isTrue();
        BufferedImage image = read(processed);
        assertThat(image.getWidth()).isEqualTo(32);
        assertThat(image.getHeight()).isEqualTo(24);
    }

    @Test
    @DisplayName("given webp, when processed, then output is jpeg")
    void givenWebp_whenProcessed_thenOutputIsJpeg() throws IOException {
        byte[] processed = processor.toWebJpeg(SAMPLE_WEBP);

        assertThat(isJpeg(processed)).isTrue();
        BufferedImage image = read(processed);
        assertThat(image.getWidth()).isEqualTo(80);
        assertThat(image.getHeight()).isEqualTo(40);
    }

    @Test
    @DisplayName("given jpeg with exif metadata, when processed, then metadata is stripped")
    void givenJpegWithExif_whenProcessed_thenMetadataIsStripped() throws IOException {
        byte[] original = withExif(jpeg(120, 80, Color.CYAN), 1, "GPSLatitude");

        byte[] processed = processor.toWebJpeg(original);
        String payload = new String(processed, StandardCharsets.ISO_8859_1);

        assertThat(isJpeg(processed)).isTrue();
        assertThat(payload).doesNotContain("Exif");
        assertThat(payload).doesNotContain("GPSLatitude");
    }

    @Test
    @DisplayName("given jpeg with orientation 6, when processed, then pixels are rotated")
    void givenJpegWithOrientation6_whenProcessed_thenPixelsAreRotated() throws IOException {
        BufferedImage source = new BufferedImage(100, 50, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = source.createGraphics();
        graphics.setColor(Color.WHITE);
        graphics.fillRect(0, 0, 100, 50);
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, 10, 10);
        graphics.dispose();
        byte[] original = withExif(write(source, "jpg"), 6, "orient");

        BufferedImage image = read(processor.toWebJpeg(original));

        assertThat(image.getWidth()).isEqualTo(50);
        assertThat(image.getHeight()).isEqualTo(100);
        Color rotatedTopRight = new Color(image.getRGB(image.getWidth() - 1, 0));
        assertThat(rotatedTopRight.getRed()).isGreaterThan(200);
    }

    @Test
    @DisplayName("given invalid bytes, when processed, then throws storage exception")
    void givenInvalidBytes_whenProcessed_thenThrowsStorageException() {
        assertThatThrownBy(() -> processor.toWebJpeg("not-an-image".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOf(S3StorageService.StorageException.class);
    }

    private static BufferedImage read(byte[] bytes) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        assertThat(image).isNotNull();
        return image;
    }

    private static boolean isJpeg(byte[] bytes) {
        return bytes.length >= 3
                && bytes[0] == (byte) 0xFF
                && bytes[1] == (byte) 0xD8
                && bytes[2] == (byte) 0xFF;
    }

    private static byte[] jpeg(int width, int height, Color color) throws IOException {
        return write(solid(width, height, color), "jpg");
    }

    private static BufferedImage solid(int width, int height, Color color) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(color);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        return image;
    }

    private static byte[] write(BufferedImage image, String format) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, format, output);
        return output.toByteArray();
    }

    private static byte[] withExif(byte[] jpeg, int orientation, String markerText) {
        byte[] marker = markerText.getBytes(StandardCharsets.US_ASCII);
        byte[] exif = buildExifApp1(orientation, marker);
        byte[] combined = new byte[2 + exif.length + jpeg.length - 2];
        combined[0] = jpeg[0];
        combined[1] = jpeg[1];
        System.arraycopy(exif, 0, combined, 2, exif.length);
        System.arraycopy(jpeg, 2, combined, 2 + exif.length, jpeg.length - 2);
        return combined;
    }

    private static byte[] buildExifApp1(int orientation, byte[] markerText) {
        byte[] tiff = new byte[] {
                'I', 'I', 42, 0,
                8, 0, 0, 0,
                1, 0,
                0x12, 0x01,
                3, 0,
                1, 0, 0, 0,
                (byte) orientation, 0, 0, 0,
                0, 0, 0, 0
        };
        byte[] payload = new byte[6 + tiff.length + markerText.length];
        payload[0] = 'E';
        payload[1] = 'x';
        payload[2] = 'i';
        payload[3] = 'f';
        payload[4] = 0;
        payload[5] = 0;
        System.arraycopy(tiff, 0, payload, 6, tiff.length);
        System.arraycopy(markerText, 0, payload, 6 + tiff.length, markerText.length);

        int segmentLength = payload.length + 2;
        byte[] app1 = new byte[4 + payload.length];
        app1[0] = (byte) 0xFF;
        app1[1] = (byte) 0xE1;
        app1[2] = (byte) ((segmentLength >> 8) & 0xFF);
        app1[3] = (byte) (segmentLength & 0xFF);
        System.arraycopy(payload, 0, app1, 4, payload.length);
        return app1;
    }

    // 80x40 lossy WebP generated for format-conversion coverage.
    private static final byte[] SAMPLE_WEBP = new byte[] {
            0x52, 0x49, 0x46, 0x46, 0x58, 0x00, 0x00, 0x00, 0x57, 0x45, 0x42, 0x50, 0x56, 0x50, 0x38, 0x20,
            0x4C, 0x00, 0x00, 0x00, (byte) 0xF0, 0x03, 0x00, (byte) 0x9D, 0x01, 0x2A, 0x50, 0x00, 0x28, 0x00,
            0x3E, (byte) 0x91, 0x48, (byte) 0xA0, 0x4C, 0x25, (byte) 0xA4, 0x23, 0x22, 0x22, 0x28, 0x00,
            (byte) 0xB0, 0x12, 0x09, 0x69, 0x00, (byte) 0xD3, 0x52, (byte) 0x80, 0x00, 0x11, 0x76, 0x36, 0x2A,
            (byte) 0xF1, 0x0B, (byte) 0x8D, (byte) 0xC4, 0x00, 0x00, (byte) 0xFE, (byte) 0xEE, (byte) 0xD3,
            (byte) 0xDF, (byte) 0xFF, (byte) 0x80, (byte) 0xDD, 0x7C, 0x5B, 0x4C, (byte) 0xBF, (byte) 0xFF,
            0x73, (byte) 0x81, (byte) 0xFF, 0x73, (byte) 0x81, (byte) 0xFF, 0x73, (byte) 0x81, (byte) 0xFC,
            0x6D, 0x41, 0x07, (byte) 0xEF, 0x58, (byte) 0xE2, (byte) 0xED, (byte) 0xE0, (byte) 0xE9, 0x26,
            0x53, 0x70, 0x00, 0x00
    };
}
