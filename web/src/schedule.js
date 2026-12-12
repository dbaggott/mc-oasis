// The Schedule page: lists the recent and upcoming sessions from /api/schedule
// in place of the link to Google's view of the calendar, which stays if they
// can't be read.
import "./main.js";
import { sessionRows, zoneName } from "./sessions.js";

const box = document.querySelector(".sessions");
const fallback = box?.firstElementChild;

function sessionsNote(...content) {
  const p = document.createElement("p");
  p.className = "sessions-note";
  p.append(...content);
  return p;
}

function note(...content) {
  box.replaceChildren(sessionsNote(...content));
}

function span(className, text) {
  const el = document.createElement("span");
  el.className = className;
  el.textContent = text;
  return el;
}

// The calendar is the site's own, so its HTML is shown as written. Text with no
// markup in it, from an editor other than Google's web one, keeps its line breaks.
function description(content) {
  const el = document.createElement("div");
  if (/<[a-z]/i.test(content)) {
    el.className = "session-description";
    el.innerHTML = content;
  } else {
    el.className = "session-description session-description-text";
    el.textContent = content;
  }
  return el;
}

const UNSCHEDULED =
  "Session times aren't scheduled yet. We'll survey everyone who signs up to find times that work for as many people as possible.";

const rowClass = (row) => (row.ended ? "session session-ended" : row.underway ? "session session-underway" : "session");

function item(row) {
  const li = document.createElement("li");
  li.className = rowClass(row);
  const date = document.createElement("time");
  date.className = "session-date";
  date.dateTime = row.date;
  date.append(span("session-weekday", row.weekday), span("session-day", row.day), span("session-month", row.month));
  const what = document.createElement("div");
  what.className = "session-what";
  what.append(span("session-time", row.time), span("session-title", row.title));
  if (row.underway) what.append(span("session-badge", "On now"));
  if (row.ended) what.append(span("session-badge session-badge-ended", "Ended"));
  if (row.description) what.append(description(row.description));
  li.append(date, what);
  return li;
}

function list({ sessions, timeZone }) {
  const rows = sessionRows(sessions, timeZone);
  const shown = [];
  if (rows.length > 0) {
    const ol = document.createElement("ol");
    ol.append(...rows.map(item));
    shown.push(ol);
  }
  if (rows.length === 0) shown.push(sessionsNote(UNSCHEDULED));
  else if (rows.every((row) => row.ended)) shown.push(sessionsNote("No more sessions are scheduled yet."));
  if (rows.length > 0) shown.push(sessionsNote(`Times are ${zoneName(timeZone)}.`));
  box.replaceChildren(...shown);
}

if (box && fallback) {
  note("Loading the schedule…");
  try {
    // Longer than a slow cold start takes, so only a stuck request falls back to the link.
    const res = await fetch("/api/schedule", { signal: AbortSignal.timeout(10000) });
    if (!res.ok) throw new Error(`schedule answered ${res.status}`);
    list(await res.json());
  } catch {
    note("The schedule couldn't be loaded here. ", fallback.firstElementChild);
  }
}
