package dev.nquangit.corestra.http.transform;

import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QrDecodeTransformTest {
    private final ValueTransformService service = new ValueTransformService();

    @Test
    void decodesRawDataUriAndPlainBase64Images() {
        byte[] png = QrCodesTest.qrPng("generic QR text");
        String base64 = Base64.getEncoder().encodeToString(png);

        assertEquals("generic QR text", service.applyBytes(png, List.of("qrDecode")).value());
        assertEquals("generic QR text",
                service.apply("data:image/png;base64," + base64, List.of("qrDecode")).value());
        assertEquals("generic QR text", service.apply(base64, List.of("qrDecode")).value());
    }

    @Test
    void preservesBinaryBytesBetweenBase64DecodeAndQrDecode() {
        byte[] png = QrCodesTest.qrPng("binary image");
        String standard = Base64.getEncoder().encodeToString(png);
        String url = Base64.getUrlEncoder().withoutPadding().encodeToString(png);

        assertEquals("binary image", service.apply(standard, List.of("base64Decode", "qrDecode")).value());
        assertEquals("binary image", service.apply(url, List.of("base64UrlDecode", "qrDecode")).value());
        assertEquals("HI", service.apply("aGk=", List.of("base64Decode", "uppercase")).value());
    }

    @Test
    void allModeReturnsEveryDistinctQrAsLines() {
        byte[] png = QrCodesTest.combinedQrPng("first", "second");
        ValueTransformResult result = service.applyBytes(png, List.of("qrDecode:all"));

        assertTrue(result.success(), result.error());
        assertEquals(Set.of("first", "second"), new LinkedHashSet<>(List.of(result.value().split("\n"))));
    }

    @Test
    void validatesArgumentsAndDecodeFailuresWithTransformContext() {
        ValueTransformResult argument = service.applyBytes(QrCodesTest.qrPng("x"), List.of("qrDecode:first"));
        assertFalse(argument.success());
        assertTrue(argument.error().contains("expected qrDecode or qrDecode:all"), argument::error);

        ValueTransformResult noQr = service.applyBytes(QrCodesTest.blankPng(), List.of("qrDecode"));
        assertFalse(noQr.success());
        assertTrue(noQr.error().contains("no QR code found"), noQr::error);

        ValueTransformResult notImage = service.apply("ordinary text", List.of("qrDecode"));
        assertFalse(notImage.success());
        assertTrue(notImage.error().contains("not a readable image"), notImage::error);
    }

    @Test
    void qrDecodeTransitionsRawBytesToTextAndIsNotSendTimeOnly() {
        assertTrue(service.validateBytesChain(List.of("qrDecode")).isEmpty());
        assertEquals("AFTER", service.applyBytes(QrCodesTest.qrPng("after"),
                List.of("qrDecode", "uppercase")).value());
        assertTrue(ValueTransformService.sendTimeOnlyError(List.of("qrDecode")).isEmpty());
    }

    @Test
    void rawBodyHoldingBase64TextDecodes() {
        // A BODY_RAW extract of a JSON-less Base64 body arrives as bytes, not as an image.
        String base64 = Base64.getEncoder().encodeToString(QrCodesTest.qrPng("raw base64"));
        assertEquals("raw base64", service.applyBytes(
                base64.getBytes(java.nio.charset.StandardCharsets.US_ASCII), List.of("qrDecode")).value());
    }
}
