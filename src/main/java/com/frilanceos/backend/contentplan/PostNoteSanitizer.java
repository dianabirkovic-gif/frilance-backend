package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.exception.ApiException;
import org.owasp.html.HtmlPolicyBuilder;
import org.owasp.html.PolicyFactory;

/**
 * The allowlist every post note passes through on its way into the database
 * (#24). A note is rich text composed in the browser, so it arrives as HTML —
 * and HTML from a client is markup an attacker chooses, not markup this
 * application wrote.
 *
 * <p>The policy is an <em>allowlist of elements with no attributes at all</em>,
 * matching what the editor can produce: paragraphs, line breaks, bold, italic,
 * underline and the two kinds of list. {@code b} and {@code i} are here as the
 * alternate spellings of marks the editor normalizes on paste, not as extra
 * formatting. Everything else is dropped. Because no attribute survives, the usual vectors have nothing to
 * ride in on: there is no {@code href} to make {@code javascript:}, no
 * {@code onerror} to fire, no {@code style} to position an overlay, and no
 * {@code src} to fetch. Widening this list is a security decision — an
 * attribute allowed here is an attribute somebody can put anything into.
 *
 * <p>Emoji are not markup. They are ordinary text characters and pass through
 * untouched, which is the whole reason the note can hold them.
 *
 * <p>This runs on the server on every write, and it is the enforcement. The
 * editor in the browser restricts what a member can <em>type</em>, but the
 * endpoint accepts JSON from anything that has a token, so what the editor
 * allows is a UI convenience and what this class allows is the actual rule.
 */
final class PostNoteSanitizer {

    /**
     * The cap on a stored note, measured <em>after</em> sanitizing — which is
     * the only side that can be measured safely.
     *
     * <p>Validating the raw request instead was a bug: the renderer escapes
     * {@code "}, {@code '}, {@code =}, {@code `} and every non-BMP character
     * into numeric references, so the stored note runs about 1.6× a note with
     * ordinary punctuation and up to 4.5× one full of emoji. A note could pass
     * the check on the way in and then be too long to send back — and the post
     * form resubmits the note it was given whenever any other field is edited,
     * so the post became permanently unsaveable.
     *
     * <p>What makes this cap correct is that it holds over the round trip:
     * sanitizing is idempotent, so a stored note re-submitted unchanged
     * sanitizes to itself, is still ≤ this limit, and is still accepted.
     */
    static final int MAX_LENGTH = 20_000;

    /** Tagged so the UI can say this in the reader's language — see {@code ApiError#code()}. */
    static final String TOO_LONG_CODE = "NOTE_TOO_LONG";

    /**
     * {@code script} and {@code style} are not merely disallowed here — the
     * sanitizer drops their text content too, rather than leaving the script
     * body behind as visible text.
     */
    private static final PolicyFactory POLICY = new HtmlPolicyBuilder()
            .allowElements("p", "br", "strong", "em", "b", "i", "u", "ul", "ol", "li")
            .toFactory();

    /**
     * A note that is only markup — {@code <p></p>}, the empty editor's output,
     * or whitespace — is not a note. Normalizing it to null here means "has a
     * note" stays a null check everywhere else instead of a string comparison
     * that each caller would have to get right.
     */
    static String sanitize(String rawHtml) {
        if (rawHtml == null) {
            return null;
        }
        String sanitized = POLICY.sanitize(rawHtml);
        if (!hasVisibleText(sanitized)) {
            return null;
        }
        if (sanitized.length() > MAX_LENGTH) {
            throw ApiException.badRequest("Note is too long: " + sanitized.length()
                    + " characters once formatted, limit " + MAX_LENGTH).withCode(TOO_LONG_CODE);
        }
        return sanitized;
    }


    /**
     * Whether a note is "nothing" — the rule the browser's editor has to agree
     * with, because the editor decides client-side whether to send a note at
     * all. Its counterpart is {@code richText.ts}'s {@code isBlankNote}; the
     * two are deliberately identical, so a note the editor believes it has is
     * one this class keeps.
     */
    static boolean hasVisibleText(String html) {
        // The tags are gone from the policy's output by definition — anything
        // left between them is what a reader would actually see.
        String text = html.replaceAll("<[^>]*>", "")
                // A non-breaking space is whitespace to a reader, whichever of the
                // three ways it may have been written. Escaped rather than pasted:
                // a literal U+00A0 in source is invisible to the next reader.
                .replace("&nbsp;", " ")
                .replace("&#160;", " ")
                .replace("\u00a0", " ");
        return !text.isBlank();
    }

    private PostNoteSanitizer() {
    }
}
