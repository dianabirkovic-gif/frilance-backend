package com.frilanceos.backend.targets;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * What may be uploaded as a creative, and what it is <em>served</em> as.
 *
 * <p>Both the extension and the file's leading bytes must agree: the extension
 * picks the content type and kind, and the signature proves the bytes are that
 * kind of file. The browser's own claim about the type is never used. Nothing
 * scriptable is on the list — SVG in particular is excluded, it can carry
 * script — and a file whose name says {@code .png} but whose bytes are HTML is
 * refused rather than stored under a harmless-looking type.
 */
public final class CreativeFiles {

    /** Images stay small; video gets its own, larger, bound. */
    public static final long MAX_IMAGE_BYTES = 10L * 1024 * 1024;
    public static final long MAX_VIDEO_BYTES = 100L * 1024 * 1024;

    /** How many leading bytes the signature checks need. */
    public static final int HEADER_BYTES = 16;

    public record Type(CreativeKind kind, String contentType) {
    }

    private static final Map<String, Type> BY_EXTENSION = Map.of(
            "png", new Type(CreativeKind.IMAGE, "image/png"),
            "jpg", new Type(CreativeKind.IMAGE, "image/jpeg"),
            "jpeg", new Type(CreativeKind.IMAGE, "image/jpeg"),
            "gif", new Type(CreativeKind.IMAGE, "image/gif"),
            "webp", new Type(CreativeKind.IMAGE, "image/webp"),
            "mp4", new Type(CreativeKind.VIDEO, "video/mp4"),
            "mov", new Type(CreativeKind.VIDEO, "video/quicktime"),
            "webm", new Type(CreativeKind.VIDEO, "video/webm"));

    private CreativeFiles() {
    }

    static String extensionOf(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** The type for this name when both its extension is allowed and the bytes match it. */
    public static Optional<Type> verified(String name, byte[] header) {
        String ext = extensionOf(name);
        Type type = BY_EXTENSION.get(ext);
        if (type == null || !matchesSignature(ext, header)) {
            return Optional.empty();
        }
        return Optional.of(type);
    }

    public static long maxBytes(CreativeKind kind) {
        return kind == CreativeKind.VIDEO ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES;
    }

    static boolean matchesSignature(String ext, byte[] h) {
        return switch (ext) {
            case "png" -> startsWith(h, 0, 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A);
            case "jpg", "jpeg" -> startsWith(h, 0, 0xFF, 0xD8, 0xFF);
            case "gif" -> startsWith(h, 0, 'G', 'I', 'F', '8') && h.length > 5
                    && (h[4] == '7' || h[4] == '9') && h[5] == 'a';
            case "webp" -> startsWith(h, 0, 'R', 'I', 'F', 'F') && startsWith(h, 8, 'W', 'E', 'B', 'P');
            // ISO base media: a 4-byte box size, then the "ftyp" box.
            case "mp4", "mov" -> startsWith(h, 4, 'f', 't', 'y', 'p') || startsWith(h, 4, 'm', 'o', 'o', 'v')
                    || startsWith(h, 4, 'w', 'i', 'd', 'e') || startsWith(h, 4, 'f', 'r', 'e', 'e');
            case "webm" -> startsWith(h, 0, 0x1A, 0x45, 0xDF, 0xA3);
            default -> false;
        };
    }

    private static boolean startsWith(byte[] h, int offset, int... expected) {
        if (h.length < offset + expected.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if ((h[offset + i] & 0xFF) != expected[i]) {
                return false;
            }
        }
        return true;
    }
}
