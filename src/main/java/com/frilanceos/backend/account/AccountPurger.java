package com.frilanceos.backend.account;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Runs the daily purge of deleted accounts. The rule itself lives in {@link AccountDeletionService#purgeExpired()}. */
@Component
class AccountPurger {

    private static final Logger log = LoggerFactory.getLogger(AccountPurger.class);

    private final AccountDeletionService deletionService;

    AccountPurger(AccountDeletionService deletionService) {
        this.deletionService = deletionService;
    }

    @Scheduled(cron = "${app.account.purge-cron:0 45 3 * * *}")
    void purge() {
        int purged = deletionService.purgeExpired();
        if (purged > 0) {
            log.info("Purged {} deleted account(s)", purged);
        }
    }
}
