# Columbo Countdown

Columbo on Universal Crime is always on, which is both the appeal and the trap.

Tune in and you are often twenty minutes into a murder you meant to start from the top. Wait for “the next one” and it turns out to be an episode you have already seen, or one you never liked much. Either way you have spent the wait on the wrong show.

This app watches the live guide so you do not have to. It tells you **what is on now**, **what is next**, and **the one after that**, with a countdown to the next start. Each listing is matched to a local catalog, so you get the real title (linked to TVMaze), season and episode number, original air date, a still, and a short plot — enough to decide whether to sit down at the top of the hour or skip it.

## Desktop

Java 25, with Gson in `lib/`. From this folder:

```bash
./launch-columbo.sh
```

The window uses Chicago time, the same as the channel’s US feed.

## Web

Open `index.html` through a local server (plain `file://` cannot load the catalog):

```bash
python3 -m http.server
```

Then visit [http://127.0.0.1:8000/](http://127.0.0.1:8000/).

The page tries the live Universal Crime guide first, then falls back to `guide.json`. On GitHub, an hourly Action refreshes that file so the site still works when the browser cannot call the guide directly.

## Data

| File | Role |
|---|---|
| `episodes.json` | Catalog: titles, seasons, stills, `aiDescription`, and `epg.desc` as the lookup key |
| `guide.json` | Saved listings from [epg.pw](https://epg.pw) channel 492943 |
| `scripts/refresh-guide.py` | Pulls a few UTC days of the guide into `guide.json` |
