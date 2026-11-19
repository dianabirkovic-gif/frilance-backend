package com.frilanceos.backend.targets;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;

class CreativeFilesTest {

    private static byte[] bytes(int... values) {
        byte[] out = new byte[CreativeFiles.HEADER_BYTES];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) values[i];
        }
        return Arrays.copyOf(out, out.length);
    }

    private static final byte[] PNG = bytes(0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A);
    private static final byte[] JPG = bytes(0xFF, 0xD8, 0xFF, 0xE0);
    private static final byte[] MP4 = bytes(0, 0, 0, 0x18, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm');
    private static final byte[] WEBM = bytes(0x1A, 0x45, 0xDF, 0xA3);
    private static final byte[] HTML = "<html><script>alert(1)".getBytes();

    @Test
    void acceptsAnImageAndAVideoWhoseBytesMatchTheirExtension() {
        assertThat(CreativeFiles.verified("banner.PNG", PNG)).hasValueSatisfying(type -> {
            assertThat(type.kind()).isEqualTo(CreativeKind.IMAGE);
            assertThat(type.contentType()).isEqualTo("image/png");
        });
        assertThat(CreativeFiles.verified("photo.jpeg", JPG)).isPresent();
        assertThat(CreativeFiles.verified("reel.mp4", MP4)).hasValueSatisfying(type ->
                assertThat(type.kind()).isEqualTo(CreativeKind.VIDEO));
        assertThat(CreativeFiles.verified("clip.mov", MP4)).isPresent();
        assertThat(CreativeFiles.verified("clip.webm", WEBM)).isPresent();
    }

    /** The point of the signature check: a harmless name over hostile bytes is refused. */
    @Test
    void refusesBytesThatAreNotWhatTheNameSays() {
        assertThat(CreativeFiles.verified("innocent.png", HTML)).isEmpty();
        assertThat(CreativeFiles.verified("innocent.mp4", HTML)).isEmpty();
        assertThat(CreativeFiles.verified("video.mp4", PNG)).isEmpty();
        assertThat(CreativeFiles.verified("empty.jpg", new byte[0])).isEmpty();
    }

    @Test
    void refusesAnythingScriptableOrUnlisted() {
        assertThat(CreativeFiles.verified("logo.svg", HTML)).isEmpty();
        assertThat(CreativeFiles.verified("page.html", HTML)).isEmpty();
        assertThat(CreativeFiles.verified("run.exe", bytes('M', 'Z'))).isEmpty();
        assertThat(CreativeFiles.verified("noextension", PNG)).isEmpty();
    }

    @Test
    void videoMayBeLargerThanAnImage() {
        assertThat(CreativeFiles.maxBytes(CreativeKind.VIDEO)).isGreaterThan(CreativeFiles.maxBytes(CreativeKind.IMAGE));
    }
}
