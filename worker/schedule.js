// Reads the outage schedule from cherkasyoblenergo.com. A port of core's ScheduleParser.kt,
// ScheduleFetcher.kt and part of Timeline.kt: change them together. schedule.test.js checks both
// against core/src/test/resources/golden.json. Days are "YYYY-MM-DD" strings in Kyiv time.

const BASE = "https://www.cherkasyoblenergo.com";
const LIST_URL = `${BASE}/media?lang=uk`;
const QUEUES = ["1.1", "1.2", "2.1", "2.2", "3.1", "3.2", "4.1", "4.2", "5.1", "5.2", "6.1", "6.2"];
const SLUG_MONTHS = ["sichnya", "lyutoho", "bereznya", "kvitnya", "travnya", "chervnya", "lypnya", "serpnya", "veresnya", "zhovtnya", "lystopada", "hrudnya"];
const UA_MONTHS = ["січня", "лютого", "березня", "квітня", "травня", "червня", "липня", "серпня", "вересня", "жовтня", "листопада", "грудня"];
const NO_BODY = "Не вдалося знайти текст графіка";

// --- Dates ---

const dayNumber = (iso) => Date.parse(iso + "T00:00:00Z") / 86_400_000;
export const addDays = (iso, n) => new Date((dayNumber(iso) + n) * 86_400_000).toISOString().slice(0, 10);

const minuteOfDay = (iso) => Number(iso.slice(11, 13)) * 60 + Number(iso.slice(14, 16));

/** null for dates that don't exist, such as 31 February. */
function isoDate(year, month, day) {
  const d = new Date(Date.UTC(year, month - 1, day));
  return d.getUTCMonth() === month - 1 && d.getUTCDate() === day ? d.toISOString().slice(0, 10) : null;
}

const kyivFormat = new Intl.DateTimeFormat("en-CA", {
  timeZone: "Europe/Kyiv", year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hourCycle: "h23",
});
export function kyiv(ms) {
  const p = Object.fromEntries(kyivFormat.formatToParts(ms).map((x) => [x.type, x.value]));
  return { date: `${p.year}-${p.month}-${p.day}`, min: Number(p.hour) * 60 + Number(p.minute) };
}

// --- News list ---

/** Whether this is really the news list, not an error page served with HTTP 200. */
export const isNewsList = (html) => /href="\/media\/[^"?]+(?:\?[^"]*)?"/.test(html);

/** Every schedule post on the list page, including all "Оновлено…" versions of a day. */
export function findSchedulePosts(html, today) {
  const [year, thisMonth] = today.split("-").map(Number);
  const seen = new Map();
  for (const [, path, day, slug] of html.matchAll(/href="(\/media\/[^"?]*hpv-na-(\d{1,2})-([a-z]+)(?:-\d+)?(?:\?[^"]*)?)"/g)) {
    const month = SLUG_MONTHS.indexOf(slug) + 1;
    if (!month) continue;
    const date = isoDate(year + (thisMonth === 12 && month === 1 ? 1 : thisMonth === 1 && month === 12 ? -1 : 0), month, Number(day));
    const key = path.split("?")[0];
    if (date && !seen.has(key)) seen.set(key, { date, path });
  }
  return [...seen.values()];
}

/** An undated Uman temporary-schedule post (not a daily post with an Uman section). */
const isUmanPost = (url) => url.includes("hrafik") && url.includes("uman") && !url.includes("hpv-na-");

export function findUmanPosts(html) {
  const paths = [...html.matchAll(/href="(\/media\/[^"?]+)(?:\?[^"]*)?"/g)].map((m) => m[1]).filter(isUmanPost);
  return [...new Set(paths)].map((p) => `${p}?lang=uk`);
}

// --- Posts ---

const titleOf = (html) => html.match(/<meta property="og:title" content="([^"]*)"/)?.[1] ?? "";

/** When a version took effect: the earlier of createdAt / publishedAt in the page's Nuxt data. */
export const publishTime = (html) => postTimes(html)[0];

/** The post's publishedAt and createdAt, earliest first. */
function postTimes(html) {
  const text = html.match(/<script[^>]*id="__NUXT_DATA__"[^>]*>(.*?)<\/script>/s)?.[1];
  if (!text) return [];
  let data;
  try { data = JSON.parse(text); } catch { return []; }
  if (!Array.isArray(data)) return [];
  const post = data.find((x) => x && typeof x === "object" && !Array.isArray(x) && "publishedAt" in x);
  const times = ["publishedAt", "createdAt"]
    .map((key) => String(data[post?.[key]] ?? "").slice(0, 19))
    .filter((t) => /^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d$/.test(t));
  return times.sort().map((t) => t.replace(/:00$/, "")); // like Kotlin's LocalDateTime.toString()
}

/** The article's HTML, stored as a JSON string inside the page. */
function extractBody(html) {
  const i = html.lastIndexOf("Години відсутності");
  if (i === -1) return null;
  let start = i;
  while (start > 0 && !(html[start - 1] === '"' && html[start - 2] !== "\\")) start--;
  let end = i;
  while (end < html.length && !(html[end] === '"' && html[end - 1] !== "\\")) end++;
  const raw = html.slice(start, end);
  try { return JSON.parse(`"${raw}"`); } catch { return raw.replaceAll("\\u003C", "<").replaceAll('\\"', '"'); }
}

const toPlainText = (html) => html
  .replace(/<\/p>|<br\s*\/?>/gi, "\n")
  .replace(/<[^>]+>/g, "")
  .replace(/&nbsp;|\u00A0/g, " ")
  .replaceAll("&amp;", "&")
  .replace(/[ \t]+/g, " ")
  .replace(/\s*\n\s*/g, "\n")
  .trim();

const LINE = /(\d\.\d)\s+((?:\d{1,2}\s*:\s*\d{2}\s*[-–—]\s*\d{1,2}\s*:\s*\d{2}[\s,;]*)+)/g;
const RANGE = /(\d{1,2})\s*:\s*(\d{2})\s*[-–—]\s*(\d{1,2})\s*:\s*(\d{2})/g;

export function parseQueues(text) {
  const queues = {};
  for (const [, q, ranges] of text.matchAll(LINE)) {
    if (!QUEUES.includes(q) || q in queues) continue;
    queues[q] = [...ranges.matchAll(RANGE)].map(([, h1, m1, h2, m2]) => ({ start: h1 * 60 + +m1, end: h2 * 60 + +m2 }));
  }
  return queues;
}

/** The day a post is about, from its title; slugs are sometimes off by a day. */
export function dateFromTitle(title, near) {
  const m = title.match(/на\s+(\d{1,2})\s+(\p{L}+)/iu);
  const month = m ? UA_MONTHS.indexOf(m[2].toLowerCase()) + 1 : 0;
  if (!month) return null;
  const year = Number(near.slice(0, 4));
  const distance = (d) => Math.abs(dayNumber(d) - dayNumber(near));
  return [year - 1, year, year + 1].map((y) => isoDate(y, month, Number(m[1]))).filter(Boolean)
    .sort((a, b) => distance(a) - distance(b))[0] ?? null;
}

/** Splits off Uman's own section: its heading comes after the first queue row. */
function splitUmanSection(text) {
  const firstRow = text.search(LINE);
  if (firstRow === -1) return [text, null];
  const heading = /^[^\n]*тимчасов\S*\s+(?:індивідуальн\S*\s+)?графік/gimu;
  heading.lastIndex = firstRow;
  const m = heading.exec(text);
  return m ? [text.slice(0, m.index), text.slice(m.index)] : [text, null];
}

function daySchedule(date, title, sourceUrl, text, publishedAt) {
  if (text === null) return { date, title, sourceUrl, queues: {}, error: NO_BODY, publishedAt };
  const queues = parseQueues(text);
  return { date, title, sourceUrl, queues, note: Object.keys(queues).length ? undefined : text.slice(0, 500), publishedAt };
}

/** A daily post: the region's schedule and, when it has one, Uman district's section. */
export function parsePostSections(slugDate, sourceUrl, html) {
  const title = titleOf(html);
  const date = dateFromTitle(title, slugDate) ?? slugDate;
  const times = postTimes(html);
  const publishedAt = times[0];
  const body = extractBody(html);
  if (body === null) return { region: daySchedule(date, title, sourceUrl, null, publishedAt), uman: null };
  const [regionText, umanText] = splitUmanSection(toPlainText(body));
  const uman = umanText && daySchedule(date, title, sourceUrl, umanText, publishedAt);
  const region = daySchedule(date, title, sourceUrl, regionText, publishedAt);
  // An update drafted the evening before but posted during the day may list only the hours left.
  // If nothing in it starts before it was posted, it says nothing about the earlier hours.
  const posted = times.at(-1);
  const firstOutage = Math.min(...Object.values(region.queues).flat().map((iv) => iv.start));
  const effectiveFrom = posted > publishedAt && posted.slice(0, 10) === date && Number.isFinite(firstOutage) && firstOutage >= minuteOfDay(posted) ? posted : undefined;
  return {
    region: { ...region, effectiveFrom },
    uman: uman && Object.keys(uman.queues).length ? { ...uman, effectiveFrom } : null,
  };
}

/** An undated Uman post, in force from the day it was published until replaced. */
export function parseTemporaryPost(sourceUrl, html, fallbackDate) {
  const publishedAt = publishTime(html);
  const body = extractBody(html);
  return daySchedule(publishedAt?.slice(0, 10) ?? fallbackDate, titleOf(html), sourceUrl, body === null ? null : toPlainText(body), publishedAt);
}

// --- Combining versions ---

function mergeIntervals(intervals) {
  const out = [];
  for (const iv of [...intervals].sort((a, b) => a.start - b.start)) {
    const last = out.at(-1);
    if (last && iv.start <= last.end) last.end = Math.max(last.end, iv.end);
    else out.push({ ...iv });
  }
  return out;
}

const clip = (intervals = [], from, to) => intervals
  .map((iv) => ({ start: Math.max(iv.start, from), end: Math.min(iv.end, to) }))
  .filter((iv) => iv.start < iv.end);

const byPublished = (a, b) => ((a.publishedAt ?? "") < (b.publishedAt ?? "") ? -1 : (a.publishedAt ?? "") > (b.publishedAt ?? "") ? 1 : 0);

/**
 * One day from all its versions: each counts from its publish time until the next one. They are
 * ordered by publish time alone, so effectiveFrom can only bring back past outages.
 */
export function combineVersions(versions) {
  const usable = versions.filter((v) => Object.keys(v.queues).length).sort(byPublished);
  if (!usable.length) return versions.reduce((a, b) => (byPublished(a, b) < 0 ? b : a));
  const newest = usable.at(-1);
  if (usable.length === 1) return newest;
  const minuteOf = (iso) => {
    if (!iso || iso.slice(0, 10) < newest.date) return 0;
    if (iso.slice(0, 10) > newest.date) return 1440;
    return minuteOfDay(iso);
  };
  const starts = usable.map((v) => minuteOf(v.effectiveFrom ?? v.publishedAt));
  const queues = {};
  for (const q of new Set(usable.flatMap((v) => Object.keys(v.queues)))) {
    queues[q] = mergeIntervals(usable.flatMap((v, i) =>
      clip(v.queues[q], starts[i], Math.min(1440, ...starts.slice(i + 1)))));
  }
  return { ...newest, queues };
}

/** Uman's schedule for today and tomorrow, from undated posts and daily posts' sections. */
export function umanDays(temporary, sections, today) {
  return [today, addDays(today, 1)].flatMap((date) => {
    const inForce = [...temporary.filter((d) => d.date <= date).map((d) => ({ ...d, date })), ...sections.filter((d) => d.date === date)];
    return inForce.length ? [combineVersions(inForce)] : [];
  });
}

/** Keeps outages that already happened when the site has dropped the version that had them. */
export function keepPast(previous, oldDays, days) {
  if (!previous || previous.fetchedAt <= 0 || !oldDays) return days;
  const fetched = kyiv(previous.fetchedAt);
  return days.map((day) => {
    const old = oldDays.find((d) => d.date === day.date && (dateFromTitle(d.title, d.date) ?? d.date) === d.date);
    const until = fetched.date === day.date ? fetched.min : fetched.date > day.date ? 1440 : 0;
    if (!old || until <= 0) return day;
    const queues = {};
    for (const q of new Set([...Object.keys(old.queues), ...Object.keys(day.queues)])) {
      queues[q] = mergeIntervals([...(day.queues[q] ?? []), ...clip(old.queues[q], 0, until)]);
    }
    return { ...day, queues };
  });
}

// --- Fetching ---

/** A fresh snapshot, in the format the app and the page read. Throws if anything can't be fetched. */
export async function fetchSchedule(previous, getText, now = Date.now()) {
  const today = kyiv(now).date;
  const tomorrow = addDays(today, 1);
  const list = await getText(LIST_URL);
  if (!isNewsList(list)) throw new Error("Unexpected page instead of the news list");

  const daily = async () => {
    // Slugs can be off by a day: fetch a day either side and keep posts by the date in their title.
    const near = [addDays(today, -1), today, tomorrow];
    const posts = findSchedulePosts(list, today).filter((p) => near.includes(p.date));
    const parsed = await Promise.all(posts.map(async (p) => parsePostSections(p.date, BASE + p.path, await getText(BASE + p.path))));
    return parsed.filter((p) => [today, tomorrow].includes(p.region.date));
  };
  const temporary = async () => {
    let paths = findUmanPosts(list);
    // Page 2 only matters while such a post was in force.
    if (!paths.length && previous?.umanDays?.some((d) => isUmanPost(d.sourceUrl))) paths = findUmanPosts(await getText(`${LIST_URL}&page=2`));
    return Promise.all(paths.map(async (p) => parseTemporaryPost(BASE + p, await getText(BASE + p), today)));
  };
  const [posts, temporaryPosts] = await Promise.all([daily(), temporary()]);
  const days = [today, tomorrow].flatMap((date) => {
    const versions = posts.map((p) => p.region).filter((d) => d.date === date);
    return versions.length ? [combineVersions(versions)] : [];
  });
  const uman = umanDays(temporaryPosts, posts.flatMap((p) => p.uman ?? []), today);
  return {
    fetchedAt: now,
    days: keepPast(previous, previous?.days, days),
    umanDays: keepPast(previous, previous?.umanDays, uman),
  };
}
