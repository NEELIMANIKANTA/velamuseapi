package com.vela.config;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;

/** Salon time zones. The app offers the US zones; any valid IANA zone is accepted. */
public final class UsTimeZones {

    public static final String DEFAULT = "America/New_York";

    /** Shown in the app's salon editor, east to west. */
    public static final List<String> US_ZONES = List.of(
            "America/New_York",     // Eastern
            "America/Chicago",      // Central
            "America/Denver",       // Mountain
            "America/Phoenix",      // Arizona (no daylight saving)
            "America/Los_Angeles",  // Pacific
            "America/Anchorage",    // Alaska
            "Pacific/Honolulu"      // Hawaii
    );

    private UsTimeZones() {
    }

    /** Blank = default; otherwise must be a real IANA zone id. */
    public static String validate(String zone) {
        if (zone == null || zone.isBlank()) return DEFAULT;
        try {
            return ZoneId.of(zone.trim()).getId();
        } catch (DateTimeException e) {
            throw new IllegalArgumentException("Unknown time zone: " + zone + " (use e.g. America/Chicago)");
        }
    }

    /** For rows created before the column existed. */
    public static String orDefault(String zone) {
        return zone == null || zone.isBlank() ? DEFAULT : zone;
    }
}
