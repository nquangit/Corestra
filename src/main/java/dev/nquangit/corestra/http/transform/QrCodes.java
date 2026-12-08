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
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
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
    private static final long MAX_PIXELS = 40_000_000L;
    private static final String IMAGE_ERROR = "input is not a readable image (PNG, JPEG, GIF or BMP)";
    private static final String BASE64_ERROR =
            "expected image bytes, a data:image/...;base64 URI, or Base64 image data";
    private static final Pattern DATA_URI = Pattern.compile(
            "^data:image/[^;,\\s]+;base64,(.*)$", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Map<DecodeHintType, Object> HINTS = Map.of(
            DecodeHintType.TRY_HARDER, true,
            DecodeHintType.CHARACTER_SET, "UTF-8",
            DecodeHintType.ALSO_INVERTED, true);

    private QrCodes() {
    }

    /** Decodes one QR, or all distinct QR texts in reader order when {@code all} is true. */
    public static List<String> decode(byte[] image, boolean all) {
        if (image == null || image.length == 0) {
            throw new IllegalArgumentException("input is empty");
        }
        // Dimensions come from the header before any raster is allocated: a tiny hostile PNG may declare 100k x 100k.
        long pixels;
        BufferedImage buffered = null;
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(image))) {
            Iterator<ImageReader> readers = input == null ? null : ImageIO.getImageReaders(input);
            if (readers == null || !readers.hasNext()) {
                throw new IOException("no image reader");
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels <= MAX_PIXELS) {
                    buffered = reader.read(0);
                }
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException exception) {
            throw new IllegalArgumentException(IMAGE_ERROR, exception);
        }
        if (pixels > MAX_PIXELS) {
            throw new IllegalArgumentException("image exceeds 40000000 pixels");
        }
        return decode(buffered, all);
    }

    /** Decodes one QR, or all distinct QR texts in reader order when {@code all} is true. */
    public static List<String> decode(BufferedImage image, boolean all) {
        if (image == null) {
            throw new IllegalArgumentException(IMAGE_ERROR);
        }
        int width = image.getWidth();
        int height = image.getHeight();
        if ((long) width * height > MAX_PIXELS) {
            throw new IllegalArgumentException("image exceeds 40000000 pixels");
        }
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
        Matcher dataUri = DATA_URI.matcher(text);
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
}
