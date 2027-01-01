// Run with: cd worker && npm test
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { afterEach, mock, test } from "node:test";

const list = readFileSync(new URL("../core/src/test/resources/list-2026-10-18.html", import.meta.url), "utf8");
const saved = { fetchedAt: 1_000, days: [{ date: "2026-10-18", title: "", sourceUrl: "", queues: { 1.1: [] } }], umanDays: [] };

/** A fresh Worker instance with its own storage. */
async function worker(stored = null) {
  const { default: handler } = await import(`./index.js?${Math.random()}`);
  const puts = [];
  const env = { STORE: { get: async () => stored, put: async (_, value) => void puts.push(JSON.parse(value)) } };
  const get = (path = "/schedule.json", init) => handler.fetch(new Request("https://worker" + path, init), env, { waitUntil() {} });
  return { get, puts };
}
/** Replaces the network; the news list has no posts for today, which is a valid answer. */
const site = (answer) => mock.method(globalThis, "fetch", async () => answer());
mock.method(console, "error", () => {});
afterEach(() => mock.timers.reset());

test("live data: readable by the page, saved, and fetched once for a burst of visits", async () => {
  const calls = site(() => new Response(list)).mock;
  const { get, puts } = await worker(saved);
  const res = await get();
  const body = await res.json();
  assert.equal(res.headers.get("Access-Control-Allow-Origin"), "*");
  assert.ok(Date.now() - body.fetchedAt < 5_000);
  assert.equal(body.lastError, undefined);
  const before = calls.callCount();
  await get();
  assert.equal(calls.callCount(), before);
  assert.equal(puts.length, 1);
});

test("site down: the last good copy, marked as old, and not saved over", async () => {
  for (const answer of [() => new Response("", { status: 503 }), () => new Response("<html>maintenance</html>"), () => { throw new TypeError("network"); }]) {
    site(answer);
    const { get, puts } = await worker(saved);
    const body = await (await get()).json();
    assert.equal(body.fetchedAt, saved.fetchedAt);
    assert.deepEqual(body.days, saved.days);
    assert.ok(body.lastError);
    assert.equal(puts.length, 0);
  }
});

test("site comes back: the error goes away", async () => {
  mock.timers.enable({ apis: ["Date"], now: Date.parse("2026-10-25T12:00:00Z") });
  site(() => new Response("", { status: 404 }));
  const { get } = await worker(saved);
  assert.ok((await (await get()).json()).lastError);
  site(() => new Response(list));
  mock.timers.tick(20_000);
  assert.equal((await (await get()).json()).lastError, undefined);
});

test("site down and nothing saved: an error, not 'no outages'", async () => {
  site(() => new Response("", { status: 404 }));
  const body = await (await (await worker()).get()).json();
  assert.equal(body.fetchedAt, 0);
  assert.deepEqual(body.days, []);
  assert.ok(body.lastError);
});

test("only GET /schedule.json is served", async () => {
  const { get } = await worker();
  assert.equal((await get("/")).status, 404);
  assert.equal((await get("/schedule.json", { method: "POST" })).status, 405);
});
