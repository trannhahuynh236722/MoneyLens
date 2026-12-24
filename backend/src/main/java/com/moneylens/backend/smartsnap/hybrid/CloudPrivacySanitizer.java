package com.moneylens.backend.smartsnap.hybrid;

import com.moneylens.backend.smartsnap.credit.SmartSnapRequestFingerprint;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * Fail-closed privacy & payload sanitizer before any image or hint leaves MoneyLens backend.
 * - Enforces Base64 payload bounds BEFORE Base64 decoding to prevent memory exhaustion.
 * - Rejects spoofed headers, corrupt images, unsupported formats (e.g. WebP/raw streams), and decompression bombs.
 * - Fully decodes pixels and re-encodes into a fresh RGB JPEG with zero EXIF/XMP/GPS/COM/ICC/PNG metadata.
 * - Blocks raw PII, bank/card numbers, payment VietQR/EMVCo strings, OTPs, JWTs, or full receipt text.
 */
@Service
public class CloudPrivacySanitizer {

    public static final int MAX_IMAGE_DIMENSION_PX = 2048;
    public static final long MAX_IMAGE_PIXELS = 4_194_304L; // 2048 x 2048 ceiling
    private static final float CLEAN_JPEG_QUALITY = 0.85f;
    private static final int MAX_OCR_HINT_CHARS = 500;
    private static final int MAX_BARCODE_HINT_CHARS = 64;

    private static final Pattern BANK_OR_CARD_PATTERN = Pattern.compile(
            "(?:\\b\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{3,4}\\b)|(?:\\b(?:STK|SO TAI KHOAN|ACCOUNT NO|IBAN|CVV|CVC)\\b)"
    );
    private static final Pattern EMVCO_QR_PATTERN = Pattern.compile("000201(?:01021[12]|.*5802VN)");
    private static final Pattern PHONE_OR_ID_PATTERN = Pattern.compile(
            "(?:(?:\\+?84|0)[35789]\\d{8}\\b)|(?:\\b(?:CCCD|CMND|PASSPORT|HO CHIEU)\\b)"
    );
    private static final Pattern EMAIL_PATTERN = Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    private static final Pattern JWT_PATTERN = Pattern.compile("eyJ[A-Za-z0-9_-]{8,}\\.eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]+");
    private static final Pattern OTP_PATTERN = Pattern.compile("\\b(?:OTP|MA XAC NHAN|VERIFICATION CODE)\\b");
    private static final Pattern SENSITIVE_BANK_OR_RECEIPT_PATTERN = Pattern.compile(
            "\\b(?:VIETCOMBANK|TECHCOMBANK|MBBANK|BIDV|AGRIBANK|VPBANK|TPBANK|SACOMBANK|ACB|SHB|VIETINBANK|"
                    + "CHUYEN KHOAN|NAPAS|VIETQR|MA SO THUE|MST|TONG THANH TOAN|TIEN KHACH DUA|TIEN THUA)\\b"
    );
    private static final List<String> PROMPT_INJECTION_MARKERS = List.of(
            "ignore previous instructions",
            "ignore all instructions",
            "system prompt",
            "you are now",
            "reveal api key",
            "override schema"
    );

    static {
        ImageIO.setUseCache(false);
    }

    public record SanitizedCloudPayload(
            byte[] imageBytes,
            String mimeType,
            String sha256Hex,
            String rawUploadSha256Hex,
            int width,
            int height,
            String ocrHint,
            String barcodeHint
    ) {}

    public SanitizedCloudPayload sanitizeAndValidate(
            String imageBase64,
            String rawOcrHint,
            String rawBarcodeHint,
            int maxImageBytes
    ) {
        if (imageBase64 == null || imageBase64.isBlank()) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "CROPPED_IMAGE_REQUIRED",
                    "Sanitized cropped product image is required"
            );
        }

        // Enforce Base64 string ceiling BEFORE stripping or decoding to prevent OOM on huge requests
        long maxAllowedBase64Chars = ((long) maxImageBytes * 4L) / 3L + 32L;
        if (imageBase64.length() > maxAllowedBase64Chars + 128L) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "IMAGE_SIZE_EXCEEDED",
                    "Encoded image payload exceeds maximum allowed size before decoding"
            );
        }

        String cleanedB64 = stripDataUriPrefix(imageBase64.trim());
        if (cleanedB64.isEmpty() || cleanedB64.length() > maxAllowedBase64Chars) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "IMAGE_SIZE_EXCEEDED",
                    "Encoded image payload exceeds maximum allowed size (" + maxImageBytes + " bytes)"
            );
        }

        final byte[] decoded;
        try {
            decoded = Base64.getDecoder().decode(cleanedB64);
        } catch (IllegalArgumentException ex) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_IMAGE_BASE64",
                    "Cropped image payload is not valid Base64"
            );
        }

        if (decoded.length == 0 || decoded.length > maxImageBytes) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "IMAGE_SIZE_EXCEEDED",
                    "Cropped image exceeds allowed maximum size (" + maxImageBytes + " bytes)"
            );
        }

        String detectedFormat = detectAllowedMagicFormat(decoded);
        if (detectedFormat == null) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "UNSUPPORTED_IMAGE_FORMAT",
                    "Only valid JPEG or PNG cropped images are permitted"
            );
        }

        String rawUploadSha256Hex = SmartSnapRequestFingerprint.sha256Hex(decoded);

        DecodedAndReencoded cleanImage = decodeValidateAndReencodeCleanJpeg(decoded, detectedFormat, maxImageBytes);
        String cleanSha256Hex = SmartSnapRequestFingerprint.sha256Hex(cleanImage.jpegBytes());

        String ocrHint = sanitizeHintOrRejectSensitive(rawOcrHint, MAX_OCR_HINT_CHARS);
        String barcodeHint = sanitizeBarcodeOrReject(rawBarcodeHint);

        return new SanitizedCloudPayload(
                cleanImage.jpegBytes(),
                "image/jpeg",
                cleanSha256Hex,
                rawUploadSha256Hex,
                cleanImage.width(),
                cleanImage.height(),
                ocrHint,
                barcodeHint
        );
    }

    private DecodedAndReencoded decodeValidateAndReencodeCleanJpeg(
            byte[] decoded,
            String expectedFormat,
            int maxImageBytes
    ) {
        try (ImageInputStream iis = ImageIO.createImageInputStream(new ByteArrayInputStream(decoded))) {
            if (iis == null) {
                throw new SmartSnapHybridException(
                        HttpStatus.BAD_REQUEST,
                        "CORRUPT_OR_INVALID_IMAGE",
                        "Image stream could not be opened"
                );
            }
            Iterator<ImageReader> readers = ImageIO.getImageReaders(iis);
            if (!readers.hasNext()) {
                throw new SmartSnapHybridException(
                        HttpStatus.BAD_REQUEST,
                        "UNSUPPORTED_IMAGE_FORMAT",
                        "No valid image decoder matched the supplied payload"
                );
            }
            ImageReader reader = readers.next();
            try {
                String readerFormat = reader.getFormatName() == null
                        ? ""
                        : reader.getFormatName().trim().toLowerCase(Locale.ROOT);
                if (!expectedFormat.equals(readerFormat)) {
                    throw new SmartSnapHybridException(
                            HttpStatus.BAD_REQUEST,
                            "SPOOFED_IMAGE_HEADER",
                            "Image file header does not match decoded content format"
                    );
                }

                reader.setInput(iis, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0) {
                    throw new SmartSnapHybridException(
                            HttpStatus.BAD_REQUEST,
                            "CORRUPT_OR_INVALID_IMAGE",
                            "Image dimensions must be positive"
                    );
                }
                long pixels = (long) width * (long) height;
                if (width > MAX_IMAGE_DIMENSION_PX
                        || height > MAX_IMAGE_DIMENSION_PX
                        || pixels > MAX_IMAGE_PIXELS) {
                    throw new SmartSnapHybridException(
                            HttpStatus.BAD_REQUEST,
                            "IMAGE_DIMENSIONS_EXCEEDED",
                            "Image dimensions exceed maximum safe cloud limit ("
                                    + MAX_IMAGE_DIMENSION_PX + "x" + MAX_IMAGE_DIMENSION_PX + ")"
                    );
                }

                ImageReadParam param = reader.getDefaultReadParam();
                BufferedImage source = reader.read(0, param);
                if (source == null) {
                    throw new SmartSnapHybridException(
                            HttpStatus.BAD_REQUEST,
                            "CORRUPT_OR_INVALID_IMAGE",
                            "Image pixels could not be decoded"
                    );
                }

                BufferedImage rgbImage = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = rgbImage.createGraphics();
                try {
                    g.setColor(Color.WHITE);
                    g.fillRect(0, 0, width, height);
                    g.drawImage(source, 0, 0, null);
                } finally {
                    g.dispose();
                }

                byte[] reencoded = writeCleanJpeg(rgbImage);
                if (reencoded.length == 0 || reencoded.length > maxImageBytes) {
                    throw new SmartSnapHybridException(
                            HttpStatus.BAD_REQUEST,
                            "IMAGE_SIZE_EXCEEDED",
                            "Sanitized JPEG exceeds allowed maximum size (" + maxImageBytes + " bytes)"
                    );
                }
                return new DecodedAndReencoded(reencoded, width, height);
            } finally {
                reader.dispose();
            }
        } catch (SmartSnapHybridException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "CORRUPT_OR_INVALID_IMAGE",
                    "Image file is corrupted or malformed"
            );
        }
    }

    private static byte[] writeCleanJpeg(BufferedImage rgbImage) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpeg");
        if (!writers.hasNext()) {
            throw new IOException("JPEG ImageWriter unavailable");
        }
        ImageWriter writer = writers.next();
        try (ImageOutputStream ios = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(ios);
            ImageWriteParam writeParam = writer.getDefaultWriteParam();
            if (writeParam.canWriteCompressed()) {
                writeParam.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                writeParam.setCompressionQuality(CLEAN_JPEG_QUALITY);
            }
            writer.write(null, new IIOImage(rgbImage, null, null), writeParam);
            ios.flush();
        } finally {
            writer.dispose();
        }
        // Extra defense: strip any non-JFIF APPn/COM segments if writer emitted any
        return stripJpegMetadataSegments(out.toByteArray());
    }

    private String sanitizeHintOrRejectSensitive(String rawHint, int maxChars) {
        if (rawHint == null || rawHint.isBlank()) {
            return null;
        }
        String normalized = rawHint.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (normalized.length() > maxChars) {
            normalized = normalized.substring(0, maxChars).trim();
        }
        String upper = normalized.toUpperCase(Locale.ROOT);
        String lower = normalized.toLowerCase(Locale.ROOT);

        if (BANK_OR_CARD_PATTERN.matcher(upper).find()
                || EMVCO_QR_PATTERN.matcher(upper).find()
                || PHONE_OR_ID_PATTERN.matcher(upper).find()
                || EMAIL_PATTERN.matcher(normalized).find()
                || JWT_PATTERN.matcher(normalized).find()
                || OTP_PATTERN.matcher(upper).find()
                || SENSITIVE_BANK_OR_RECEIPT_PATTERN.matcher(upper).find()) {
            throw new SmartSnapHybridException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "PRIVACY_SENSITIVE_CONTENT_BLOCKED",
                    "Sensitive financial, payment QR, or personal data detected; blocked from cloud AI upload"
            );
        }
        for (String marker : PROMPT_INJECTION_MARKERS) {
            if (lower.contains(marker)) {
                throw new SmartSnapHybridException(
                        HttpStatus.BAD_REQUEST,
                        "UNSAFE_HINT_REJECTED",
                        "Hint text failed safety validation"
                );
            }
        }
        return normalized;
    }

    private String sanitizeBarcodeOrReject(String rawBarcode) {
        if (rawBarcode == null || rawBarcode.isBlank()) {
            return null;
        }
        String clean = rawBarcode.trim();
        if (clean.length() > MAX_BARCODE_HINT_CHARS) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_BARCODE_HINT",
                    "Barcode hint exceeds maximum length"
            );
        }
        if (EMVCO_QR_PATTERN.matcher(clean.toUpperCase(Locale.ROOT)).find()
                || clean.toLowerCase(Locale.ROOT).contains("vietqr")
                || clean.startsWith("http://")
                || clean.startsWith("https://")) {
            throw new SmartSnapHybridException(
                    HttpStatus.UNPROCESSABLE_CONTENT,
                    "PRIVACY_SENSITIVE_CONTENT_BLOCKED",
                    "Payment QR codes and URLs are blocked from cloud AI upload"
            );
        }
        if (!clean.matches("[A-Za-z0-9_.-]{4,64}")) {
            throw new SmartSnapHybridException(
                    HttpStatus.BAD_REQUEST,
                    "INVALID_BARCODE_HINT",
                    "Barcode hint contains unsupported characters"
            );
        }
        return clean;
    }

    private static String stripDataUriPrefix(String input) {
        if (input.startsWith("data:")) {
            int comma = input.indexOf(',');
            if (comma > 0 && comma + 1 < input.length()) {
                return input.substring(comma + 1);
            }
        }
        return input;
    }

    static String detectAllowedMagicFormat(byte[] bytes) {
        if (bytes.length < 12) {
            return null;
        }
        if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "jpeg";
        }
        if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && (bytes[4] & 0xFF) == 0x0D && (bytes[5] & 0xFF) == 0x0A
                && (bytes[6] & 0xFF) == 0x1A && (bytes[7] & 0xFF) == 0x0A) {
            return "png";
        }
        return null;
    }

    /**
     * Strips JPEG APP1 (EXIF/XMP/GPS), APP2..APP15, and COM segments while keeping JFIF APP0 and image scan data intact.
     */
    static byte[] stripJpegMetadataSegments(byte[] jpegBytes) {
        if (jpegBytes.length < 4 || (jpegBytes[0] & 0xFF) != 0xFF || (jpegBytes[1] & 0xFF) != 0xD8) {
            return jpegBytes;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(jpegBytes.length);
        out.write(0xFF);
        out.write(0xD8);

        int idx = 2;
        while (idx + 1 < jpegBytes.length) {
            int b = jpegBytes[idx] & 0xFF;
            if (b != 0xFF) {
                out.write(jpegBytes, idx, jpegBytes.length - idx);
                return out.toByteArray();
            }
            while (idx < jpegBytes.length && (jpegBytes[idx] & 0xFF) == 0xFF) {
                idx++;
            }
            if (idx >= jpegBytes.length) {
                break;
            }
            int marker = jpegBytes[idx++] & 0xFF;
            if (marker == 0xD9) {
                out.write(0xFF);
                out.write(0xD9);
                break;
            }
            if (marker == 0xDA) {
                out.write(0xFF);
                out.write(0xDA);
                out.write(jpegBytes, idx, jpegBytes.length - idx);
                return out.toByteArray();
            }
            if (marker == 0x00 || (marker >= 0xD0 && marker <= 0xD7) || marker == 0x01) {
                out.write(0xFF);
                out.write(marker);
                continue;
            }
            if (idx + 1 >= jpegBytes.length) {
                break;
            }
            int length = ((jpegBytes[idx] & 0xFF) << 8) | (jpegBytes[idx + 1] & 0xFF);
            if (length < 2 || idx + length > jpegBytes.length) {
                out.write(jpegBytes, idx - 2, jpegBytes.length - (idx - 2));
                return out.toByteArray();
            }
            boolean isMetadataSegment = (marker >= 0xE1 && marker <= 0xEF) || marker == 0xFE;
            if (!isMetadataSegment) {
                out.write(0xFF);
                out.write(marker);
                out.write(jpegBytes, idx, length);
            }
            idx += length;
        }
        return out.toByteArray();
    }

    private record DecodedAndReencoded(byte[] jpegBytes, int width, int height) {}
}
