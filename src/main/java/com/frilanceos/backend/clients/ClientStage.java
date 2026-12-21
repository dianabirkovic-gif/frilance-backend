package com.frilanceos.backend.clients;

/**
 * The client's path, walked once: first talk, contract, preparation (brief, access, first shoot),
 * the monthly work itself, and its end — a pause or the finish. Set by the owner by hand; the
 * month-to-month work is tracked separately, by {@link ClientMonthService}.
 */
public enum ClientStage {
    INTRO,
    CONTRACT,
    PREPARATION,
    ACTIVE,
    PAUSED,
    FINISHED
}
