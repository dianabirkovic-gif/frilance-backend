package com.frilanceos.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;

import com.frilanceos.backend.clients.ClientArchiveCleanup;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClientArchiveJobTest {

    @Test
    void theWarningNamesEachClientAndItsDay() {
        String text = ClientArchiveJob.text(List.of(
                new ClientArchiveCleanup.Due(UUID.randomUUID(), UUID.randomUUID(), "Кав'ярня", LocalDate.of(2027, 2, 3))));
        assertThat(text).contains("«Кав'ярня», 03.02").contains("поверни клієнта з архіву")
                .contains("Записи про оплати лишаться");
    }
}
