package com.frilanceos.backend.contentplan;

/**
 * FR-08's publication format ("тип: Reels, Карусель, Stories, пост тощо").
 * A closed enum rather than free text: the AI report generator (FR-15) counts
 * completed publications <em>by type</em>, which a typo-prone string column
 * could not answer.
 */
public enum PostType {
    REELS,
    CAROUSEL,
    POST,
    STORIES,
    TIKTOK
}
