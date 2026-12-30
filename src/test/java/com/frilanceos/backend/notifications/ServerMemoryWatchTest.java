package com.frilanceos.backend.notifications;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Diana, Dec 30: a Telegram note when the 2 GB server keeps running short, so she upgrades only then. */
class ServerMemoryWatchTest {

    @TempDir
    Path dir;

    private Path meminfo;
    private TelegramClient telegram;
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2027-01-05T10:00:00Z"));
    private ServerMemoryWatch watch;

    @BeforeEach
    void setUp() throws Exception {
        meminfo = dir.resolve("meminfo");
        telegram = mock(TelegramClient.class);
        when(telegram.isConfigured()).thenReturn(true);
        UserAccountRepository users = mock(UserAccountRepository.class);
        UserAccount owner = mock(UserAccount.class);
        when(owner.getTelegramChatId()).thenReturn(777L);
        when(users.findFirstByEmailIgnoreCase("owner@example.com")).thenReturn(Optional.of(owner));
        when(users.findFirstByEmailIgnoreCase("nobot@example.com")).thenReturn(Optional.empty());
        Clock clock = new Clock() {
            @Override
            public ZoneOffset getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return now.get();
            }
        };
        watch = new ServerMemoryWatch(users, telegram, " Owner@example.com, nobot@example.com ", meminfo, clock);
    }

    private void memory(long availableMb) throws Exception {
        Files.writeString(meminfo, "MemTotal:        2000000 kB\nMemFree:          50000 kB\nMemAvailable:   "
                + availableMb * 1024 + " kB\nSwapTotal:      4194300 kB\n");
    }

    private void checkTimes(int times) {
        for (int i = 0; i < times; i++) {
            watch.check();
            now.set(now.get().plus(Duration.ofMinutes(10)));
        }
    }

    @Test
    void writesToTheOwnerAfterHalfAnHourShortAndThenStaysQuietForADay() throws Exception {
        memory(120);
        checkTimes(3);
        verify(telegram, never()).sendMessage(anyLong(), anyString());

        checkTimes(1);
        verify(telegram).sendMessage(eq(777L), contains("бракує пам'яті вже 30 хвилин: вільно 120 МБ з 1953 МБ"));

        checkTimes(20);
        verify(telegram, times(1)).sendMessage(anyLong(), anyString());

        now.set(now.get().plus(Duration.ofHours(24)));
        checkTimes(1);
        verify(telegram, times(2)).sendMessage(anyLong(), anyString());
    }

    @Test
    void aShortSpellThatPassesSendsNothing() throws Exception {
        memory(120);
        checkTimes(3);
        memory(900);
        checkTimes(1);
        memory(120);
        checkTimes(3);
        verify(telegram, never()).sendMessage(anyLong(), anyString());
    }

    @Test
    void noMemoryFileMeansNoNote() {
        checkTimes(6);
        verify(telegram, never()).sendMessage(anyLong(), anyString());
        assertThat(ServerMemoryWatch.messageFor(new ServerMemoryWatch.Memory(1953, 100), 4))
                .contains("sudo freelanceos-update");
    }
}
