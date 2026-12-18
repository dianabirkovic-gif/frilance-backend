package com.frilanceos.backend.common.mail;

/**
 * The one way the app sends e-mail. Plain text only. Implementations must not
 * throw on a delivery failure — callers fire and forget (a password-reset
 * request answers the same whether or not the mail went out), so a failure is
 * logged, never surfaced.
 */
public interface OutgoingMail {

    void send(String to, String subject, String textBody);
}
