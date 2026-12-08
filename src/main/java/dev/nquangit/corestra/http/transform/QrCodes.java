package dev.nquangit.corestra.http.transform;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import com.google.zxing.qrcode.QRCodeReader;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Decodes QR text from common raster images without interpreting the payload. */
public final class QrCodes {
    /** QR-sized pixel cap (~10 bytes per pixel while decoding); still fits a 3840x2160 screenshot. */
    public static final long MAX_PIXELS = 4096L * 2048L;
    /** Encoded image size cap. */
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    private static final String IMAGE_ERROR = "input is not a readable image (PNG, JPEG, GIF or BMP)";
    private static final String BASE64_ERROR =
            "expected image bytes, a data:image/...;base64 URI, or Base64 image data";
    private static final Pattern DATA_URI = Pattern.compile(
            "^data:image/[^;,\\s]+(?:;[^;,]*)*;base64,(.*)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Map<DecodeHintType, Object> HINTS = Map.of(
            DecodeHintType.TRY_HARDER, true,
            DecodeHintType.CHARACTER_SET, "UTF-8",
            DecodeHintType.ALSO_INVERTED, true);

    private QrCodes() {
    }

    /**
     * Decodes one QR, or all distinct QR texts in reader order when {@code all} is true. Bytes that are not an
     * image but ASCII Base64 or a {@code data:image} URI (a raw Base64 body) are decoded once more as such.
     */
    public static List<String> decode(byte[] image, boolean all) {
        return decode(image, all, true);
    }

    /** Rejects images over {@link #MAX_PIXELS}; call before allocating any raster. */
    public static void checkSize(int width, int height) {
        if ((long) width * height > MAX_PIXELS) {
            throw new SizeException("image exceeds " + MAX_PIXELS + " pixels; crop it to the QR code");
        }
    }

    private static List<String> decode(byte[] image, boolean all, boolean textFallback) {
        if (image == null || image.length == 0) {
            throw new IllegalArgumentException("input is empty");
        }
        if (image.length > MAX_BYTES) {
            throw new IllegalArgumentException("image exceeds " + MAX_BYTES + " bytes");
        }
        BufferedImage buffered = read(image);
        if (buffered != null) {
            return decode(buffered, all);
        }
        if (!textFallback || !isAscii(image)) {
            throw new IllegalArgumentException(IMAGE_ERROR);
        }
        byte[] decoded;
        try {
            decoded = imageBytes(new String(image, StandardCharsets.US_ASCII));
        } catch (IllegalArgumentException notBase64) {
            throw new IllegalArgumentException(IMAGE_ERROR);
        }
        return decode(decoded, all, false);
    }

    /** Reads the image, or returns null when no ImageIO reader recognises the bytes. */
    private static BufferedImage read(byte[] image) {
        // In-memory stream: the default ImageIO cache would copy every image to java.io.tmpdir.
        try (ImageInputStream input = new MemoryCacheImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                // Header dimensions first: a tiny hostile PNG may declare 100k x 100k pixels.
                checkSize(reader.getWidth(0), reader.getHeight(0));
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (SizeException tooLarge) {
            throw tooLarge;
        } catch (IOException | RuntimeException exception) {
            throw new IllegalArgumentException(IMAGE_ERROR, exception);
        }
    }

    private static boolean isAscii(byte[] bytes) {
        for (byte value : bytes) {
            if (value < 0) return false;
        }
        return true;
    }

    /** Decodes one QR, or all distinct QR texts in reader order when {@code all} is true. */
    public static List<String> decode(BufferedImage image, boolean all) {
        if (image == null) {
            throw new IllegalArgumentException(IMAGE_ERROR);
        }
        int width = image.getWidth();
        int height = image.getHeight();
        checkSize(width, height);
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(
                new RGBLuminanceSource(width, height, pixels)));
        try {
            if (!all) {
                return List.of(new QRCodeReader().decode(bitmap, HINTS).getText());
            }
            LinkedHashSet<String> texts = new LinkedHashSet<>();
            for (Result result : new QRCodeMultiReader().decodeMultiple(bitmap, HINTS)) {
                texts.add(result.getText());
            }
            return new ArrayList<>(texts);
        } catch (ReaderException exception) {
            throw new IllegalArgumentException("no QR code found", exception);
        }
    }

    /** Converts a Base64 image string or {@code data:image/...;base64} URI to exact image bytes. */
    public static byte[] imageBytes(String text) {
        if (text == null) {
            throw new IllegalArgumentException(BASE64_ERROR);
        }
        if (text.length() > MAX_BYTES * 2) {
            throw new IllegalArgumentException("image exceeds " + MAX_BYTES + " bytes");
        }
        Matcher dataUri = DATA_URI.matcher(text.strip());
        String encoded = (dataUri.matches() ? dataUri.group(1) : text).replaceAll("\\s", "");
        try {
            return Base64.getDecoder().decode(padded(encoded));
        } catch (IllegalArgumentException standardFailure) {
            try {
                return Base64.getUrlDecoder().decode(padded(encoded));
            } catch (IllegalArgumentException urlFailure) {
                throw new IllegalArgumentException(BASE64_ERROR);
            }
        }
    }

    private static String padded(String encoded) {
        int remainder = encoded.length() % 4;
        if (remainder == 1) {
            throw new IllegalArgumentException(BASE64_ERROR);
        }
        return remainder == 0 ? encoded : encoded + "=".repeat(4 - remainder);
    }

    private static final class SizeException extends IllegalArgumentException {
        private SizeException(String message) {
            super(message);
        }
    }
}
