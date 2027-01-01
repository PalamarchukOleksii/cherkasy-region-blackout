// Run with: cd worker && npm test
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import * as s from "./schedule.js";

const fixture = (name) => readFileSync(new URL(`../core/src/test/resources/${name}`, import.meta.url), "utf8");
const golden = JSON.parse(fixture("golden.json"));
/** As the app reads it: absent fields instead of undefined. */
const plain = (x) => JSON.parse(JSON.stringify(x));
const iv = (start, end) => ({ start, end });
const day = (date, queues, extra = {}) => ({ date, title: "", sourceUrl: "", queues, ...extra });

test("list pages match the Kotlin parser", () => {
  for (const { file, today, posts, uman } of golden.lists) {
    assert.deepEqual(s.findSchedulePosts(fixture(file), today), posts, file);
    assert.deepEqual(s.findUmanPosts(fixture(file)), uman, file);
    assert.ok(s.isNewsList(fixture(file)));
  }
  assert.ok(!s.isNewsList("<html><body>Технічні роботи</body></html>"));
});

test("posts match the Kotlin parser", () => {
  for (const { file, slugDate, region, uman = null } of golden.posts) {
    assert.deepEqual(plain(s.parsePostSections(slugDate, file, fixture(file))), { region, uman }, file);
  }
  const { temporary } = golden;
  assert.deepEqual(plain(s.parseTemporaryPost(temporary.sourceUrl, fixture(temporary.sourceUrl), "2026-11-17")), temporary);
});

test("combined versions match the Kotlin timeline", () => {
  const versions = golden.posts.filter((p) => p.file.includes("versions-2026") && !p.file.includes("mislabelled"));
  assert.deepEqual(plain(s.combineVersions(versions.map((p) => p.region))), golden.combined);
  const partial = golden.posts.filter((p) => p.file.includes("versions-2027"));
  assert.deepEqual(plain(s.combineVersions(partial.map((p) => p.region))), golden.combinedPartial);
});

test("an update listing only the remaining hours doesn't erase the morning", () => {
  const { queues } = golden.combinedPartial;
  assert.deepEqual(queues["1.1"], [iv(0, 120), iv(360, 480), iv(810, 930), iv(1200, 1320)]);
  assert.deepEqual(queues["5.2"], [iv(0, 120), iv(1080, 1200)]);
});

test("a late-posted older draft never overrides a newer version", () => {
  const first = day("2027-01-01", { 1.1: [iv(0, 60), iv(590, 620)] }, { publishedAt: "2026-12-31T12:00" });
  const draft = day("2027-01-01", { 1.1: [iv(700, 800)] }, { publishedAt: "2026-12-31T20:00", effectiveFrom: "2027-01-01T10:30" });
  const newest = day("2027-01-01", { 1.1: [iv(900, 960)] }, { publishedAt: "2027-01-01T09:42" });
  assert.deepEqual(s.combineVersions([draft, newest, first]).queues["1.1"], [iv(0, 60), iv(900, 960)]);
});

test("years roll over around New Year", () => {
  const html = '<a href="/media/hrafik-hpv-na-1-sichnya?lang=uk"></a><a href="/media/hrafik-hpv-na-31-hrudnya"></a>';
  assert.deepEqual(s.findSchedulePosts(html, "2026-12-31").map((p) => p.date), ["2027-01-01", "2026-12-31"]);
  assert.deepEqual(s.findSchedulePosts(html, "2027-01-01").map((p) => p.date), ["2027-01-01", "2026-12-31"]);
  assert.equal(s.dateFromTitle("ГПВ на 1 січня", "2026-12-31"), "2027-01-01");
  assert.equal(s.dateFromTitle("Новини компанії", "2026-10-18"), null);
});

test("queue rows: dashes, spacing, unknown queues", () => {
  assert.deepEqual(s.parseQueues("1.1 08 :00 – 10:30; 14:00—16:00\n3.2 0:00-4:00\n9.9 01:00-02:00"), { 1.1: [iv(480, 630), iv(840, 960)], 3.2: [iv(0, 240)] });
});

test("an unreadable post reports an error, never 'no outages'", () => {
  const { region } = s.parsePostSections("2026-10-18", "u", '<html><meta property="og:title" content="X"></html>');
  assert.deepEqual(region.queues, {});
  assert.ok(region.error);
});

test("Uman: a newer dated section replaces the undated post", () => {
  const temporary = day("2026-11-17", { 1.2: [iv(0, 60)] }, { publishedAt: "2026-11-17T08:00" });
  const section = day("2026-11-24", { 1.2: [iv(600, 660)] }, { publishedAt: "2026-11-23T16:48" });
  const days = s.umanDays([temporary], [section], "2026-11-24");
  assert.deepEqual(days.map((d) => [d.date, d.queues["1.2"]]), [["2026-11-24", [iv(600, 660)]], ["2026-11-25", [iv(0, 60)]]]);
  assert.deepEqual(s.umanDays([], [], "2026-11-24"), []);
});

test("past outages survive; the previous future doesn't", () => {
  const fetchedAt = Date.parse("2026-10-18T10:43:00+03:00");
  const old = [day("2026-10-18", { 5.2: [iv(480, 600), iv(1080, 1200)] })];
  const merged = s.keepPast({ fetchedAt }, old, [day("2026-10-18", { 5.2: [iv(720, 840)] })]);
  assert.deepEqual(merged[0].queues["5.2"], [iv(480, 600), iv(720, 840)]);
});

test("a whole fetch: every version combined, and errors passed on", async () => {
  const now = Date.parse("2026-10-18T12:00:00+03:00");
  const getText = async (url) => {
    if (url.includes("/media?")) return fixture("versions-2026-10-18/list.html");
    const file = golden.posts.find((p) => url.includes(`/media/${p.file.replace(/^versions-2026-10-18\/|\.html$/g, "")}?`))?.file;
    return file ? fixture(file) : "<html></html>";
  };
  const snapshot = await s.fetchSchedule(null, getText, now);
  assert.equal(snapshot.fetchedAt, now);
  assert.deepEqual(snapshot.days.find((d) => d.date === "2026-10-18").queues, golden.combined.queues);
  await assert.rejects(s.fetchSchedule(null, async () => "<html>maintenance</html>", now), /news list/);
});
