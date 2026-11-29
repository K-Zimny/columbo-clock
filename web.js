const CHICAGO = "America/Chicago";
const FALLBACK_STILL = "2Columbo.jpg";
const COLUMBO_TITLES = new Set(["columbo", "prescription: murder", "ransom for a dead man"]);

const airDay = new Intl.DateTimeFormat("en-US", {
  timeZone: CHICAGO,
  weekday: "short",
  month: "short",
  day: "numeric",
});

const airClock = new Intl.DateTimeFormat("en-US", {
  timeZone: CHICAGO,
  hour: "numeric",
  minute: "2-digit",
  timeZoneName: "short",
});

const originalDate = new Intl.DateTimeFormat("en-US", {
  month: "short",
  day: "numeric",
  year: "numeric",
});

const countdownEl = document.getElementById("countdown");
const cardsEl = document.getElementById("cards");
const statusEl = document.getElementById("status");

let catalog = new Map();
let schedule = [];
let loaded = false;

function field(value) {
  return typeof value === "string" ? value.trim() : value == null ? "" : String(value).trim();
}

function httpsUrl(value) {
  try {
    const parsed = new URL(field(value));
    return parsed.protocol === "https:" ? parsed.href : "";
  } catch {
    return "";
  }
}

function isColumbo(slot) {
  return COLUMBO_TITLES.has((slot.program || "").trim().toLowerCase());
}

function utcDate(instant) {
  return instant.toISOString().slice(0, 10);
}

function addUtcDays(isoDate, days) {
  const date = new Date(`${isoDate}T00:00:00Z`);
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

function basicIsoDate(offsetDays) {
  const date = new Date();
  date.setUTCDate(date.getUTCDate() + offsetDays);
  return date.toISOString().slice(0, 10).replaceAll("-", "");
}

function loadCatalog(episodes) {
  const map = new Map();
  for (const row of episodes) {
    const description = field(row.epg?.desc);
    const title = field(row.name);
    if (!description || !title) continue;
    map.set(description, {
      title,
      originalDate: field(row.airdate),
      imageUrl: field(row.image?.medium) || field(row.image?.original),
      pageUrl: httpsUrl(row.url),
      seasonNumber: field(row.seasonNumber),
      episodeNumber: field(row.number),
      aiDescription: field(row.aiDescription),
    });
  }
  return map;
}

function parseListings(rows) {
  const merged = new Map();
  for (const row of rows || []) {
    const start = field(row.start_date);
    if (!start) continue;
    try {
      merged.set(start, {
        start: new Date(start),
        program: field(row.title),
        description: field(row.desc),
      });
    } catch {
      // Skip rows without a usable timestamp.
    }
  }
  return [...merged.values()].sort((a, b) => a.start - b.start);
}

function select(slots, now) {
  let lastStarted = null;
  let current = null;
  let next = null;
  let later = null;
  for (const slot of slots) {
    if (slot.start <= now) {
      lastStarted = slot;
      continue;
    }
    if (lastStarted) {
      const followingDay = addUtcDays(utcDate(lastStarted.start), 1);
      if (utcDate(slot.start) <= followingDay) current = lastStarted;
      lastStarted = null;
    }
    if (isColumbo(slot)) {
      if (!next) next = slot;
      else {
        later = slot;
        break;
      }
    }
  }
  return { current, next, later };
}

function formatOriginal(value) {
  if (!value) return "";
  const parsed = new Date(`${value}T00:00:00`);
  if (Number.isNaN(parsed.getTime())) return `Originally aired ${value}`;
  return `Originally aired ${originalDate.format(parsed)}`;
}

function formatHeading(label, slot, includeTime) {
  if (slot && includeTime) return `${label}  ·  ${airDay.format(slot.start)} · ${airClock.format(slot.start)}`;
  return label;
}

function pad(value) {
  return String(value).padStart(2, "0");
}

function renderCard(label, slot, emptyText, includeTime) {
  const details = slot && isColumbo(slot) ? catalog.get(slot.description) : null;
  const article = document.createElement("article");
  article.className = "card";
  const heading = document.createElement("h2");
  heading.textContent = formatHeading(label, slot, includeTime);
  article.append(heading);

  const body = document.createElement("div");
  body.className = "card-body";
  const img = document.createElement("img");
  const still = details?.imageUrl || (slot && isColumbo(slot) ? FALLBACK_STILL : "");
  img.alt = "";
  if (still) {
    img.src = still;
    img.addEventListener("error", () => {
      if (img.getAttribute("src") === FALLBACK_STILL) return;
      img.src = FALLBACK_STILL;
    });
  }

  const copy = document.createElement("div");
  const title = document.createElement("h3");
  const headingText = slot
    ? details?.title || slot.program || "Unidentified program"
    : emptyText;
  if (details?.pageUrl) {
    const link = document.createElement("a");
    link.className = "title-link";
    link.href = details.pageUrl;
    link.target = "_blank";
    link.rel = "noopener noreferrer";
    link.textContent = headingText;
    title.append(link);
  } else {
    title.textContent = headingText;
  }
  copy.append(title);

  if (details?.seasonNumber && details?.episodeNumber) {
    const numbering = document.createElement("p");
    numbering.className = "meta";
    numbering.textContent = `Season ${details.seasonNumber} · Episode ${details.episodeNumber}`;
    copy.append(numbering);
  }

  if (details?.originalDate) {
    const aired = document.createElement("p");
    aired.className = "aired";
    aired.textContent = formatOriginal(details.originalDate);
    copy.append(aired);
  }

  const synopsis = document.createElement("p");
  synopsis.className = "synopsis";
  synopsis.textContent = slot
    ? details?.aiDescription || slot.description
    : "";
  copy.append(synopsis);

  if (slot && still) body.append(img, copy);
  else {
    body.classList.add("no-still");
    body.append(copy);
  }
  article.append(body);
  return article;
}

function render() {
  if (!loaded) return;
  const now = new Date();
  const selection = select(schedule, now);
  cardsEl.replaceChildren(
    renderCard("On now", selection.current, "Current airing unconfirmed", false),
    renderCard("Up next", selection.next, "No upcoming episode listed", true),
    renderCard("Then", selection.later, "Nothing else listed yet", true),
  );

  if (!selection.next) {
    countdownEl.textContent = "Columbo Countdown";
    return;
  }
  let seconds = Math.floor((selection.next.start.getTime() - now.getTime()) / 1000);
  if (seconds < 0) seconds = 0;
  countdownEl.textContent = `Next Columbo starts in: ${Math.floor(seconds / 3600)}:${pad(Math.floor(seconds / 60) % 60)}:${pad(seconds % 60)}`;
}

async function loadLiveGuide() {
  const responses = await Promise.all(
    [-1, 0, 1, 2].map((offset) =>
      fetch(`https://epg.pw/api/epg.json?lang=en&channel_id=492943&date=${basicIsoDate(offset)}`),
    ),
  );
  if (!responses.every((response) => response.ok)) throw new Error("live guide HTTP error");
  const days = await Promise.all(responses.map((response) => response.json()));
  return days.flatMap((day) => day.epg_list || []);
}

async function boot() {
  let note = "Guide refreshes about once an hour on GitHub.";
  try {
    const episodes = await (await fetch("episodes.json")).json();
    catalog = loadCatalog(episodes);
  } catch {
    note = "Local episode catalog unavailable.";
  }

  let rows = [];
  try {
    rows = await loadLiveGuide();
    note = "Live Universal Crime guide.";
  } catch {
    try {
      const fallback = await (await fetch("guide.json")).json();
      rows = fallback.epg_list || [];
      note = "Showing the saved guide. Live listings were blocked by the browser.";
    } catch {
      note = "Guide data is unavailable.";
    }
  }

  schedule = parseListings(rows);
  loaded = true;
  statusEl.textContent = `Universal Crime   ·   Chicago time   ·   ${note}`;
  render();
  setInterval(render, 1000);
}

boot();
