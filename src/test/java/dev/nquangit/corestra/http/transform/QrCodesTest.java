package dev.nquangit.corestra.http.transform;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class QrCodesTest {
    private static final String OTPAUTH = "otpauth://totp/ACME:alice?secret=GEZDGNBVGY3TQOJQ&issuer=ACME";

    @Test
    void decodesOtpauthPaymentAndUtf8TextWithoutInterpretingThem() {
        for (String text : List.of(OTPAUTH, "bitcoin:bc1qexample?amount=0.01", "Tiếng Việt ✓ 日本語",
                "  exact text\n")) {
            assertEquals(List.of(text), QrCodes.decode(qrPng(text), false));
        }
    }

    @Test
    void decodesEveryQrInACombinedImageAndSingleModeReturnsOne() {
        String left = "left QR";
        String right = "right QR";
        byte[] image = combinedQrPng(left, right);

        List<String> all = QrCodes.decode(image, true);
        assertEquals(2, all.size());
        assertEquals(Set.of(left, right), new LinkedHashSet<>(all));
        assertEquals(1, QrCodes.decode(image, false).size());
    }

    @Test
    void reportsEmptyUnreadableAndQrFreeImagesClearly() throws IOException {
        var empty = assertThrows(IllegalArgumentException.class, () -> QrCodes.decode(new byte[0], false));
        assertEquals("input is empty", empty.getMessage());
        var unreadable = assertThrows(IllegalArgumentException.class,
                () -> QrCodes.decode(new byte[]{1, 2, 3}, false));
        assertEquals("input is not a readable image (PNG, JPEG, GIF or BMP)", unreadable.getMessage());

        var noQr = assertThrows(IllegalArgumentException.class, () -> QrCodes.decode(blankPng(), false));
        assertEquals("no QR code found", noQr.getMessage());
    }

    @Test
    void rejectsAnImageDeclaringHugeDimensionsBeforeDecodingIt() throws IOException {
        // A 1x1 PNG whose header claims 100000x100000 pixels: decoding it would need ~40 GB.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "png", out);
        byte[] png = out.toByteArray();
        java.nio.ByteBuffer.wrap(png, 16, 8).putInt(100_000).putInt(100_000);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(png, 12, 17); // IHDR chunk type + data
        java.nio.ByteBuffer.wrap(png, 29, 4).putInt((int) crc.getValue());
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> QrCodes.decode(png, false));
        assertEquals("image exceeds 40000000 pixels", error.getMessage());
    }

    @Test
    void extractsImageBytesFromDataStandardAndUrlBase64() {
        byte[] png = qrPng("payload");
        String base64 = Base64.getEncoder().encodeToString(png);
        String wrapped = base64.substring(0, 40) + "\n  " + base64.substring(40);

        assertArrayEquals(png, QrCodes.imageBytes("DATA:IMAGE/PNG;BASE64," + wrapped));
        assertArrayEquals(png, QrCodes.imageBytes(wrapped));
        assertArrayEquals(png, QrCodes.imageBytes(Base64.getUrlEncoder().withoutPadding().encodeToString(png)));

        var invalid = assertThrows(IllegalArgumentException.class, () -> QrCodes.imageBytes("not%%%base64"));
        assertEquals("expected image bytes, a data:image/...;base64 URI, or Base64 image data",
                invalid.getMessage());
    }

    static byte[] qrPng(String text) {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 300, 300,
                    Map.of(EncodeHintType.CHARACTER_SET, "UTF-8"));
            BufferedImage image = new BufferedImage(matrix.getWidth(), matrix.getHeight(), BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < matrix.getHeight(); y++) {
                for (int x = 0; x < matrix.getWidth(); x++) {
                    image.setRGB(x, y, matrix.get(x, y) ? 0xFF000000 : 0xFFFFFFFF);
                }
            }
            return png(image);
        } catch (Exception exception) {
            throw new AssertionError(exception);
        }
    }

    static byte[] combinedQrPng(String left, String right) {
        try {
            BufferedImage first = ImageIO.read(new java.io.ByteArrayInputStream(qrPng(left)));
            BufferedImage second = ImageIO.read(new java.io.ByteArrayInputStream(qrPng(right)));
            BufferedImage combined = new BufferedImage(640, 300, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = combined.createGraphics();
            graphics.setColor(java.awt.Color.WHITE);
            graphics.fillRect(0, 0, combined.getWidth(), combined.getHeight());
            graphics.drawImage(first, 0, 0, null);
            graphics.drawImage(second, 340, 0, null);
            graphics.dispose();
            return png(combined);
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    static byte[] blankPng() {
        try {
            BufferedImage white = new BufferedImage(120, 120, BufferedImage.TYPE_INT_RGB);
            Graphics2D graphics = white.createGraphics();
            graphics.setColor(java.awt.Color.WHITE);
            graphics.fillRect(0, 0, white.getWidth(), white.getHeight());
            graphics.dispose();
            return png(white);
        } catch (IOException exception) {
            throw new AssertionError(exception);
        }
    }

    private static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }
}
