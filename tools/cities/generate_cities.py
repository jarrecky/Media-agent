"""Builds the offline list of towns the app names events after.

Source: GeoNames (https://www.geonames.org), places with at least 5,000 inhabitants,
via the `geonamescache` package. GeoNames data is licensed CC BY 4.0.

Usage:
    pip install geonamescache
    python generate_cities.py

Output: app/src/main/assets/geo/cities5000.tsv.gz
One line per place: latitude, longitude, population, name (tab-separated).
"""

import gzip
from pathlib import Path

import geonamescache

OUT = Path(__file__).resolve().parents[2] / "app/src/main/assets/geo/cities5000.tsv.gz"


def main():
    cities = geonamescache.GeonamesCache(min_city_population=5000).get_cities().values()
    rows = sorted(
        (f"{c['latitude']:.4f}\t{c['longitude']:.4f}\t{c['population']}\t{c['name']}" for c in cities),
    )
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with gzip.open(OUT, "wt", encoding="utf-8", compresslevel=9) as f:
        f.write("\n".join(rows) + "\n")
    print(f"Wrote {len(rows)} places to {OUT} ({OUT.stat().st_size // 1024} KB)")


if __name__ == "__main__":
    main()
