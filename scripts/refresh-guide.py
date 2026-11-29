#!/usr/bin/env python3
"""Pull Universal Crime listings into guide.json for the static web app."""

from datetime import datetime, timedelta, timezone
from pathlib import Path
import json
import urllib.request

CHANNEL = "https://epg.pw/api/epg.json?lang=en&channel_id=492943&date="
ROOT = Path(__file__).resolve().parents[1]


def utc_days():
    today = datetime.now(timezone.utc).date()
    return [today + timedelta(days=offset) for offset in (-1, 0, 1, 2)]


def fetch_day(day):
    url = CHANNEL + day.strftime("%Y%m%d")
    with urllib.request.urlopen(url, timeout=20) as response:
        payload = json.load(response)
    rows = payload.get("epg_list") or []
    listings = []
    for row in rows:
        start = (row.get("start_date") or "").strip()
        if not start:
            continue
        listings.append(
            {
                "start_date": start,
                "title": (row.get("title") or "").strip(),
                "desc": (row.get("desc") or "").strip(),
            }
        )
    return listings


def main():
    merged = {}
    errors = []
    for day in utc_days():
        try:
            for row in fetch_day(day):
                merged[row["start_date"]] = row
        except Exception as exc:
            errors.append(f"{day.isoformat()}: {exc}")

    guide = {
        "updated": datetime.now(timezone.utc).isoformat(),
        "errors": errors,
        "epg_list": [merged[key] for key in sorted(merged)],
    }
    dest = ROOT / "guide.json"
    if dest.exists():
        previous = json.loads(dest.read_text(encoding="utf-8"))
        if previous.get("epg_list") == guide["epg_list"]:
            print(f"Unchanged ({len(guide['epg_list'])} listings)")
            return
    dest.write_text(json.dumps(guide, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {len(guide['epg_list'])} listings to {dest}")
    if errors:
        print("Partial failures:", *errors, sep="\n  ")


if __name__ == "__main__":
    main()
