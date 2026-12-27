package com.regionhook.app;

/**
 * City/time-zone choices for a region. Large multi-zone regions offer
 * a short list; every other region uses its catalog city and zone, so
 * all 250 regions resolve to a valid zone for the time-zone hooks.
 */
public final class RegionTimeZone {
    private static final RegionTimeZone[] US = {
            new RegionTimeZone("Los Angeles", "America/Los_Angeles"),
            new RegionTimeZone("New York", "America/New_York"),
            new RegionTimeZone("Chicago", "America/Chicago"),
            new RegionTimeZone("Denver", "America/Denver")
    };
    private static final RegionTimeZone[] CA = {
            new RegionTimeZone("Toronto", "America/Toronto"),
            new RegionTimeZone("Vancouver", "America/Vancouver"),
            new RegionTimeZone("Calgary", "America/Edmonton")
    };
    private static final RegionTimeZone[] AU = {
            new RegionTimeZone("Sydney", "Australia/Sydney"),
            new RegionTimeZone("Brisbane", "Australia/Brisbane"),
            new RegionTimeZone("Adelaide", "Australia/Adelaide"),
            new RegionTimeZone("Perth", "Australia/Perth")
    };
    private static final RegionTimeZone[] BR = {
            new RegionTimeZone("Sao Paulo", "America/Sao_Paulo"),
            new RegionTimeZone("Manaus", "America/Manaus"),
            new RegionTimeZone("Rio Branco", "America/Rio_Branco")
    };
    private static final RegionTimeZone[] RU = {
            new RegionTimeZone("Moscow", "Europe/Moscow"),
            new RegionTimeZone("Yekaterinburg", "Asia/Yekaterinburg"),
            new RegionTimeZone("Novosibirsk", "Asia/Novosibirsk"),
            new RegionTimeZone("Vladivostok", "Asia/Vladivostok")
    };
    private static final RegionTimeZone[] ID = {
            new RegionTimeZone("Jakarta", "Asia/Jakarta"),
            new RegionTimeZone("Makassar", "Asia/Makassar"),
            new RegionTimeZone("Jayapura", "Asia/Jayapura")
    };
    private static final RegionTimeZone[] MX = {
            new RegionTimeZone("Mexico City", "America/Mexico_City"),
            new RegionTimeZone("Tijuana", "America/Tijuana"),
            new RegionTimeZone("Cancun", "America/Cancun")
    };
    private static final RegionTimeZone[] CN = {
            new RegionTimeZone("Shanghai", "Asia/Shanghai"),
            new RegionTimeZone("Urumqi", "Asia/Urumqi")
    };

    public final String displayName;
    public final String timeZoneId;

    private RegionTimeZone(String displayName, String timeZoneId) {
        this.displayName = displayName;
        this.timeZoneId = timeZoneId;
    }

    public static RegionTimeZone[] all(String profileId) {
        return source(profileId).clone();
    }

    public static RegionTimeZone resolve(String profileId, String timeZoneId) {
        RegionTimeZone[] choices = source(profileId);
        if (timeZoneId != null) {
            for (RegionTimeZone choice : choices) {
                if (choice.timeZoneId.equals(timeZoneId)) {
                    return choice;
                }
            }
        }
        return choices[0];
    }

    private static RegionTimeZone[] source(String profileId) {
        if (profileId == null) {
            return US;
        }
        switch (profileId) {
            case "US":
                return US;
            case "CA":
                return CA;
            case "AU":
                return AU;
            case "BR":
                return BR;
            case "RU":
                return RU;
            case "ID":
                return ID;
            case "MX":
                return MX;
            case "CN":
                return CN;
            default:
                RegionProfile profile = RegionProfile.find(profileId);
                return new RegionTimeZone[]{
                        new RegionTimeZone(profile.city, profile.timeZoneId)
                };
        }
    }
}
