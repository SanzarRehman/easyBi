package com.easybi.datastore;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * At startup: grants the managed store's separate read account access to tables imported before it was configured,
 * and warns when queries of imported data would run with superuser rights. Failures are logged, never fatal: the
 * store may be down while the rest of EasyBI works.
 */
@Component
class ReaderGrants {

    private static final Logger log = LoggerFactory.getLogger(ReaderGrants.class);

    private final ManagedStore store;

    ReaderGrants(ManagedStore store) {
        this.store = store;
    }

    @EventListener(ApplicationReadyEvent.class)
    void onReady() {
        if (!store.available()) {
            return;
        }
        try {
            int schemas = store.grantReaderOnImportedSchemas();
            if (schemas > 0) {
                log.info("Granted the data store's read account access to {} imported schema(s)", schemas);
            }
            if (store.readerIsPrivileged()) {
                log.warn("Queries of imported data run as a privileged account (superuser or equivalent). Custom "
                        + "SQL tables on imported data are refused until easybi.datastore.read-username names a "
                        + "separate, unprivileged account.");
            }
        } catch (RuntimeException e) {
            log.warn("Could not check the data store's read account: {}", e.getMessage());
        }
    }
}
