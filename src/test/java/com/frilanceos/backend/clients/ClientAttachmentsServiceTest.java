package com.frilanceos.backend.clients;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.frilanceos.backend.common.exception.ApiException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ClientAttachmentsServiceTest {

    private static byte[] bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return out;
    }

    private static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.ISO_8859_1);
    }

    @Test
    void realSignaturesPass() {
        assertThat(ClientAttachmentsService.matchesSignature("pdf", ascii("%PDF-1.7\n"))).isTrue();
        assertThat(ClientAttachmentsService.matchesSignature("png", bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A))).isTrue();
        assertThat(ClientAttachmentsService.matchesSignature("jpg", bytes(0xFF, 0xD8, 0xFF, 0xE0))).isTrue();
        assertThat(ClientAttachmentsService.matchesSignature("jpeg", bytes(0xFF, 0xD8, 0xFF, 0xE1))).isTrue();
        assertThat(ClientAttachmentsService.matchesSignature("gif", ascii("GIF89a"))).isTrue();
        assertThat(ClientAttachmentsService.matchesSignature("gif", ascii("GIF87a"))).isTrue();
        assertThat(ClientAttachmentsService.matchesSignature("webp", ascii("RIFF\0\0\0\0WEBPVP8 "))).isTrue();
        for (String ext : new String[] {"docx", "xlsx", "pptx", "zip"}) {
            assertThat(ClientAttachmentsService.matchesSignature(ext, bytes('P', 'K', 3, 4))).isTrue();
        }
    }

    @Test
    void mismatchedContentIsRejected() {
        assertThat(ClientAttachmentsService.matchesSignature("pdf", ascii("<html><script>"))).isFalse();
        assertThat(ClientAttachmentsService.matchesSignature("png", ascii("<svg xmlns="))).isFalse();
        assertThat(ClientAttachmentsService.matchesSignature("jpg", bytes(0x89, 'P', 'N', 'G'))).isFalse();
        assertThat(ClientAttachmentsService.matchesSignature("gif", ascii("GIF8"))).isFalse();
        assertThat(ClientAttachmentsService.matchesSignature("webp", ascii("RIFF\0\0\0\0WAVEfmt "))).isFalse();
        assertThat(ClientAttachmentsService.matchesSignature("docx", ascii("MZ\u0090\0"))).isFalse();
        assertThat(ClientAttachmentsService.matchesSignature("pdf", new byte[0])).isFalse();
    }

    @Test
    void typesWithoutASignatureStillPassOnExtension() {
        assertThat(ClientAttachmentsService.matchesSignature("txt", ascii("hello"))).isTrue();
    }

    @Test
    void controlCharactersInTheNameAreRejected() {
        assertThatThrownBy(() -> ClientAttachmentsService.displayName("a\r\nSet-Cookie: x.pdf"))
                .isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> ClientAttachmentsService.displayName("bad\u0000.pdf"))
                .isInstanceOf(ApiException.class);
        assertThat(ClientAttachmentsService.displayName("C:\\docs\\brief.pdf")).isEqualTo("brief.pdf");
    }
}
