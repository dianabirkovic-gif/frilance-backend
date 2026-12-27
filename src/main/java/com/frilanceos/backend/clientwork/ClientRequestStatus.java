package com.frilanceos.backend.clientwork;

/** NEW until someone on the team takes it, IN_PROGRESS while they work on it, DONE when it is. */
public enum ClientRequestStatus {
    NEW,
    IN_PROGRESS,
    DONE,
    /** «Не можемо виконати»: the team's reply says why (Diana, Dec 27). */
    DECLINED
}
