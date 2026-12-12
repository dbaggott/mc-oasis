import assert from "node:assert/strict";
import { test } from "node:test";
import { FEED_MAX_AGE_MS, RECENT_HOURS, scheduleReader, SESSIONS_SHOWN, sessionsBetween } from "../src/schedule.js";

// Shaped as Google exports the calendar: its zone spelled out, then the events.
const calendar = (...events) =>
  [
    "BEGIN:VCALENDAR",
    "VERSION:2.0",
    "BEGIN:VTIMEZONE",
    "TZID:America/Los_Angeles",
    "BEGIN:DAYLIGHT",
    "TZOFFSETFROM:-0800",
    "TZOFFSETTO:-0700",
    "DTSTART:19700308T020000",
    "RRULE:FREQ=YEARLY;BYMONTH=3;BYDAY=2SU",
    "END:DAYLIGHT",
    "BEGIN:STANDARD",
    "TZOFFSETFROM:-0700",
    "TZOFFSETTO:-0800",
    "DTSTART:19701101T020000",
    "RRULE:FREQ=YEARLY;BYMONTH=11;BYDAY=1SU",
    "END:STANDARD",
    "END:VTIMEZONE",
    ...events.flatMap((lines) => ["BEGIN:VEVENT", ...lines, "END:VEVENT"]),
    "END:VCALENDAR",
  ].join("\r\n");

const at = (local) => `TZID=America/Los_Angeles:${local}`;

// Mondays and Thursdays, 3:00 to 4:30, from Monday 26 October 2026: across the
// clocks going back on 1 November.
const weekly = (...extra) => [
  "UID:weekly@test",
  `DTSTART;${at("20261026T150000")}`,
  `DTEND;${at("20261026T163000")}`,
  "RRULE:FREQ=WEEKLY;BYDAY=MO,TH",
  "SUMMARY:Oasis Minecraft",
  ...extra,
];

const window = (from, days = 30) => ({
  from: new Date(from),
  until: new Date(new Date(from).getTime() + days * 24 * 60 * 60 * 1000),
});

const starts = (sessions) => sessions.map((s) => s.start);

test("a repeating event is expanded into its occurrences, at the local time either side of a clock change", () => {
  const sessions = sessionsBetween(calendar(weekly()), window("2026-10-26T00:00:00Z", 8));
  assert.deepEqual(starts(sessions), [
    "2026-10-26T22:00:00.000Z",
    "2026-10-29T22:00:00.000Z",
    "2026-11-02T23:00:00.000Z",
  ]);
  assert.deepEqual(sessions[0], {
    start: "2026-10-26T22:00:00.000Z",
    end: "2026-10-26T23:30:00.000Z",
    allDay: false,
    title: "Oasis Minecraft",
    description: null,
  });
});

test("a session under way is still listed; one that has ended is not", () => {
  const sessions = sessionsBetween(calendar(weekly()), window("2026-10-29T23:00:00Z", 5));
  assert.deepEqual(starts(sessions), ["2026-10-29T22:00:00.000Z", "2026-11-02T23:00:00.000Z"]);
  const later = sessionsBetween(calendar(weekly()), window("2026-10-29T23:30:00Z", 5));
  assert.deepEqual(starts(later), ["2026-11-02T23:00:00.000Z"]);
});

test("an occurrence deleted from the series is left out", () => {
  const sessions = sessionsBetween(calendar(weekly(`EXDATE;${at("20261029T150000")}`)), window("2026-10-26T00:00:00Z", 8));
  assert.deepEqual(starts(sessions), ["2026-10-26T22:00:00.000Z", "2026-11-02T23:00:00.000Z"]);
});

test("an occurrence moved on its own is listed where it now stands, with its own description, and one cancelled on its own is left out", () => {
  const moved = [
    "UID:weekly@test",
    `RECURRENCE-ID;${at("20261029T150000")}`,
    `DTSTART;${at("20261030T160000")}`,
    `DTEND;${at("20261030T170000")}`,
    "SUMMARY:Oasis Minecraft (Friday this week)",
    'DESCRIPTION:Moved for the <a href="https://www.oasis-smp.com/">assembly</a>.',
  ];
  const cancelled = [
    "UID:weekly@test",
    `RECURRENCE-ID;${at("20261102T150000")}`,
    `DTSTART;${at("20261102T150000")}`,
    `DTEND;${at("20261102T163000")}`,
    "STATUS:CANCELLED",
    "SUMMARY:Oasis Minecraft",
  ];
  const sessions = sessionsBetween(calendar(weekly(), moved, cancelled), window("2026-10-26T00:00:00Z", 11));
  assert.deepEqual(sessions, [
    { start: "2026-10-26T22:00:00.000Z", end: "2026-10-26T23:30:00.000Z", allDay: false, title: "Oasis Minecraft", description: null },
    {
      start: "2026-10-30T23:00:00.000Z",
      end: "2026-10-31T00:00:00.000Z",
      allDay: false,
      title: "Oasis Minecraft (Friday this week)",
      description: 'Moved for the <a href="https://www.oasis-smp.com/">assembly</a>.',
    },
    { start: "2026-11-05T23:00:00.000Z", end: "2026-11-06T00:30:00.000Z", allDay: false, title: "Oasis Minecraft", description: null },
  ]);
});

test("one-off events are listed alongside the repeating ones, in start order", () => {
  const party = [
    "UID:party@test",
    `DTSTART;${at("20261027T180000")}`,
    `DTEND;${at("20261027T190000")}`,
    "SUMMARY:Halloween build party",
  ];
  const past = ["UID:past@test", `DTSTART;${at("20261001T150000")}`, `DTEND;${at("20261001T160000")}`, "SUMMARY:Gone"];
  const sessions = sessionsBetween(calendar(past, weekly(), party), window("2026-10-26T00:00:00Z", 4));
  assert.deepEqual(
    sessions.map((s) => s.title),
    ["Oasis Minecraft", "Halloween build party", "Oasis Minecraft"],
  );
});

test("an all-day event and a time given with no zone are read where the sessions happen", () => {
  const closed = ["UID:closed@test", "DTSTART;VALUE=DATE:20261105", "DTEND;VALUE=DATE:20261106", "SUMMARY:Server closed"];
  const floating = ["UID:floating@test", "DTSTART:20261106T150000", "DTEND:20261106T160000", "SUMMARY:Floating"];
  const sessions = sessionsBetween(calendar(closed, floating), window("2026-11-04T00:00:00Z", 7));
  assert.deepEqual(
    sessions.map(({ start, end, allDay }) => ({ start, end, allDay })),
    [
      { start: "2026-11-05T08:00:00.000Z", end: "2026-11-06T08:00:00.000Z", allDay: true },
      { start: "2026-11-06T23:00:00.000Z", end: "2026-11-07T00:00:00.000Z", allDay: false },
    ],
  );
});

test("the list stops at the horizon", () => {
  assert.equal(sessionsBetween(calendar(weekly()), window("2026-10-26T00:00:00Z", 7)).length, 2);
});

test("a calendar with nothing ahead lists nothing", () => {
  assert.deepEqual(sessionsBetween(calendar(), window("2026-10-26T00:00:00Z")), []);
  const ended = weekly().map((line) => (line.startsWith("RRULE") ? `${line};COUNT=4` : line));
  assert.deepEqual(sessionsBetween(calendar(ended), window("2026-11-06T01:00:00Z")), []);
});

function reader({ feeds, now }) {
  let fetches = 0;
  const fetchFeed = async () => {
    const feed = feeds[fetches++];
    if (feed instanceof Error) throw feed;
    return feed;
  };
  return { upcoming: scheduleReader({ fetchFeed, now: () => now.value }), fetches: () => fetches };
}

test("the reader re-fetches the feed only once its copy is stale", async () => {
  const now = { value: Date.parse("2026-10-26T00:00:00Z") };
  const moved = calendar([
    "UID:once@test",
    `DTSTART;${at("20261027T150000")}`,
    `DTEND;${at("20261027T160000")}`,
    "SUMMARY:Moved",
  ]);
  const { upcoming, fetches } = reader({ feeds: [calendar(weekly()), moved], now });

  assert.equal((await upcoming()).length, SESSIONS_SHOWN);
  now.value += FEED_MAX_AGE_MS - 1;
  await upcoming();
  assert.equal(fetches(), 1);

  now.value += 1;
  assert.deepEqual((await upcoming()).map((s) => s.title), ["Moved"]);
  assert.equal(fetches(), 2);
});

test("when a re-fetch fails the last copy stands in until the next try; with no copy the reader throws", async () => {
  const now = { value: Date.parse("2026-10-26T00:00:00Z") };
  const { upcoming, fetches } = reader({ feeds: [new Error("down"), calendar(weekly()), new Error("down")], now });

  await assert.rejects(upcoming(), /down/);
  assert.equal((await upcoming()).length, SESSIONS_SHOWN);

  now.value += FEED_MAX_AGE_MS;
  assert.equal((await upcoming()).length, SESSIONS_SHOWN);
  await upcoming();
  assert.equal(fetches(), 3);
});

const HOUR = 60 * 60 * 1000;
const once = (uid, start, end, ...extra) => [
  `UID:${uid}@test`,
  `DTSTART;${at(start)}`,
  `DTEND;${at(end)}`,
  `SUMMARY:${uid}`,
  ...extra,
];

test("the reader lists sessions that ended within RECENT_HOURS, oldest first, then the upcoming ones", async () => {
  // Tuesday 27 October 2026, ending at 2pm, 4pm and 6pm Pacific: 21:00 and 23:00 UTC, and 01:00 the next day.
  const feed = calendar(
    once("long-ago", "20261027T130000", "20261027T140000"),
    once("earlier", "20261027T150000", "20261027T160000"),
    once("later", "20261027T170000", "20261027T180000"),
    weekly(),
  );
  // 11 hours after "earlier" ended, so 13 hours after "long-ago" did.
  const now = { value: Date.parse("2026-10-28T10:00:00Z") };
  const { upcoming } = reader({ feeds: [feed], now });
  const sessions = await upcoming();
  assert.deepEqual(sessions.slice(0, 3).map((s) => s.title), ["earlier", "later", "Oasis Minecraft"]);
  assert.equal(sessions[2].start, "2026-10-29T22:00:00.000Z");
});

// The first weekly session runs 22:00 to 23:30 UTC on Monday 26 October.
const sessionsAt = (iso, feed = calendar(weekly())) => reader({ feeds: [feed], now: { value: Date.parse(iso) } }).upcoming();

test("recently ended sessions don't count against SESSIONS_SHOWN, and one under way is upcoming", async () => {
  const after = await sessionsAt("2026-10-27T00:00:00Z");
  assert.equal(after.length, SESSIONS_SHOWN + 1);
  assert.deepEqual(starts(after.slice(0, 2)), ["2026-10-26T22:00:00.000Z", "2026-10-29T22:00:00.000Z"]);

  const during = await sessionsAt("2026-10-26T23:00:00Z");
  assert.equal(during.length, SESSIONS_SHOWN);
  assert.equal(during[0].start, "2026-10-26T22:00:00.000Z");
});

test("a session stays listed until RECENT_HOURS after its end", async () => {
  const end = Date.parse("2026-10-26T23:30:00Z");
  const first = async (ms) => (await sessionsAt(new Date(ms).toISOString()))[0].start;
  assert.equal(await first(end + RECENT_HOURS * HOUR - 1), "2026-10-26T22:00:00.000Z");
  assert.equal(await first(end + RECENT_HOURS * HOUR), "2026-10-29T22:00:00.000Z");
});

test("an occurrence moved earlier, to a time already past, is listed as ended", async () => {
  const moved = [
    "UID:weekly@test",
    `RECURRENCE-ID;${at("20261029T150000")}`,
    `DTSTART;${at("20261029T090000")}`,
    `DTEND;${at("20261029T100000")}`,
    "SUMMARY:Oasis Minecraft (morning)",
  ];
  // Thursday 29 October, 1pm Pacific: before the session's usual time, after its moved one.
  const [first, second] = await sessionsAt("2026-10-29T20:00:00Z", calendar(weekly(), moved));
  assert.deepEqual([first.title, first.end], ["Oasis Minecraft (morning)", "2026-10-29T17:00:00.000Z"]);
  assert.equal(second.start, "2026-11-02T23:00:00.000Z");
});

test("a moved or cancelled occurrence in the recent window is taken as it now stands", async () => {
  const moved = [
    "UID:weekly@test",
    `RECURRENCE-ID;${at("20261026T150000")}`,
    `DTSTART;${at("20261026T120000")}`,
    `DTEND;${at("20261026T130000")}`,
    "SUMMARY:Oasis Minecraft (early)",
  ];
  const cancelled = [
    "UID:weekly@test",
    `RECURRENCE-ID;${at("20261029T150000")}`,
    `DTSTART;${at("20261029T150000")}`,
    `DTEND;${at("20261029T163000")}`,
    "STATUS:CANCELLED",
    "SUMMARY:Oasis Minecraft",
  ];
  const feed = calendar(weekly(), moved, cancelled);
  // Monday 26 October, 6pm Pacific: the moved session ended 5 hours ago, where
  // the original would have ended half an hour ago.
  const [first, second] = await sessionsAt("2026-10-27T01:00:00Z", feed);
  assert.deepEqual([first.title, first.end], ["Oasis Minecraft (early)", "2026-10-26T20:00:00.000Z"]);
  assert.equal(second.start, "2026-11-02T23:00:00.000Z");

  // Thursday, 6pm Pacific: the cancelled session isn't listed as ended.
  assert.equal((await sessionsAt("2026-10-30T01:00:00Z", feed))[0].start, "2026-11-02T23:00:00.000Z");
});
