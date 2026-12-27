#!/usr/bin/env python3
"""Generate RegionCatalog.java (250 regions) for Region Hook.

Inputs
------
* ISO 3166-1 country/territory names and time zones from ``pytz``
  (249 entries), plus Kosovo (XK) = 250 regions.
* A ``mcc-mnc-list.json`` file from the ``mcc-mnc-list`` npm package
  (operator data derived from Wikipedia's Mobile country code list,
  CC BY-SA).  Download it separately and pass its path:

      npm pack mcc-mnc-list
      tar -xzf mcc-mnc-list-*.tgz package/mcc-mnc-list.json
      python3 tools/generate_region_catalog.py package/mcc-mnc-list.json

Each generated profile carries everything the existing hooks already
consume, exactly like the original hand-written presets: country ISO
(SIM + network), MCC/MNC (SIM + network operator), carrier name
(SIM + network operator name), region code and time zone.  No hook
code needs to know whether a region is one of the original presets
or one of the other 241.

Territories without their own MCC (Antarctica, Bouvet Island, ...)
use the administering/serving country's network for MCC/MNC/carrier
while keeping their own ISO code and time zone; see FALLBACKS.
"""

import json
import sys
from pathlib import Path

import pytz

POPULAR = ["US", "GB", "JP", "KR", "SG", "DE", "FR", "CA", "AU"]

NAME_OVERRIDES = {
    "AS": "American Samoa",
    "BQ": "Caribbean Netherlands",
    "CD": "DR Congo",
    "CF": "Central African Republic",
    "CG": "Congo",
    "CV": "Cabo Verde",
    "CZ": "Czechia",
    "GB": "United Kingdom",
    "KP": "North Korea",
    "KR": "South Korea",
    "MM": "Myanmar",
    "ST": "Sao Tome and Principe",
    "SZ": "Eswatini",
    "TC": "Turks and Caicos Islands",
    "TF": "French Southern Territories",
    "TL": "Timor-Leste",
    "UM": "U.S. Minor Outlying Islands",
    "VC": "Saint Vincent and the Grenadines",
    "VG": "British Virgin Islands",
    "VI": "U.S. Virgin Islands",
    "WS": "Samoa",
    "XK": "Kosovo",
}

# Capital / primary-city time zone for multi-zone regions.  US keeps the
# original preset's Los Angeles default; other cities stay selectable
# through RegionTimeZone.
TIMEZONE_OVERRIDES = {
    "AU": "Australia/Sydney",
    "BR": "America/Sao_Paulo",
    "BV": "Europe/Oslo",
    "CA": "America/Toronto",
    "FM": "Pacific/Pohnpei",
    "HM": "Indian/Kerguelen",
    "PS": "Asia/Hebron",
    "RU": "Europe/Moscow",
    "UA": "Europe/Kyiv",
    "UM": "Pacific/Wake",
    "US": "America/Los_Angeles",
    "UZ": "Asia/Tashkent",
    "XK": "Europe/Belgrade",
}

CITY_OVERRIDES = {
    "AQ": "McMurdo Station",
    "BV": "Oslo",
    "EC": "Quito",
    "FM": "Palikir",
    "HM": "Atlas Cove",
    "IO": "Diego Garcia",
    "PF": "Papeete",
    "PS": "Ramallah",
    "TF": "Port-aux-Francais",
    "EH": "Laayoune",
    "GS": "King Edward Point",
    "PN": "Adamstown",
    "UM": "Wake Island",
    "VA": "Vatican City",
    "XK": "Pristina",
}

# Representative operator overrides: ISO -> (carrier, mcc, mnc).
# The original nine presets keep their exact existing values so saved
# configurations and the SIM/network hooks behave identically.
OPERATOR_OVERRIDES = {
    "AU": ("Telstra", "505", "01"),
    "CA": ("Rogers", "302", "720"),
    "CN": ("China Mobile", "460", "00"),
    "DE": ("Telekom.de", "262", "01"),
    "FR": ("Orange F", "208", "01"),
    "GB": ("EE", "234", "30"),
    "HK": ("CMHK", "454", "12"),
    "ID": ("Telkomsel", "510", "10"),
    "IN": ("Jio", "405", "874"),
    "JP": ("NTT DOCOMO", "440", "10"),
    "KR": ("KT", "450", "08"),
    "MD": ("Orange", "259", "01"),
    "MY": ("CelcomDigi", "502", "19"),
    "NL": ("Odido", "204", "16"),
    "NZ": ("One NZ", "530", "01"),
    "PH": ("Globe", "515", "02"),
    "SG": ("Singtel", "525", "01"),
    "TH": ("AIS", "520", "03"),
    "TW": ("Chunghwa Telecom", "466", "92"),
    "US": ("T-Mobile", "310", "260"),
    "VN": ("Viettel", "452", "04"),
    # Local-MCC / distinct local operators (deep-research corrections):
    "BQ": ("Telbo", "362", "78"),
    "CW": ("Digicel", "362", "68"),
    "SX": ("Telcell", "362", "51"),
    "GG": ("Sure Mobile", "234", "55"),
    "JE": ("JT", "234", "50"),
    "MS": ("Flow", "354", "860"),
    "LC": ("Flow", "358", "110"),
    "TC": ("Flow", "376", "350"),
    "PR": ("Claro", "330", "110"),
}

# Regions with no MCC of their own in the source data:
# ISO -> (carrier, mcc, mnc) of the administering/serving network.
FALLBACKS = {
    # No public network; satellite only, synthetic fallback.
    "AQ": ("Iridium", "901", "03"),
    # Real local operator on Finland's shared MCC 244.
    "AX": ("Ålcom", "244", "14"),
    # Uninhabited; administering country (Norway).
    "BV": ("Telenor", "242", "01"),
    # Real coverage on Morocco's MCC 604; consumer brand IAM.
    "EH": ("IAM", "604", "01"),
    # No public mobile network; administering country (UK preset).
    "GS": ("EE", "234", "30"),
    # Uninhabited; administering country (AU preset).
    "HM": ("Telstra", "505", "01"),
    # Real local network on unofficial MCC 995 (not ITU-listed).
    "IO": ("FonePlus", "995", "01"),
    # No cellular network; NZ numbering, synthetic fallback.
    "PN": ("One NZ", "530", "01"),
    # Real coverage on Norway's MCC 242.
    "SJ": ("Telenor", "242", "01"),
    # No public network; French Indian-Ocean MCC 647 fallback.
    "TF": ("Orange Réunion", "647", "00"),
    # No public network; administering country (US preset).
    "UM": ("T-Mobile", "310", "260"),
    # MCC 225 is allocated to Vatican City but unused; do not invent
    # an MNC for it. Italian networks serve the Vatican in practice.
    "VA": ("TIM", "222", "01"),
}


def score(record):
    value = 0
    status = (record.get("status") or "").lower()
    if status == "operational":
        value += 20
    elif status in ("unknown", ""):
        value += 2
    else:
        value -= 20
    if (record.get("type") or "").lower() == "national":
        value += 5
    bands = record.get("bands") or ""
    if "MVNO" in bands:
        value -= 12
    if bands.lower() == "unknown":
        value -= 4
    if record.get("brand"):
        value += 4
    try:
        # Incumbents usually hold the low MNCs.
        value -= min(int(record.get("mnc") or 99), 99) / 25.0
    except ValueError:
        value -= 2
    return value


def pick_operator(records, iso):
    candidates = []
    for record in records:
        codes = [c.strip() for c in (record.get("countryCode") or "").split("/")]
        if iso not in codes:
            continue
        if not (record.get("mcc") or "").isdigit():
            continue
        if not (record.get("mnc") or "").isdigit():
            continue
        carrier = (record.get("brand") or record.get("operator") or "").strip()
        if not carrier:
            continue
        candidates.append((score(record), record, carrier))
    if not candidates:
        return None
    candidates.sort(key=lambda item: (-item[0], item[1]["mcc"], item[1]["mnc"]))
    _, record, carrier = candidates[0]
    return carrier, record["mcc"], record["mnc"]


def city_for(iso, time_zone):
    if iso in CITY_OVERRIDES:
        return CITY_OVERRIDES[iso]
    city = time_zone.rsplit("/", 1)[-1].replace("_", " ")
    return city


def java_string(value):
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"') + '"'


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    records = json.loads(Path(sys.argv[1]).read_text(encoding="utf-8"))

    names = dict(pytz.country_names)
    names["XK"] = "Kosovo"
    assert len(names) == 250, len(names)

    profiles = []
    for iso in names:
        name = NAME_OVERRIDES.get(iso, names[iso])
        zones = pytz.country_timezones.get(iso) or []
        time_zone = TIMEZONE_OVERRIDES.get(iso) or (zones[0] if zones else "UTC")
        operator = (
            OPERATOR_OVERRIDES.get(iso)
            or pick_operator(records, iso)
            or FALLBACKS.get(iso)
        )
        if operator is None:
            raise SystemExit(f"no operator data for {iso} {name}")
        carrier, mcc, mnc = operator
        profiles.append(
            {
                "iso": iso,
                "name": name,
                "carrier": carrier,
                "mcc": mcc,
                "mnc": mnc,
                "city": city_for(iso, time_zone),
                "time_zone": time_zone,
            }
        )

    profiles.sort(
        key=lambda p: (
            POPULAR.index(p["iso"]) if p["iso"] in POPULAR else len(POPULAR),
            p["name"].lower(),
        )
    )
    assert len(profiles) == 250
    assert len({p["iso"] for p in profiles}) == 250

    lines = [
        "package com.regionhook.app;",
        "",
        "/**",
        " * All 250 regions: the 249 ISO 3166-1 country/territory codes",
        " * plus Kosovo (XK). Generated by tools/generate_region_catalog.py;",
        " * operator (carrier/MCC/MNC) data derived from Wikipedia's",
        " * Mobile country code list via the mcc-mnc-list dataset (CC BY-SA).",
        " *",
        " * <p>Every entry supplies the same fields as the original presets,",
        " * so the SIM, network-operator, carrier-name, region and time-zone",
        " * hooks in RegionHook apply unchanged to every region. The first",
        " * {@link #POPULAR_COUNT} entries are the popular presets, in order;",
        " * the rest are alphabetical by English name.",
        " */",
        "final class RegionCatalog {",
        f"    static final int POPULAR_COUNT = {len(POPULAR)};",
        "",
        "    static final RegionProfile[] PROFILES = {",
    ]
    for p in profiles:
        args = ", ".join(
            java_string(v)
            for v in (
                p["iso"],
                p["name"],
                p["carrier"],
                p["mcc"],
                p["mnc"],
                p["city"],
                p["time_zone"],
            )
        )
        lines.append(f"            new RegionProfile({args}),")
    lines += [
        "    };",
        "",
        "    private RegionCatalog() {",
        "    }",
        "}",
        "",
    ]

    out = (
        Path(__file__).resolve().parent.parent
        / "app/src/main/java/com/regionhook/app/RegionCatalog.java"
    )
    out.write_text("\n".join(lines), encoding="utf-8")
    print(f"wrote {out} with {len(profiles)} regions")


if __name__ == "__main__":
    main()
