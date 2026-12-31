package com.example.foreverhome.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * Turns an uploaded pet photo into a web-sized JPEG.
 *
 * Default output: longest side at most 1600px, JPEG quality 0.80, metadata stripped.
 * Smaller images are not upscaled. PNG, WebP, and GIF (including animated GIF, first
 * frame) are converted to JPEG so every stored pet photo has a safe, widely supported
 * web format.
 */
@Service
public class PetPhotoProcessor {

    public static final int DEFAULT_MAX_DIMENSION = 1600;
    public static final float DEFAULT_JPEG_QUALITY = 0.80f;

    private static final long MAX_PIXELS = 40_000_000L;
    private static final int MAX_SOURCE_DIMENSION = 20_000;

    static {
        ImageIO.scanForPlugins();
    }

    private final int maxDimension;
    private final float jpegQuality;

    public PetPhotoProcessor(
            @Value("${app.photos.max-dimension:1600}") int maxDimension,
            @Value("${app.photos.jpeg-quality:0.80}") float jpegQuality) {
        if (maxDimension < 1) {
            throw new IllegalArgumentException("app.photos.max-dimension must be at least 1");
        }
        if (jpegQuality <= 0f || jpegQuality > 1f) {
            throw new IllegalArgumentException("app.photos.jpeg-quality must be between 0 and 1");
        }
        this.maxDimension = maxDimension;
        this.jpegQuality = jpegQuality;
    }

    public int getMaxDimension() {
        return maxDimension;
    }

    public float getJpegQuality() {
        return jpegQuality;
    }

    /**
     * Decodes the upload, applies JPEG orientation, resizes if needed, and writes a
     * metadata-free JPEG.
     */
    public byte[] toWebJpeg(byte[] input) {
        if (input == null || input.length == 0) {
            throw new S3StorageService.StorageException("File is empty");
        }

        try {
            BufferedImage decoded = decode(input);
            BufferedImage oriented = applyOrientation(decoded, JpegExifOrientation.read(input));
            BufferedImage rgb = toRgb(oriented);
            BufferedImage sized = resizeIfNeeded(rgb);
            return writeJpeg(sized);
        } catch (S3StorageService.StorageException e) {
            throw e;
        } catch (IOException | RuntimeException e) {
            throw new S3StorageService.StorageException("Failed to process uploaded image", e);
        }
    }

    private BufferedImage decode(byte[] input) throws IOException {
        try (ImageInputStream imageInput = ImageIO.createImageInputStream(new ByteArrayInputStream(input))) {
            if (imageInput == null) {
                throw new S3StorageService.StorageException("Failed to read uploaded image");
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageInput);
            if (!readers.hasNext()) {
                throw new S3StorageService.StorageException("File type not allowed. Allowed types: image/jpeg, image/png, image/gif, image/webp");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(imageInput, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width < 1 || height < 1) {
                    throw new S3StorageService.StorageException("Uploaded image has invalid dimensions");
                }
                if (width > MAX_SOURCE_DIMENSION || height > MAX_SOURCE_DIMENSION
                        || (long) width * height > MAX_PIXELS) {
                    throw new S3StorageService.StorageException("Uploaded image dimensions are too large");
                }
                BufferedImage image = reader.read(0);
                if (image == null) {
                    throw new S3StorageService.StorageException("Failed to process uploaded image");
                }
                return image;
            } finally {
                reader.dispose();
            }
        }
    }

    private BufferedImage resizeIfNeeded(BufferedImage source) {
        int width = source.getWidth();
        int height = source.getHeight();
        int longest = Math.max(width, height);
        if (longest <= maxDimension) {
            return source;
        }

        double scale = (double) maxDimension / longest;
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));

        BufferedImage resized = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = resized.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }
        return resized;
    }

    private static BufferedImage toRgb(BufferedImage source) {
        if (source.getType() == BufferedImage.TYPE_INT_RGB && !source.getColorModel().hasAlpha()) {
            return source;
        }
        BufferedImage rgb = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = rgb.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
            graphics.drawImage(source, 0, 0, null);
        } finally {
            graphics.dispose();
        }
        return rgb;
    }

    private byte[] writeJpeg(BufferedImage image) throws IOException {
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new S3StorageService.StorageException("JPEG writer is not available");
        }
        ImageWriter writer = writers.next();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ImageOutputStream imageOutput = ImageIO.createImageOutputStream(output)) {
            writer.setOutput(imageOutput);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(jpegQuality);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return output.toByteArray();
    }

    static BufferedImage applyOrientation(BufferedImage source, int orientation) {
        if (orientation <= 1 || orientation > 8) {
            return source;
        }

        int width = source.getWidth();
        int height = source.getHeight();
        boolean swapSides = orientation >= 5;
        int destWidth = swapSides ? height : width;
        int destHeight = swapSides ? width : height;

        AffineTransform transform = new AffineTransform();
        switch (orientation) {
            case 2 -> {
                transform.scale(-1.0, 1.0);
                transform.translate(-width, 0);
            }
            case 3 -> {
                transform.translate(width, height);
                transform.rotate(Math.PI);
            }
            case 4 -> {
                transform.scale(1.0, -1.0);
                transform.translate(0, -height);
            }
            case 5 -> {
                transform.rotate(Math.PI / 2);
                transform.scale(1.0, -1.0);
            }
            case 6 -> {
                transform.translate(height, 0);
                transform.rotate(Math.PI / 2);
            }
            case 7 -> {
                transform.scale(-1.0, 1.0);
                transform.translate(-height, 0);
                transform.translate(0, width);
                transform.rotate(3 * Math.PI / 2);
            }
            case 8 -> {
                transform.translate(0, width);
                transform.rotate(-Math.PI / 2);
            }
            default -> {
                return source;
            }
        }

        BufferedImage oriented = new BufferedImage(destWidth, destHeight, source.getType() == 0
                ? BufferedImage.TYPE_INT_ARGB
                : source.getType());
        Graphics2D graphics = oriented.createGraphics();
        try {
            graphics.drawImage(source, transform, null);
        } finally {
            graphics.dispose();
        }
        return oriented;
    }

    /**
     * Reads JPEG EXIF orientation (tag 0x0112). Non-JPEG data and missing tags return 1.
     */
    static final class JpegExifOrientation {
        private JpegExifOrientation() {
        }

        static int read(byte[] data) {
            if (data == null || data.length < 4
                    || data[0] != (byte) 0xFF || data[1] != (byte) 0xD8) {
                return 1;
            }

            int offset = 2;
            while (offset + 4 <= data.length) {
                if (data[offset] != (byte) 0xFF) {
                    return 1;
                }
                int marker = data[offset + 1] & 0xFF;
                if (marker == 0xDA || marker == 0xD9) {
                    return 1;
                }
                if (marker == 0x00 || marker == 0x01 || (marker >= 0xD0 && marker <= 0xD8)) {
                    offset += 2;
                    continue;
                }
                int segmentLength = ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
                if (segmentLength < 2 || offset + 2 + segmentLength > data.length) {
                    return 1;
                }
                if (marker == 0xE1) {
                    int payloadStart = offset + 4;
                    int payloadLength = segmentLength - 2;
                    int orientation = readOrientationFromExif(data, payloadStart, payloadLength);
                    if (orientation != 1) {
                        return orientation;
                    }
                }
                offset += 2 + segmentLength;
            }
            return 1;
        }

        private static int readOrientationFromExif(byte[] data, int start, int length) {
            if (length < 14 || start + length > data.length) {
                return 1;
            }
            if (data[start] != 'E' || data[start + 1] != 'x' || data[start + 2] != 'i'
                    || data[start + 3] != 'f' || data[start + 4] != 0 || data[start + 5] != 0) {
                return 1;
            }

            int tiff = start + 6;
            int tiffLength = length - 6;
            if (tiffLength < 8) {
                return 1;
            }

            boolean littleEndian;
            if (data[tiff] == 'I' && data[tiff + 1] == 'I') {
                littleEndian = true;
            } else if (data[tiff] == 'M' && data[tiff + 1] == 'M') {
                littleEndian = false;
            } else {
                return 1;
            }

            int magic = readUnsignedShort(data, tiff + 2, littleEndian);
            if (magic != 42) {
                return 1;
            }
            int ifdOffset = readInt(data, tiff + 4, littleEndian);
            if (ifdOffset < 0 || ifdOffset + 2 > tiffLength) {
                return 1;
            }

            int ifd = tiff + ifdOffset;
            int entryCount = readUnsignedShort(data, ifd, littleEndian);
            int entriesStart = ifd + 2;
            for (int i = 0; i < entryCount; i++) {
                int entry = entriesStart + (i * 12);
                if (entry + 12 > tiff + tiffLength) {
                    return 1;
                }
                int tag = readUnsignedShort(data, entry, littleEndian);
                if (tag == 0x0112) {
                    int type = readUnsignedShort(data, entry + 2, littleEndian);
                    int count = readInt(data, entry + 4, littleEndian);
                    if (count < 1) {
                        return 1;
                    }
                    int value = type == 3
                            ? readUnsignedShort(data, entry + 8, littleEndian)
                            : readInt(data, entry + 8, littleEndian);
                    return (value >= 1 && value <= 8) ? value : 1;
                }
            }
            return 1;
        }

        private static int readUnsignedShort(byte[] data, int offset, boolean littleEndian) {
            int b0 = data[offset] & 0xFF;
            int b1 = data[offset + 1] & 0xFF;
            return littleEndian ? (b1 << 8) | b0 : (b0 << 8) | b1;
        }

        private static int readInt(byte[] data, int offset, boolean littleEndian) {
            int b0 = data[offset] & 0xFF;
            int b1 = data[offset + 1] & 0xFF;
            int b2 = data[offset + 2] & 0xFF;
            int b3 = data[offset + 3] & 0xFF;
            return littleEndian
                    ? (b3 << 24) | (b2 << 16) | (b1 << 8) | b0
                    : (b0 << 24) | (b1 << 16) | (b2 << 8) | b3;
        }
    }
}
