package com.frilanceos.backend.clients.dto;

/** Whose money a client's revenue figure is. Serialised by name: the JSON stays "AGENCY" / "PERSONAL". */
public enum RevenueScope {
    /** The owner's whole picture: the agency's service cost. */
    AGENCY,
    /** A member's own settled pay from the client. */
    PERSONAL
}
