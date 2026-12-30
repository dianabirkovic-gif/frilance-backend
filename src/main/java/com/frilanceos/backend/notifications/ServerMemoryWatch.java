package com.frilanceos.backend.notifications;

import com.frilanceos.backend.auth.UserAccount;
import com.frilanceos.backend.auth.UserAccountRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tells the site's owner in Telegram when the server keeps running short of memory, so the server
 * grows to 4 GB only once it's needed (Diana, Dec 30: «щоб я даремно не платила зараз»). Every
 * 10 minutes it reads the machine's memory; after four short readings in a row (half an hour and
 * more) it writes to the owners in {@code app.feedback.notify-emails} who connected the bot, at
 * most once a day. A container sees the whole server's numbers in /proc/meminfo.
 */
@Component
public class ServerMemoryWatch {

    private static final Logger log = LoggerFactory.getLogger(ServerMemoryWatch.class);
    static final int SHORT_READINGS_BEFORE_ALERT = 4;
    static final double SHORT_SHARE = 0.10;
    static final Duration QUIET_AFTER_ALERT = Duration.ofHours(24);

    private final UserAccountRepository userAccountRepository;
    private final TelegramClient telegram;
    private final List<String> ownerEmails;
    private final Path meminfo;
    private final Clock clock;
    private int shortReadings;
    private Instant lastAlert;

    @Autowired
    public ServerMemoryWatch(UserAccountRepository userAccountRepository, TelegramClient telegram,
                             @Value("${app.feedback.notify-emails:}") String ownerEmails,
                             @Value("${app.server.meminfo-path:/proc/meminfo}") String meminfo) {
        this(userAccountRepository, telegram, ownerEmails, Path.of(meminfo), Clock.systemUTC());
    }

    ServerMemoryWatch(UserAccountRepository userAccountRepository, TelegramClient telegram, String ownerEmails,
                      Path meminfo, Clock clock) {
        this.userAccountRepository = userAccountRepository;
        this.telegram = telegram;
        this.ownerEmails = Arrays.stream(ownerEmails == null ? new String[0] : ownerEmails.split(","))
                .map(String::strip)
                .filter(email -> !email.isEmpty())
                .map(email -> email.toLowerCase(Locale.ROOT))
                .distinct()
                .toList();
        this.meminfo = meminfo;
        this.clock = clock;
    }

    /** What /proc/meminfo says, in megabytes. */
    record Memory(long totalMb, long availableMb) {
        boolean isShort() {
            return totalMb > 0 && availableMb < totalMb * SHORT_SHARE;
        }
    }

    @Scheduled(cron = "${app.server.memory-check-cron:0 */10 * * * *}")
    public synchronized void check() {
        Memory memory = read();
        if (memory == null) {
            return;
        }
        if (!memory.isShort()) {
            shortReadings = 0;
            return;
        }
        shortReadings++;
        Instant now = clock.instant();
        if (shortReadings < SHORT_READINGS_BEFORE_ALERT
                || (lastAlert != null && now.isBefore(lastAlert.plus(QUIET_AFTER_ALERT)))) {
            return;
        }
        log.warn("Server memory has been short for {} readings: {} MB free of {} MB",
                shortReadings, memory.availableMb(), memory.totalMb());
        if (alert(messageFor(memory, shortReadings))) {
            lastAlert = now;
        }
    }

    static String messageFor(Memory memory, int readings) {
        return "Серверу Vedy бракує пам'яті вже " + (readings - 1) * 10 + " хвилин: вільно "
                + memory.availableMb() + " МБ з " + memory.totalMb() + " МБ.\n"
                + "Час підняти сервер до 4 ГБ у Kamatera, а потім запустити на сервері sudo freelanceos-update.";
    }

    private boolean alert(String text) {
        if (!telegram.isConfigured()) {
            return false;
        }
        boolean sent = false;
        for (String email : ownerEmails) {
            Long chatId = userAccountRepository.findFirstByEmailIgnoreCase(email)
                    .map(UserAccount::getTelegramChatId)
                    .orElse(null);
            if (chatId == null) {
                continue;
            }
            try {
                telegram.sendMessage(chatId, text);
                sent = true;
            } catch (RuntimeException e) {
                // Only the class name: Telegram's exceptions can carry the bot token in the URL.
                log.warn("Could not send the memory notice to Telegram: {}", e.getClass().getSimpleName());
            }
        }
        return sent;
    }

    private Memory read() {
        try {
            long total = -1;
            long available = -1;
            for (String line : Files.readAllLines(meminfo)) {
                if (line.startsWith("MemTotal:")) {
                    total = kilobytes(line);
                } else if (line.startsWith("MemAvailable:")) {
                    available = kilobytes(line);
                }
            }
            return total > 0 && available >= 0 ? new Memory(total / 1024, available / 1024) : null;
        } catch (IOException | RuntimeException e) {
            log.debug("Could not read {}: {}", meminfo, e.getClass().getSimpleName());
            return null;
        }
    }

    private static long kilobytes(String line) {
        return Long.parseLong(line.replaceAll("[^0-9]", ""));
    }
}
