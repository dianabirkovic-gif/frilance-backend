package com.frilanceos.backend.clients;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the trash's daily purge. The rule itself lives in {@link ClientTrashService#purgeExpired()}. */
@Component
class ClientTrashPurger {

    private static final Logger log = LoggerFactory.getLogger(ClientTrashPurger.class);

    private final ClientTrashService trashService;

    ClientTrashPurger(ClientTrashService trashService) {
        this.trashService = trashService;
    }

    @Scheduled(cron = "${app.trash.purge-cron:0 30 3 * * *}")
    void purge() {
        int purged = trashService.purgeExpired();
        if (purged > 0) {
            log.info("Purged {} client(s) from the trash", purged);
        }
    }
}
