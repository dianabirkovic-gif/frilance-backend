package com.frilanceos.backend.config;

import jakarta.annotation.PostConstruct;
import java.util.TimeZone;
import org.springframework.context.annotation.Configuration;

/**
 * The whole app works on Kyiv dates: «сьогодні», «завтра», the day plan and payment days. The server
 * (a Docker container) runs on UTC, so between midnight and 2–3 a.m. Kyiv time LocalDate.now() was
 * still yesterday. Setting the default once at start makes every plain now() a Kyiv one; instants
 * and the database are unaffected.
 */
@Configuration
public class KyivTimeZone {

    public static final String ZONE = "Europe/Kyiv";

    @PostConstruct
    void useKyiv() {
        TimeZone.setDefault(TimeZone.getTimeZone(ZONE));
    }
}
