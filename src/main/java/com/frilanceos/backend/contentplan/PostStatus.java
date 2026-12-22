package com.frilanceos.backend.contentplan;

/**
 * FR-08's publication lifecycle. The SRS sketches it as "заплановано → в
 * роботі → знято/опубліковано" and marks that sequence as an example
 * ("наприклад"); these four states are that flow with the review step the
 * agency actually has, and they are what the dashboard's weekly strip and its
 * seeded data already speak.
 *
 * <p>Declaration order is the cycle order — {@code DRAFT} is what a new post
 * starts as, {@code PUBLISHED} is "done" for every count and the only state
 * that may carry a rating (see {@link Post#rate}).
 */
public enum PostStatus {
    DRAFT,
    /** «Перевірка в агенції»: the owner or a project manager looks first. Agencies only; the client doesn't see it. */
    CHECK,
    /** «На погодженні клієнта»: in the client's cabinet. */
    REVIEW,
    READY,
    PUBLISHED
}
