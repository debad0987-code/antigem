"""Read paginated GitHub releases from stdin and update the README chart."""

import json
import sys
from datetime import date, datetime, timezone
from html import escape
from pathlib import Path


def release_counts(pages):
    total = 0
    versions = []
    for page in pages:
        for release in page:
            if release["draft"]:
                continue
            assets = release["assets"]
            total += sum(a["download_count"] for a in assets)
            apks = [a for a in assets if a["name"].lower().endswith(".apk")]
            if apks:
                count = sum(a["download_count"] for a in apks)
                versions.append((release["published_at"], release["tag_name"], count))
    if not versions:
        raise ValueError("No published APK releases found")
    return total, sorted(versions, reverse=True)[:8]


def chart(history, versions):
    days = sorted(date.fromisoformat(key) for key in history)
    days = [day for day in days if (days[-1] - day).days < 90]
    totals = [history[day.isoformat()] for day in days]
    bar_top = 280 if len(days) > 1 else 108
    height = bar_top + 50 + 39 * len(versions)
    svg = [f'<svg xmlns="http://www.w3.org/2000/svg" width="900" height="{height}" viewBox="0 0 900 {height}">',
           '<title>GitHub release downloads and recent APK downloads</title>',
           """<style>
            text { font: 17px system-ui, sans-serif; fill: #24292f }
            .heading { font-size: 21px; font-weight: 600 }
            .muted { fill: #59636e; font-size: 15px }
            .bg { fill: #f6f8fa }
            .track { fill: #e1e7ee }
            .bar { fill: #0969da }
            .trend { stroke: #008572 }
            @media (prefers-color-scheme: dark) {
              text { fill: #f0f6fc }
              .muted { fill: #adb8c4 }
              .bg { fill: #161b22 }
              .track { fill: #303946 }
              .bar { fill: #58a6ff }
              .trend { stroke: #39d4b5 }
            }
           </style>""",
           '<rect class="bg" width="100%" height="100%" rx="14"/>']

    def label(x, y, value, style="", anchor="start"):
        svg.append(f'<text x="{x}" y="{y}" class="{style}" text-anchor="{anchor}">{escape(value)}</text>')

    label(30, 43, f"{totals[-1]:,} total release downloads", "heading")
    label(870, 43, days[-1].strftime("%d %b %Y UTC"), "muted", "end")

    # GitHub only supplies lifetime counts. Draw a line once we have two observations.
    if len(days) > 1:
        low, high = min(totals), max(totals)
        if low == high:
            low = max(0, high - 1)
            high += 1
        for y, value in [(78, high), (198, low)]:
            label(114, y + 5, f"{value:,}", "muted", "end")
            svg.append(f'<rect class="track" x="130" y="{y}" width="738" height="1"/>')
        span = (days[-1] - days[0]).days
        points = []
        for day, total in zip(days, totals):
            x = 130 + 738 * (day - days[0]).days / span
            y = 198 - 120 * (total - low) / (high - low)
            points.append(f"{x:.1f},{y:.1f}")
        svg.append(f'<polyline class="trend" points="{" ".join(points)}" stroke-width="4" '
                   'stroke-linejoin="round" stroke-linecap="round" fill="none"/>')
        label(130, 226, days[0].strftime("%d %b"), "muted")
        label(870, 226, days[-1].strftime("%d %b"), "muted", "end")
    else:
        label(30, 69, "The trend line starts with the second daily count.", "muted")

    label(30, bar_top, "APK downloads by version", "heading")
    label(870, bar_top, "Newest first", "muted", "end")
    peak = max(1, max(count for _, _, count in versions))
    for index, (_, tag, count) in enumerate(versions):
        y = bar_top + 28 + 39 * index
        label(30, y + 16, tag)
        svg.append(f'<rect class="track" x="210" y="{y}" width="550" height="20" rx="5"/>')
        svg.append(f'<rect class="bar" x="210" y="{y}" width="{550 * count / peak:.2f}" height="20" rx="5"/>')
        label(870, y + 16, f"{count:,}", anchor="end")
    return "\n".join(svg + ["</svg>", ""])


if __name__ == "__main__":
    total, versions = release_counts(json.load(sys.stdin))
    path = Path("history.json")
    history = json.loads(path.read_text()) if path.exists() else {}
    history[datetime.now(timezone.utc).date().isoformat()] = total
    path.write_text(json.dumps(history, indent=2, sort_keys=True) + "\n")
    Path("downloads.svg").write_text(chart(history, versions))
