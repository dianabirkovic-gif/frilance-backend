package com.frilanceos.backend.contentplan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.frilanceos.backend.common.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * The note column is the only place this schema stores markup, and this class
 * is the reason that is safe (#24). These are the cases that decide it — a
 * change here that makes one of them pass differently is a change to what an
 * attacker can put in another member's browser.
 */
class PostNoteSanitizerTest {

    @Test
    void keepsTheFormattingTheEditorCanProduce() {
        String note = "<p><strong>Бренд</strong> <em>tone of voice</em>: <u>тепло</u></p>"
                + "<ul><li>без офіціозу</li><li>коротко</li></ul>"
                + "<ol><li>гачок</li><li>цінність</li></ol>";

        assertThat(PostNoteSanitizer.sanitize(note)).isEqualTo(note);
    }

    /**
     * Emoji are text, not markup, and they survive — but not byte for byte.
     * The sanitizer re-encodes characters outside the BMP as numeric
     * references, so 🔥 is stored as {@code &#x1f525;}. That is the same
     * character to every HTML consumer, including the editor that reads it
     * back, and re-sanitizing is stable, so it round-trips.
     *
     * <p>Cyrillic is left alone — it is inside the BMP. Only the emoji change
     * shape, which is worth knowing before anybody greps this column or reads
     * a note anywhere other than an HTML context.
     */
    @Test
    void keepsEmojiAsCharacterReferences() {
        String sanitized = PostNoteSanitizer.sanitize("<p>Готово 🎉 повний вогонь 🔥</p>");

        assertThat(sanitized).isEqualTo("<p>Готово &#x1f389; повний вогонь &#x1f525;</p>");
        assertThat(PostNoteSanitizer.sanitize(sanitized)).isEqualTo(sanitized);
    }

    @Test
    void dropsScriptsEntirely() {
        String sanitized = PostNoteSanitizer.sanitize("<p>Бриф</p><script>alert('xss')</script>");

        assertThat(sanitized).isEqualTo("<p>Бриф</p>");
        assertThat(sanitized).doesNotContain("alert");
    }

    /**
     * The policy allows elements and <em>no attributes at all</em>, which is
     * what makes the handler vectors uninteresting: there is nowhere to put
     * them.
     */
    @Test
    void stripsEveryAttributeIncludingTheHandlers() {
        String sanitized = PostNoteSanitizer.sanitize(
                "<p onclick=\"steal()\" style=\"position:fixed\" class=\"x\">Текст</p>");

        assertThat(sanitized).isEqualTo("<p>Текст</p>");
    }

    @Test
    void dropsElementsTheEditorCannotProduce() {
        String sanitized = PostNoteSanitizer.sanitize(
                "<p>Ок</p><img src=x onerror=alert(1)><iframe src=\"https://evil.example\"></iframe>"
                        + "<a href=\"javascript:alert(1)\">клік</a>");

        // The anchor's text survives — only the element and its href go.
        assertThat(sanitized).contains("<p>Ок</p>").contains("клік");
        assertThat(sanitized).doesNotContain("<img").doesNotContain("<iframe").doesNotContain("javascript:");
    }

    /**
     * The property the length cap exists for: whatever this class accepts, it
     * accepts again. The post form resubmits the stored note verbatim whenever
     * any other field is edited, so a note that saves once and then fails
     * validation locks the post out of every future edit — which is exactly
     * what measuring the raw request did.
     */
    @Test
    void whateverItAcceptsItAcceptsAgain() {
        // Escaping inflates: quotes/apostrophes ~1.6x, emoji ~4.5x. Both are
        // built right up against the limit so a regression to raw-length
        // measurement fails here.
        String punctuation = "<p>" + "\"цитата\" та 'апостроф' = 5% ".repeat(350) + "</p>";
        String emoji = "<p>" + "🔥".repeat(2000) + "</p>";

        for (String raw : new String[] { punctuation, emoji }) {
            String stored = PostNoteSanitizer.sanitize(raw);
            assertThat(stored).isNotNull();
            assertThat(stored.length()).isLessThanOrEqualTo(PostNoteSanitizer.MAX_LENGTH);
            // The round trip the drawer performs on every unrelated edit.
            assertThat(PostNoteSanitizer.sanitize(stored)).isEqualTo(stored);
        }
    }

    @Test
    void rejectsANoteThatIsTooLongOnceFormatted() {
        // Under the raw limit, over it once escaped — the case that used to be
        // accepted and then became unsaveable.
        String raw = "<p>" + "🔥".repeat(4000) + "</p>";
        assertThat(raw.length()).isLessThan(PostNoteSanitizer.MAX_LENGTH);

        assertThatThrownBy(() -> PostNoteSanitizer.sanitize(raw))
                .isInstanceOf(ApiException.class)
                .satisfies(thrown -> {
                    ApiException api = (ApiException) thrown;
                    assertThat(api.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    // Tagged so the drawer can say it in Ukrainian.
                    assertThat(api.getCode()).isEqualTo(PostNoteSanitizer.TOO_LONG_CODE);
                });
    }

    @Test
    void treatsAnEmptyEditorAsNoNoteAtAll() {
        assertThat(PostNoteSanitizer.sanitize(null)).isNull();
        assertThat(PostNoteSanitizer.sanitize("")).isNull();
        assertThat(PostNoteSanitizer.sanitize("<p></p>")).isNull();
        assertThat(PostNoteSanitizer.sanitize("<p>   </p>")).isNull();
        assertThat(PostNoteSanitizer.sanitize("<p>&nbsp;</p>")).isNull();
        assertThat(PostNoteSanitizer.sanitize("<ul><li></li></ul>")).isNull();
        // ...but a note whose entire content is one emoji is a note.
        assertThat(PostNoteSanitizer.sanitize("<p>🔥</p>")).isEqualTo("<p>&#x1f525;</p>");
    }
}
