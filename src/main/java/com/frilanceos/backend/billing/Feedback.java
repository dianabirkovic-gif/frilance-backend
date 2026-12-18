package com.frilanceos.backend.billing;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/** A review a user left from inside the app. */
@Entity
@Table(name = "feedback")
public class Feedback {

    @Id
    @GeneratedValue
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "owner_id", nullable = false)
    private UUID ownerId;

    @Column(nullable = false, length = 4000)
    private String text;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected Feedback() {
    }

    public Feedback(UUID userId, UUID ownerId, String text) {
        this.userId = userId;
        this.ownerId = ownerId;
        this.text = text;
        this.createdAt = Instant.now();
    }

    public String getText() {
        return text;
    }
}
