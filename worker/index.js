// Serves /schedule.json, read live from cherkasyoblenergo.com: browsers can't read that site
// themselves (no CORS). Used by the web page, and by the app when the site can't be reached.
import { fetchSchedule } from "./schedule.js";

const FRESH_MS = 15_000; // one fetch serves everyone for this long…
const SITE_CACHE_S = 15; // …plus Cloudflare's cache of the site's pages: at most ~30 s old in total
const SAVE_EVERY_MS = 10 * 60_000; // KV's free plan allows 1000 writes a day

let latest = null; // { at, snapshot }, shared by requests that reach the same Worker instance

async function getText(url, retry = true) {
  let res;
  try {
    res = await fetch(url, {
      headers: { "User-Agent": "blackout-widget-pages/1.0" },
      signal: AbortSignal.timeout(8_000),
      cf: { cacheEverything: true, cacheTtlByStatus: { "200-299": SITE_CACHE_S, "300-599": -1 } },
    });
    if (res.ok) return await res.text();
  } catch (e) {
    if (!retry || e.name === "TimeoutError") throw e;
  }
  if (!retry || (res && res.status < 500)) throw new Error(`HTTP ${res?.status}`);
  await new Promise((done) => setTimeout(done, 500));
  return getText(url, false);
}

const content = (s) => JSON.stringify([s?.days, s?.umanDays]);

async function load(env, ctx) {
  const now = Date.now();
  if (latest && now - latest.at < FRESH_MS) return latest.snapshot;
  // The last good copy: shown, marked with lastError, when the site is down.
  let saved = await env.STORE.get("snapshot", "json").catch(() => null);
  if (latest && latest.snapshot.fetchedAt > (saved?.fetchedAt ?? 0)) saved = { ...latest.snapshot, lastError: undefined };
  let snapshot;
  try {
    snapshot = await fetchSchedule(saved, getText, now);
    const stored = latest?.stored;
    if (!stored || content(stored) !== content(snapshot) || now - stored.fetchedAt > SAVE_EVERY_MS) {
      ctx.waitUntil(env.STORE.put("snapshot", JSON.stringify(snapshot)).catch((e) => console.error("Not saved:", e)));
      latest = { stored: snapshot };
    }
  } catch (e) {
    console.error("Fetch failed:", e);
    snapshot = { fetchedAt: 0, days: [], ...saved, lastError: e.message || String(e) };
  }
  latest = { at: Date.now(), snapshot, stored: latest?.stored };
  return snapshot;
}

export default {
  async fetch(request, env, ctx) {
    if (new URL(request.url).pathname !== "/schedule.json") return new Response("Not found", { status: 404 });
    if (request.method !== "GET") return new Response("Method not allowed", { status: 405 });
    return Response.json(await load(env, ctx), {
      headers: { "Access-Control-Allow-Origin": "*", "Cache-Control": "no-store" },
    });
  },
};
