package com.frilanceos.backend.contentplan;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Where a publication goes out. A post that is cross-posted carries several —
 * the same Reels to Instagram, Facebook and TikTok is one line in the plan,
 * not three, because it is one piece of work for the SMM.
 *
 * <p>Kept apart from {@link PostType}: the type says what the piece is
 * (Reels, Stories, carousel), the platforms say where it is published.
 * {@code PostType.TIKTOK} predates this and stays for old rows.
 */
public enum SocialPlatform {
    INSTAGRAM,
    FACEBOOK,
    TIKTOK,
    YOUTUBE,
    TELEGRAM,
    THREADS,
    LINKEDIN,
    PINTEREST;

    /** Stored form: names in declaration order, comma-separated, no duplicates. */
    public static String join(Collection<SocialPlatform> platforms) {
        Set<SocialPlatform> unique = platforms == null || platforms.isEmpty()
                ? EnumSet.noneOf(SocialPlatform.class)
                : EnumSet.copyOf(platforms);
        StringBuilder joined = new StringBuilder();
        for (SocialPlatform platform : unique) {
            if (!joined.isEmpty()) {
                joined.append(',');
            }
            joined.append(platform.name());
        }
        return joined.toString();
    }

    /** Unknown names are skipped rather than failing the whole read. */
    public static List<SocialPlatform> split(String stored) {
        List<SocialPlatform> platforms = new ArrayList<>();
        if (stored == null || stored.isBlank()) {
            return platforms;
        }
        for (String part : stored.split(",")) {
            String name = part.trim().toUpperCase(Locale.ROOT);
            for (SocialPlatform platform : values()) {
                if (platform.name().equals(name) && !platforms.contains(platform)) {
                    platforms.add(platform);
                }
            }
        }
        return platforms;
    }

    /** What a post goes to when nobody picked: TikTok for a TikTok, Instagram otherwise. */
    public static List<SocialPlatform> defaultFor(PostType type) {
        return List.of(type == PostType.TIKTOK ? TIKTOK : INSTAGRAM);
    }
}
