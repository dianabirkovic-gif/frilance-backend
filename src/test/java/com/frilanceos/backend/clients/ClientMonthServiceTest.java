package com.frilanceos.backend.clients;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ClientMonthServiceTest {

    @Test
    void aClientsMonthRunsFromTheirOwnStartDay() {
        assertThat(ClientMonthService.cycleStart(20, LocalDate.of(2026, 12, 21))).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(ClientMonthService.cycleStart(20, LocalDate.of(2026, 12, 19))).isEqualTo(LocalDate.of(2026, 11, 20));
        assertThat(ClientMonthService.cycleStart(1, LocalDate.of(2026, 12, 1))).isEqualTo(LocalDate.of(2026, 12, 1));
        // A start day past the month's end falls on its last day.
        assertThat(ClientMonthService.cycleStart(31, LocalDate.of(2027, 2, 28))).isEqualTo(LocalDate.of(2027, 2, 28));
        assertThat(ClientMonthService.cycleStart(31, LocalDate.of(2027, 2, 27))).isEqualTo(LocalDate.of(2027, 1, 31));
    }
}
