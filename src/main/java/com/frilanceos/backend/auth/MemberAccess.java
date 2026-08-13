package com.frilanceos.backend.auth;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/**
 * One member's grant per {@link AppSection}, as a complete matrix: a section
 * missing from the input map reads as {@link AccessLevel#NONE} rather than
 * "unknown", so a caller can never accidentally treat an absent grant as
 * permission.
 *
 * <p>Value type only — persistence lives on {@code UserAccount.access} and
 * the wire format is a plain {@code Map<AppSection, AccessLevel>} in the
 * DTOs, so this stays free of both concerns.
 */
public record MemberAccess(Map<AppSection, AccessLevel> levels) {

    public MemberAccess {
        Map<AppSection, AccessLevel> complete = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            AccessLevel level = levels != null ? levels.get(section) : null;
            complete.put(section, level != null ? level : AccessLevel.NONE);
        }
        levels = Collections.unmodifiableMap(complete);
    }

    /** Every section at the same level — {@code uniform(FULL)} is what an OWNER/FREELANCER gets. */
    public static MemberAccess uniform(AccessLevel level) {
        Map<AppSection, AccessLevel> levels = new EnumMap<>(AppSection.class);
        for (AppSection section : AppSection.values()) {
            levels.put(section, level);
        }
        return new MemberAccess(levels);
    }

    public AccessLevel levelFor(AppSection section) {
        return levels.get(section);
    }

    public boolean canView(AppSection section) {
        return levelFor(section).canView();
    }

    public boolean canEdit(AppSection section) {
        return levelFor(section).canEdit();
    }
}
