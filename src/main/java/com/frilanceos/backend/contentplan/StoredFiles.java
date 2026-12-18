package com.frilanceos.backend.contentplan;

import com.frilanceos.backend.common.storage.FileStorage;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Ties stored bytes to the fate of the transaction that writes or removes their row. */
final class StoredFiles {

    private StoredFiles() {
    }

    /** The row is gone once this commits; only then may the bytes go. */
    static void deleteAfterCommit(FileStorage storage, String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            storage.delete(key);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                storage.delete(key);
            }
        });
    }

    /** If the row never commits, the bytes must not outlive it. */
    static void deleteUnlessCommitted(FileStorage storage, String key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    storage.delete(key);
                }
            }
        });
    }
}
