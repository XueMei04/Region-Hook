package com.regionhook.app;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * One selectable region and every signal the hooks present for it:
 * SIM/network country ISO, MCC/MNC operator code, carrier name,
 * region code and time zone. All 250 entries in {@link RegionCatalog}
 * carry the full set, so RegionHook treats a new region exactly like
 * one of the original presets.
 */
public final class RegionProfile {
    private static final Map<String, RegionProfile> BY_ID = new HashMap<>();

    static {
        for (RegionProfile profile : RegionCatalog.PROFILES) {
            BY_ID.put(profile.id, profile);
        }
    }

    public final String id;
    public final String displayName;
    public final String region;
    public final String countryIso;
    public final String mccMnc;
    public final String mcc;
    public final String mnc;
    public final String carrier;
    public final String city;
    public final String timeZoneId;

    /** Catalog entry: region and country ISO derive from the ISO code. */
    public RegionProfile(String id, String displayName, String carrier,
            String mcc, String mnc, String city, String timeZoneId) {
        this(id, displayName, id, id.toLowerCase(Locale.ROOT),
                mcc + mnc, mcc, mnc, carrier, city, timeZoneId);
    }

    /** Full form, used when a profile is rebuilt from the provider. */
    public RegionProfile(String id, String displayName, String region,
            String countryIso, String mccMnc, String mcc, String mnc,
            String carrier, String timeZoneId) {
        this(id, displayName, region, countryIso, mccMnc, mcc, mnc, carrier,
                cityFromTimeZone(timeZoneId), timeZoneId);
    }

    private RegionProfile(String id, String displayName, String region,
            String countryIso, String mccMnc, String mcc, String mnc,
            String carrier, String city, String timeZoneId) {
        this.id = id;
        this.displayName = displayName;
        this.region = region;
        this.countryIso = countryIso;
        this.mccMnc = mccMnc;
        this.mcc = mcc;
        this.mnc = mnc;
        this.carrier = carrier;
        this.city = city;
        this.timeZoneId = timeZoneId;
    }

    private static String cityFromTimeZone(String timeZoneId) {
        if (timeZoneId == null) {
            return "";
        }
        int slash = timeZoneId.lastIndexOf('/');
        String city = slash >= 0 ? timeZoneId.substring(slash + 1) : timeZoneId;
        return city.replace('_', ' ');
    }

    public static RegionProfile[] all() {
        return RegionCatalog.PROFILES.clone();
    }

    /** Number of popular presets at the head of {@link #all()}. */
    public static int popularCount() {
        return RegionCatalog.POPULAR_COUNT;
    }

    public static RegionProfile find(String id) {
        RegionProfile profile = id == null ? null : BY_ID.get(id);
        return profile != null ? profile : BY_ID.get("US");
    }

    /** Flag emoji for the ISO code, from regional indicator symbols. */
    public String flagEmoji() {
        if (id == null || id.length() != 2) {
            return "";
        }
        StringBuilder flag = new StringBuilder();
        for (int index = 0; index < id.length(); index++) {
            char letter = Character.toUpperCase(id.charAt(index));
            if (letter < 'A' || letter > 'Z') {
                return "";
            }
            flag.appendCodePoint(0x1F1E6 + (letter - 'A'));
        }
        return flag.toString();
    }

    public RegionProfile withTimeZone(String selectedTimeZoneId) {
        RegionTimeZone resolved = RegionTimeZone.resolve(id, selectedTimeZoneId);
        return new RegionProfile(id, displayName, region, countryIso,
                mccMnc, mcc, mnc, carrier,
                resolved.displayName, resolved.timeZoneId);
    }
}
