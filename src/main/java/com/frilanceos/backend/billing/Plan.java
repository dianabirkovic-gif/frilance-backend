package com.frilanceos.backend.billing;

import com.frilanceos.backend.auth.WorkMode;

/** The two paid plans, one per work mode. Prices live in {@code app.billing.*}. */
public enum Plan {
    FREELANCER,
    AGENCY;

    public static Plan forWorkMode(WorkMode workMode) {
        return workMode == WorkMode.AGENCY ? AGENCY : FREELANCER;
    }
}
