// Variables used by Scriptable.
// These must be at the very top of the file. Do not edit.
// icon-color: blue; icon-glyph: calendar-alt;

/**
 * Timetable Widget (Учёба Final University + Sonline Pro) для iOS Scriptable.
 * Изолированный порт логики Android-проекта (без изменения самого Android-приложения).
 *
 * Что умеет:
 *  - Final University (sis.final.edu.tr): Basic Auth + cookie.php, слияние 45-мин слотов -> недельный шаблон
 *  - Локальный JSON (study_schedule.json): чётность недель, исключения, праздники, импорт/экспорт
 *  - Sonline Pro (api.sonline.su/v3): login, places, get_global_data (кэш 24 ч), timeline_get_day_data, авто-перелогин через Keychain
 *  - Базовый адаптивный виджет (Small / Medium / Large / Lock Screen) с автотемой Light/Dark через Color.dynamic
 *  - Режимы: Сегодня / 2 дня / Неделя (в настройках или через параметр виджета: "день", "2 дня", "неделя", "учёба", "работа")
 *  - Внутри Scriptable (по тапу на виджет): полное расписание, фильтры, карточка события и настройки
 */

const FINAL_BASE = "https://sis.final.edu.tr";
const FINAL_COOKIE_URL = "https://www.final.edu.tr/finalapp/hizmetler/cookie.php";
const FINAL_USER_AGENT = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148";

const SONLINE_BASE = "https://api.sonline.su/v3/";
const SONLINE_APP = "sonlinepro";
const SONLINE_MIN_VERSION = "1.0.96";
const MAPS_TTL_MS = 24 * 60 * 60 * 1000;
const AUTH_ERRORS = new Set(["bad-token", "access-denied", "user-not-found", "auth-required"]);

const KIND_STUDY = "STUDY";
const KIND_WORK = "WORK";

const WIDGET_MODES = {
  TODAY: "TODAY",
  TWO_DAYS: "TWO_DAYS",
  WEEK: "WEEK",
};

const FILTERS = {
  ALL: "ALL",
  STUDY: "STUDY",
  WORK: "WORK",
};

const KEYCHAIN_KEYS = {
  token: "tt_sonline_token",
  login: "tt_sonline_login",
  password: "tt_sonline_password",
};

const SAMPLE_STUDY_SCHEDULE = {
  timezone: "Europe/Bucharest",
  semesterStart: "2026-09-01",
  semesterEnd: "2026-12-27",
  parityAnchor: "2026-09-01",
  lessons: [
    { weekday: 1, start: "08:30", end: "10:00", title: "Математический анализ", room: "312", teacher: "доц. Иванова", parity: "all" },
    { weekday: 1, start: "10:10", end: "11:40", title: "Линейная алгебра", room: "214", teacher: "проф. Смирнов", parity: "all" },
    { weekday: 1, start: "12:10", end: "13:40", title: "Программирование", room: "лаб. 105", teacher: "ст. преп. Кузнецов", parity: "odd" },
    { weekday: 2, start: "08:30", end: "10:00", title: "Физика", room: "401", teacher: "доц. Петров", parity: "all" },
    { weekday: 2, start: "10:10", end: "11:40", title: "Дискретная математика", room: "218", teacher: "доц. Соколова", parity: "all" },
    { weekday: 3, start: "08:30", end: "10:00", title: "Иностранный язык", room: "12", teacher: "преп. Морозова", parity: "all" },
    { weekday: 3, start: "10:10", end: "11:40", title: "Теория вероятностей", room: "306", teacher: "проф. Волков", parity: "even" },
    { weekday: 3, start: "12:10", end: "13:40", title: "Базы данных", room: "лаб. 108", teacher: "доц. Лебедева", parity: "odd" },
    { weekday: 4, start: "08:30", end: "10:00", title: "Архитектура ЭВМ", room: "220", teacher: "доц. Новиков", parity: "all" },
    { weekday: 4, start: "10:10", end: "11:40", title: "Операционные системы", room: "лаб. 102", teacher: "ст. преп. Егоров", parity: "all" },
    { weekday: 5, start: "08:30", end: "10:00", title: "Математический анализ", room: "312", teacher: "доц. Иванова", parity: "all" },
    { weekday: 5, start: "10:10", end: "11:40", title: "Физика", room: "лаб. 405", teacher: "доц. Петров", parity: "even" },
    { weekday: 5, start: "12:10", end: "13:40", title: "Физическая культура", room: "спортзал", teacher: "", parity: "all" },
    { weekday: 6, start: "09:00", end: "10:30", title: "Проектная работа", room: "501", teacher: "доц. Орлов", parity: "odd" },
  ],
  exceptions: [
    { date: "2026-10-17", start: "09:00", end: "12:00", title: "Интенсив по проектной работе", room: "501", teacher: "доц. Орлов", canceled: false },
    { date: "2026-12-05", start: "08:30", end: "10:00", title: "Консультация по матанализу", room: "312", teacher: "доц. Иванова", canceled: false },
  ],
  holidays: ["2026-11-04", "2026-12-31"],
};

// ---------------------------------------------------------------------------
// Time & Date Utilities (pure calendar math + timezone-safe)
// ---------------------------------------------------------------------------

function pad2(n) {
  return String(n).padStart(2, "0");
}

function parseDateParts(iso) {
  if (typeof iso !== "string") return null;
  const m = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso.trim());
  if (!m) return null;
  const y = Number(m[1]);
  const mo = Number(m[2]);
  const d = Number(m[3]);
  const check = new Date(Date.UTC(y, mo - 1, d));
  if (check.getUTCFullYear() !== y || check.getUTCMonth() + 1 !== mo || check.getUTCDate() !== d) {
    return null;
  }
  return { y, m: mo, d };
}

function formatDateParts(p) {
  return `${p.y}-${pad2(p.m)}-${pad2(p.d)}`;
}

function dateToUtcMs(iso) {
  const p = parseDateParts(iso);
  if (!p) return null;
  return Date.UTC(p.y, p.m - 1, p.d);
}

function addDays(iso, offset) {
  const ms = dateToUtcMs(iso);
  if (ms === null) return null;
  const d = new Date(ms + offset * 86400000);
  return `${d.getUTCFullYear()}-${pad2(d.getUTCMonth() + 1)}-${pad2(d.getUTCDate())}`;
}

/** ISO weekday: 1 = Monday .. 7 = Sunday. */
function weekdayIso(iso) {
  const ms = dateToUtcMs(iso);
  if (ms === null) return null;
  const day = new Date(ms).getUTCDay();
  return day === 0 ? 7 : day;
}

function mondayOf(iso) {
  const wd = weekdayIso(iso);
  if (wd === null) return null;
  return addDays(iso, -(wd - 1));
}

/** 1-based week number counted from the anchor Monday. */
function weekNumber(anchorIso, dateIso) {
  const a = mondayOf(anchorIso);
  const d = mondayOf(dateIso);
  if (!a || !d) return 1;
  return Math.floor((dateToUtcMs(d) - dateToUtcMs(a)) / (7 * 86400000)) + 1;
}

function parseDateTime(value) {
  if (typeof value !== "string") return null;
  const m = /^(\d{4}-\d{2}-\d{2})[T ](\d{2}):(\d{2})(?::(\d{2}))?/.exec(value.trim());
  if (!m) return null;
  const dateMs = dateToUtcMs(m[1]);
  if (dateMs === null) return null;
  const hour = Number(m[2]);
  const minute = Number(m[3]);
  const second = Number(m[4] || "0");
  if (hour > 23 || minute > 59 || second > 59) return null;
  const totalMinutes = Math.floor(dateMs / 60000) + hour * 60 + minute;
  return {
    date: m[1],
    hour,
    minute,
    second,
    time: `${pad2(hour)}:${pad2(minute)}`,
    iso: `${m[1]}T${pad2(hour)}:${pad2(minute)}`,
    totalMinutes,
  };
}

function nowPartsInZone(timezone, nowDate = new Date()) {
  const tz = (timezone || "").trim();
  const buildFromParts = (y, mo, d, h, mi) => {
    const hourNorm = h === "24" ? "00" : pad2(Number(h));
    const minNorm = pad2(Number(mi));
    const date = `${y}-${pad2(Number(mo))}-${pad2(Number(d))}`;
    return {
      date,
      hour: Number(hourNorm),
      minute: Number(minNorm),
      time: `${hourNorm}:${minNorm}`,
      iso: `${date}T${hourNorm}:${minNorm}`,
      totalMinutes: Math.floor(dateToUtcMs(date) / 60000) + Number(hourNorm) * 60 + Number(minNorm),
    };
  };

  if (tz) {
    try {
      const fmt = new Intl.DateTimeFormat("en-US", {
        timeZone: tz,
        year: "numeric",
        month: "2-digit",
        day: "2-digit",
        hour: "2-digit",
        minute: "2-digit",
        hourCycle: "h23",
      });
      const map = {};
      for (const part of fmt.formatToParts(nowDate)) {
        if (part.type !== "literal") map[part.type] = part.value;
      }
      if (map.year && map.month && map.day) {
        return buildFromParts(map.year, map.month, map.day, map.hour || "0", map.minute || "0");
      }
    } catch (_) {
      // Fallback to device timezone below.
    }
  }

  return buildFromParts(
    nowDate.getFullYear(),
    nowDate.getMonth() + 1,
    nowDate.getDate(),
    nowDate.getHours(),
    nowDate.getMinutes()
  );
}

function formatEpochHHMM(epochMs) {
  if (!epochMs) return "";
  const d = new Date(epochMs);
  return `${pad2(d.getHours())}:${pad2(d.getMinutes())}`;
}

function defaultSemesterBounds(todayIso) {
  return {
    start: addDays(todayIso, -11 * 7),
    end: addDays(todayIso, 9 * 7),
  };
}

// ---------------------------------------------------------------------------
// Formatting Helpers (parity with EventFormat.kt)
// ---------------------------------------------------------------------------

const COURSE_CODE_REGEX = /^([A-Z]{2,6}\d{3,4}[A-Z]?)\s+(.+)$/;
const ROMAN_NUMERALS = new Set(["I", "II", "III", "IV", "V", "VI", "VII", "VIII"]);
const UPPER_ACRONYMS = new Set(["AI", "IT", "OS", "DB", "UI", "UX", "OOP", "CAD", "API", "SQL", "HTTP", "ML", "IOT", "3D"]);
const SMALL_WORDS = new Set(["and", "of", "in", "to", "for", "with", "on", "at", "by", "or", "the"]);
const MONTHS_SHORT = ["янв", "фев", "мар", "апр", "мая", "июн", "июл", "авг", "сен", "окт", "ноя", "дек"];
const MONTHS_FULL = ["января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа", "сентября", "октября", "ноября", "декабря"];
const WEEKDAYS_SHORT = ["", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"];
const WEEKDAYS_FULL = ["", "Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота", "Воскресенье"];

function hhmm(isoDateTime) {
  if (typeof isoDateTime !== "string") return "";
  const idx = isoDateTime.indexOf("T");
  if (idx >= 0) return isoDateTime.slice(idx + 1, idx + 6);
  return isoDateTime.slice(-5);
}

function timeRange(event) {
  return `${hhmm(event.start)} – ${hhmm(event.end)}`;
}

function isCanceled(event) {
  return event.statusCode === 25 || event.statusCode === 30;
}

function isUpcoming(event, nowParts) {
  const end = parseDateTime(event.end);
  return end !== null && end.totalMinutes > nowParts.totalMinutes;
}

function isOngoing(event, nowParts) {
  const start = parseDateTime(event.start);
  if (!start) return false;
  const end = parseDateTime(event.end) || start;
  return nowParts.totalMinutes >= start.totalMinutes && nowParts.totalMinutes < end.totalMinutes;
}

function eventProgress(event, nowParts) {
  const start = parseDateTime(event.start);
  const end = parseDateTime(event.end);
  if (!start || !end) return null;
  if (nowParts.totalMinutes < start.totalMinutes || nowParts.totalMinutes >= end.totalMinutes) {
    return null;
  }
  const total = Math.max(1, end.totalMinutes - start.totalMinutes);
  const elapsed = Math.max(0, nowParts.totalMinutes - start.totalMinutes);
  return Math.min(0.96, Math.max(0.04, elapsed / total));
}

function pickVisibleWithRecentPast(events, nowParts, maxSlots, excludeId = null) {
  if (maxSlots <= 0) return [];
  const pool = excludeId == null ? events : events.filter((e) => e.id !== excludeId);
  const upcoming = pool.filter((e) => isUpcoming(e, nowParts));
  if (upcoming.length >= maxSlots) return upcoming.slice(0, maxSlots);
  let recentPast = null;
  for (let i = pool.length - 1; i >= 0; i--) {
    if (!isUpcoming(pool[i], nowParts)) {
      recentPast = pool[i];
      break;
    }
  }
  return recentPast ? [recentPast, ...upcoming] : upcoming;
}

const TIMELINE_START_MIN = 8 * 60;
const TIMELINE_END_MIN = 23 * 60;
const TIMELINE_BUCKET_MIN = 30;
const TIMELINE_SLOT_COUNT = 30;

function buildTimelineSlots(events) {
  const slots = new Array(TIMELINE_SLOT_COUNT).fill("FREE");
  for (const event of events) {
    if (isCanceled(event)) continue;
    const start = parseDateTime(event.start);
    if (!start) continue;
    const end = parseDateTime(event.end) || start;
    const sMin = start.hour * 60 + start.minute;
    const eMin = Math.max(sMin + 1, end.hour * 60 + end.minute);

    let firstIdx;
    let lastIdx;
    if (eMin <= TIMELINE_START_MIN) {
      firstIdx = 0;
      lastIdx = 0;
    } else if (sMin >= TIMELINE_END_MIN) {
      firstIdx = TIMELINE_SLOT_COUNT - 1;
      lastIdx = TIMELINE_SLOT_COUNT - 1;
    } else {
      const sClamped = Math.min(TIMELINE_END_MIN - 1, Math.max(TIMELINE_START_MIN, sMin));
      const eClamped = Math.min(TIMELINE_END_MIN, Math.max(sClamped + 1, eMin));
      firstIdx = Math.min(
        TIMELINE_SLOT_COUNT - 1,
        Math.max(0, Math.floor((sClamped - TIMELINE_START_MIN) / TIMELINE_BUCKET_MIN))
      );
      lastIdx = Math.min(
        TIMELINE_SLOT_COUNT - 1,
        Math.max(firstIdx, Math.floor((eClamped - TIMELINE_START_MIN - 1) / TIMELINE_BUCKET_MIN))
      );
    }

    const kind = event.kind === KIND_STUDY ? "STUDY" : "WORK";
    for (let i = firstIdx; i <= lastIdx; i++) {
      if (slots[i] === "FREE" || kind === "WORK") {
        slots[i] = kind;
      }
    }
  }
  return slots;
}

function formatToken(token, isFirst) {
  if (token.includes("-")) {
    return token
      .split("-")
      .map((part, idx) => formatToken(part, isFirst && idx === 0))
      .join("-");
  }
  const upper = token.toUpperCase();
  if (ROMAN_NUMERALS.has(upper) || UPPER_ACRONYMS.has(upper)) return upper;
  const lower = token.toLowerCase();
  if (!isFirst && SMALL_WORDS.has(lower)) return lower;
  return lower.charAt(0).toUpperCase() + lower.slice(1);
}

function formatAllCapsIfNeeded(text) {
  const letters = text.match(/\p{L}/gu) || [];
  if (letters.length === 0 || letters.some((ch) => ch !== ch.toUpperCase())) {
    return text;
  }
  const words = text.split(/\s+/).filter(Boolean);
  return words.map((word, idx) => formatToken(word, idx === 0)).join(" ");
}

function splitStudyTitle(raw) {
  const trimmed = String(raw || "").trim();
  const match = COURSE_CODE_REGEX.exec(trimmed);
  if (!match) return { title: formatAllCapsIfNeeded(trimmed), code: null };
  return {
    title: formatAllCapsIfNeeded(match[2].trim()),
    code: match[1],
  };
}

function displayTitle(event) {
  return event.kind === KIND_STUDY ? splitStudyTitle(event.title).title : event.title;
}

function courseCode(event) {
  return event.kind === KIND_STUDY ? splitStudyTitle(event.title).code : null;
}

function metaLine(event, showClient, includeClientInLine = false) {
  const parts = [];
  if (event.kind === KIND_STUDY) {
    const code = courseCode(event);
    if (code) parts.push(code);
    if (event.subtitle) parts.push(event.subtitle);
  } else {
    if (isCanceled(event)) {
      parts.push(event.statusText || "Отменена");
    }
    if (includeClientInLine && showClient && event.client) {
      parts.push(event.client);
    }
    if (event.subtitle) parts.push(event.subtitle);
  }
  return parts.join(" · ") || null;
}

function rightLabel(event, showClient) {
  if (event.kind === KIND_STUDY) return event.location || null;
  if (showClient && event.client) return event.client;
  return event.location || null;
}

function countdown(event, nowParts) {
  if (isCanceled(event)) return "отменена";
  const start = parseDateTime(event.start);
  if (!start) return "";
  const end = parseDateTime(event.end) || start;
  if (nowParts.totalMinutes >= start.totalMinutes && nowParts.totalMinutes < end.totalMinutes) {
    const rem = end.totalMinutes - nowParts.totalMinutes;
    if (rem < 1) return "заканчивается";
    if (rem < 60) return `идёт · ещё ${rem} мин`;
    return `идёт · до ${hhmm(event.end)}`;
  }
  if (nowParts.totalMinutes >= end.totalMinutes) return "прошло";

  const minutes = start.totalMinutes - nowParts.totalMinutes;
  if (minutes < 1) return "сейчас";
  if (minutes < 60) return `через ${minutes} мин`;
  if (minutes < 24 * 60) {
    const h = Math.floor(minutes / 60);
    const m = minutes % 60;
    return m === 0 ? `через ${h} ч` : `через ${h} ч ${m} м`;
  }
  const days = Math.floor(minutes / (24 * 60));
  const h = Math.floor((minutes % (24 * 60)) / 60);
  return h === 0 ? `через ${days} д` : `через ${days} д ${h} ч`;
}

function countdownShort(event, nowParts) {
  if (isCanceled(event)) return "отмена";
  const start = parseDateTime(event.start);
  if (!start) return "";
  const end = parseDateTime(event.end) || start;
  if (nowParts.totalMinutes >= start.totalMinutes && nowParts.totalMinutes < end.totalMinutes) return "сейчас";
  if (nowParts.totalMinutes >= end.totalMinutes) return "прошло";
  const minutes = start.totalMinutes - nowParts.totalMinutes;
  if (minutes < 1) return "сейчас";
  if (minutes < 60) return `${minutes} мин`;
  if (minutes < 24 * 60) return `${Math.floor(minutes / 60)} ч`;
  return `${Math.floor(minutes / (24 * 60))} д`;
}

function shortDate(iso) {
  const p = parseDateParts(iso);
  if (!p) return "—";
  return `${p.d} ${MONTHS_SHORT[p.m - 1]}`;
}

function dayLabelShort(iso) {
  const p = parseDateParts(iso);
  if (!p) return "Сегодня";
  const wd = weekdayIso(iso);
  return `${WEEKDAYS_SHORT[wd]}, ${p.d} ${MONTHS_SHORT[p.m - 1]}`;
}

function dayLabelFull(iso) {
  const p = parseDateParts(iso);
  if (!p) return "Сегодня";
  const wd = weekdayIso(iso);
  return `${WEEKDAYS_FULL[wd]}, ${p.d} ${MONTHS_FULL[p.m - 1]}`;
}

function categoryLabel(event, todayIso) {
  const kind = event.kind === KIND_STUDY ? "Учёба" : "Работа";
  const date = (event.start || "").slice(0, 10);
  const tomorrow = addDays(todayIso, 1);
  if (date === todayIso) return kind;
  if (date === tomorrow) return `${kind} · Завтра`;
  return `${kind} · ${shortDate(date)}`;
}

function plural(n, one, few, many) {
  const mod10 = n % 10;
  const mod100 = n % 100;
  if (mod10 === 1 && mod100 !== 11) return one;
  if (mod10 >= 2 && mod10 <= 4 && (mod100 < 12 || mod100 > 14)) return few;
  return many;
}

function countsLabel(events) {
  if (!events || events.length === 0) return "—";
  const study = events.filter((e) => e.kind === KIND_STUDY).length;
  const work = events.filter((e) => e.kind !== KIND_STUDY && !isCanceled(e)).length;
  const parts = [];
  if (study > 0) parts.push(`${study} ${plural(study, "пара", "пары", "пар")}`);
  if (work > 0) parts.push(`${work} ${plural(work, "смена", "смены", "смен")}`);
  if (parts.length === 0) return `${events.length} отм.`;
  return parts.join(" · ");
}

function countsCompact(events) {
  if (!events || events.length === 0) return "—";
  const study = events.filter((e) => e.kind === KIND_STUDY).length;
  const work = events.filter((e) => e.kind !== KIND_STUDY && !isCanceled(e)).length;
  if (study > 0 && work > 0) return `${study}п · ${work}с`;
  if (study > 0) return `${study} ${plural(study, "пара", "пары", "пар")}`;
  if (work > 0) return `${work} ${plural(work, "смена", "смены", "смен")}`;
  return `${events.length} отм.`;
}

function daySpan(events) {
  if (!events || events.length === 0) return null;
  const active = events.filter((e) => !isCanceled(e));
  const list = active.length > 0 ? active : events;
  const first = list[0];
  const last = list[list.length - 1];
  return `${hhmm(first.start)} – ${hhmm(last.end)}`;
}

// ---------------------------------------------------------------------------
// Final University API & Converter (parity with FinalApi.kt)
// ---------------------------------------------------------------------------

function base64EncodeUtf8(str) {
  if (typeof Data !== "undefined" && typeof Data.fromString === "function") {
    return Data.fromString(str).toBase64String();
  }
  return Buffer.from(str, "utf8").toString("base64");
}

function parseFinalSlots(array) {
  if (!Array.isArray(array)) return [];
  const result = [];
  for (const item of array) {
    if (!item || typeof item !== "object") continue;
    const start = parseDateTime(item.start);
    const end = parseDateTime(item.end);
    if (!start || !end) continue;
    result.push({
      title: String(item.title || "").trim(),
      location: String(item.loc || "").trim(),
      notes: String(item.notes || "").trim(),
      start,
      end,
    });
  }
  return result;
}

function parseFinalCourses(array) {
  const result = {};
  if (!Array.isArray(array)) return result;
  for (const item of array) {
    if (!item || typeof item !== "object") continue;
    const code = String(item.DersKodu || "").trim();
    if (!code) continue;
    const name = String(item.DersAdi || "").trim();
    if (name) result[code] = name;
  }
  return result;
}

function mergeFinalSlots(slots) {
  const groups = new Map();
  for (const slot of slots) {
    const key = `${slot.title}\u0000${slot.location}\u0000${slot.notes}`;
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(slot);
  }

  const blocks = [];
  for (const group of groups.values()) {
    group.sort((a, b) => a.start.totalMinutes - b.start.totalMinutes);
    let start = null;
    let end = null;
    let title = "";
    let location = "";
    let notes = "";

    const flush = () => {
      if (start && end) {
        blocks.push({ date: start.date, start, end, title, location, notes });
      }
      start = null;
      end = null;
    };

    for (const slot of group) {
      const isSameRun = start && end && slot.start.totalMinutes <= end.totalMinutes + 5;
      if (isSameRun) {
        if (slot.end.totalMinutes > end.totalMinutes) end = slot.end;
      } else {
        flush();
        start = slot.start;
        end = slot.end;
        title = slot.title;
        location = slot.location;
        notes = slot.notes;
      }
    }
    flush();
  }

  blocks.sort((a, b) => {
    const diff = a.start.totalMinutes - b.start.totalMinutes;
    if (diff !== 0) return diff;
    return a.title.localeCompare(b.title);
  });
  return blocks;
}

function toStudySchedule(finalSchedule, semesterStart, semesterEnd, timezone = "Europe/Bucharest") {
  const blocks = mergeFinalSlots(finalSchedule.slots || []);
  const seen = new Set();
  const lessons = [];

  for (const block of blocks) {
    const secIdx = block.title.indexOf(" Section");
    const rawCode = (secIdx >= 0 ? block.title.slice(0, secIdx) : block.title).trim();
    const code = rawCode || block.title.slice(0, 7);
    const name = String((finalSchedule.courses && finalSchedule.courses[code]) || "").trim();
    const title = name ? `${code} ${name}` : code;
    const locParts = block.location.trim().split(/\s+/);
    const room = (locParts.length > 0 ? locParts[locParts.length - 1] : "") || block.location;
    const lesson = {
      weekday: weekdayIso(block.date),
      start: block.start.time,
      end: block.end.time,
      title,
      room,
      teacher: block.notes,
      parity: "all",
    };
    const key = [lesson.weekday, lesson.start, lesson.end, lesson.title, lesson.room, lesson.teacher].join("\u0000");
    if (!seen.has(key)) {
      seen.add(key);
      lessons.push(lesson);
    }
  }

  lessons.sort((a, b) => a.weekday - b.weekday || a.start.localeCompare(b.start));

  return {
    timezone,
    semesterStart,
    semesterEnd,
    parityAnchor: semesterStart,
    lessons,
    exceptions: [],
    holidays: [],
  };
}

async function httpText(url, options = {}) {
  const req = new Request(url);
  req.method = options.method || "GET";
  req.headers = options.headers || {};
  req.timeoutInterval = options.timeout || 20;
  if (options.body !== undefined) {
    req.body = typeof options.body === "string" ? options.body : JSON.stringify(options.body);
  }
  const text = await req.loadString();
  const status = (req.response && req.response.statusCode) || 0;
  const cookies = (req.response && req.response.cookies) || [];
  return { status, text: text || "", cookies };
}

async function primeFinalCookie() {
  try {
    const res = await httpText(FINAL_COOKIE_URL, {
      headers: { "User-Agent": FINAL_USER_AGENT },
      timeout: 10,
    });
    if (res.status >= 200 && res.status < 300) {
      const json = JSON.parse(res.text);
      if (json && json.ASP_NET_SessionId) return String(json.ASP_NET_SessionId);
    }
  } catch (_) {
    // Best-effort like FinalApi.kt.
  }
  return null;
}

async function finalGet(path, student, password, sessionState) {
  const headers = {
    Authorization: `Basic ${base64EncodeUtf8(`${student}:${password}`)}`,
    Accept: "application/json",
    "User-Agent": FINAL_USER_AGENT,
  };
  if (sessionState.cookie) {
    headers.Cookie = `ASP.NET_SessionId=${sessionState.cookie}`;
  }
  const res = await httpText(`${FINAL_BASE}${path}`, { headers, timeout: 25 });
  for (const c of res.cookies) {
    if (c && c.name === "ASP.NET_SessionId" && c.value) {
      sessionState.cookie = c.value;
    }
  }
  let json;
  try {
    json = JSON.parse(res.text);
  } catch (_) {
    throw new Error(`HTTP ${res.status}: ${res.text.slice(0, 200)}`);
  }
  if (res.status < 200 || res.status >= 300) {
    const msg = (json && json.message) || `HTTP ${res.status}`;
    throw new Error(`${msg} (HTTP ${res.status})`);
  }
  return json;
}

async function fetchFinalSchedule(student, password) {
  const sessionState = { cookie: await primeFinalCookie() };
  const studentJson = await finalGet("/api/ogrenci/", student, password, sessionState);
  if (!studentJson.success) {
    throw new Error(`Вход: ${studentJson.message || "не удалось войти в СИС"}`);
  }
  const studentData = studentJson.data;
  if (!studentData) throw new Error("Вход: пустой ответ СИС");

  const scheduleJson = await finalGet("/DersProgrami", student, password, sessionState);
  if (!scheduleJson.success) {
    throw new Error(`Расписание: ${scheduleJson.message || "недоступно"}`);
  }

  let courses = {};
  try {
    const coursesJson = await finalGet("/api/ogrenciders", student, password, sessionState);
    courses = parseFinalCourses(coursesJson.data);
  } catch (_) {
    // Course names are optional fallback.
  }

  return {
    student: {
      no: String(studentData.OgrenciNo || ""),
      name: String(studentData.AdiSoyadi || ""),
      department: String(studentData.BolumAdi || ""),
      className: String(studentData.SinifAdi || ""),
    },
    slots: parseFinalSlots(scheduleJson.data),
    courses,
  };
}

// ---------------------------------------------------------------------------
// Sonline Pro API & Parser (parity with SonlineApi.kt)
// ---------------------------------------------------------------------------

function makeApiError(code, message, httpCode = 0) {
  const err = new Error(message);
  err.code = code || "";
  err.httpCode = httpCode;
  return err;
}

function cleanServiceName(raw) {
  const str = String(raw || "");
  const beforePipe = str.split("|")[0].trim();
  const short = beforePipe.split("(")[0].trim();
  return short || beforePipe || str.trim();
}

function parseSonlineGlobalData(json) {
  const data = (json && json.data) || {};
  const employees = {};
  if (Array.isArray(data.employees)) {
    for (const e of data.employees) {
      if (e && e.id != null) employees[String(e.id)] = String(e.name || "");
    }
  }
  const services = {};
  if (Array.isArray(data.services)) {
    for (const s of data.services) {
      if (s && s.id != null) services[String(s.id)] = String(s.name || "");
    }
  }
  const statuses = {};
  const customStatuses = data.place && data.place.orders_custom_statuses;
  if (Array.isArray(customStatuses)) {
    for (const st of customStatuses) {
      if (st && st.id != null) statuses[String(st.id)] = String(st.name || "");
    }
  }
  return { employees, services, statuses, fetchedAt: Date.now() };
}

function parseSonlineOrder(order, fallbackDate, employeeName, staffName, maps) {
  if (!order || typeof order !== "object") return null;
  const servicesOrder = Array.isArray(order.services_order)
    ? order.services_order[0]
    : order.services_order;
  const info = Array.isArray(order.info) ? order.info[0] : order.info;
  const source = servicesOrder || info;
  if (!source || typeof source !== "object") return null;

  const from = String(source.from_time || "").slice(0, 5);
  if (from.length < 4) return null;
  const to = String(source.to_time || "").slice(0, 5) || from;
  const date = String(source.date || "").slice(0, 10) || fallbackDate;

  const statusRaw = source.status != null ? String(source.status) : "";
  const statusParsed = /^\d+$/.test(statusRaw)
    ? Number(statusRaw)
    : info && info.status != null && /^\d+$/.test(String(info.status))
      ? Number(info.status)
      : null;

  const client = order.client || null;
  const clientName = client && client.name ? String(client.name).trim() : "";
  const phone = client && client.phone ? String(client.phone).trim() : "";
  const hasRealPhone = /\d/.test(phone);

  const serviceNames = [];
  if (Array.isArray(order.services)) {
    for (const s of order.services) {
      if (!s || s.id == null) continue;
      const name = maps.services && maps.services[String(s.id)];
      if (name && name.trim()) serviceNames.push(cleanServiceName(name));
    }
  }

  const comment = String(order.comment || "").trim().replace(/\n/g, " ");
  const statusText = statusParsed != null && maps.statuses ? maps.statuses[String(statusParsed)] || null : null;

  let priceRaw = source.discount_price != null ? String(source.discount_price).trim() : "";
  if (!priceRaw && order.sum != null) priceRaw = String(order.sum).trim();
  let price = null;
  if (priceRaw && priceRaw !== "0" && priceRaw !== "0.00" && priceRaw !== "0.0") {
    price = priceRaw.endsWith(".00") ? priceRaw.slice(0, -3) : priceRaw;
  }

  const subtitleParts = [];
  if (serviceNames.length === 0) {
    if (comment) subtitleParts.push(comment.slice(0, 50));
    if (employeeName && employeeName !== staffName) subtitleParts.push(employeeName);
  } else if (comment) {
    subtitleParts.push(comment.slice(0, 50));
  }

  const orderId = (source.id != null && String(source.id)) || String(order.id || "");
  const displayTitleText = serviceNames.length > 0
    ? serviceNames.join(", ")
    : clientName || (hasRealPhone ? phone : "Запись");

  return {
    id: `work-${orderId}-${date}-${from}`,
    kind: KIND_WORK,
    title: displayTitleText,
    subtitle: subtitleParts.join(" • ") || null,
    client: clientName || null,
    start: `${date}T${from}`,
    end: `${date}T${to}`,
    location: employeeName && employeeName !== staffName ? employeeName : null,
    statusCode: statusParsed,
    statusText,
    price,
  };
}

function parseSonlineTimelineEvents(data, fallbackDate, maps, staffId = 0, staffName = null) {
  const days = Array.isArray(data) ? data : data && typeof data === "object" ? [data] : [];
  const events = [];

  for (let index = 0; index < days.length; index++) {
    const day = days[index];
    if (!day || typeof day !== "object") continue;
    const rawDate = String(day.date || "").slice(0, 10);
    const dayDate = rawDate || addDays(fallbackDate, index);
    const employees = Array.isArray(day.employees) ? day.employees : [];

    for (const employee of employees) {
      if (!employee || typeof employee !== "object") continue;
      const employeeId = Number(employee.id || 0);
      if (staffId > 0 && employeeId !== Number(staffId)) continue;

      const empName =
        (maps.employees && maps.employees[String(employeeId)]) ||
        (staffId > 0 && employeeId === Number(staffId) ? staffName : null);
      const orders = Array.isArray(employee.orders) ? employee.orders : [];

      for (const order of orders) {
        if (!order || typeof order !== "object") continue;
        if (staffId > 0 && Array.isArray(order.employees) && order.employees[0] && order.employees[0].id != null) {
          const orderEmpId = Number(order.employees[0].id);
          if (!Number.isNaN(orderEmpId) && orderEmpId !== Number(staffId)) continue;
        }
        const ev = parseSonlineOrder(order, dayDate, empName, staffName, maps);
        if (ev) events.push(ev);
      }
    }
  }
  return events;
}

async function sonlineExecute(method, path, token, query = {}, body = null, timeout = 12) {
  const qs = Object.entries(query)
    .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(String(v))}`)
    .join("&");
  const cleanPath = path.replace(/^\/+/, "");
  const url = `${SONLINE_BASE}${cleanPath}${qs ? `?${qs}` : ""}`;
  const headers = {
    Accept: "application/json",
    app: SONLINE_APP,
    "min-version": SONLINE_MIN_VERSION,
  };
  if (token) headers.token = token;
  if (method.toUpperCase() === "POST") {
    headers["Content-Type"] = "application/json";
  }

  const res = await httpText(url, {
    method: method.toUpperCase(),
    headers,
    body: method.toUpperCase() === "POST" ? body || {} : undefined,
    timeout,
  });

  let json;
  try {
    json = JSON.parse(res.text);
  } catch (_) {
    throw new Error(`HTTP ${res.status}: ${res.text.slice(0, 200)}`);
  }
  if (res.status < 200 || res.status >= 300 || json.result === "error") {
    const code = String(json.code || "");
    const message = String(json.message || "").trim() || `HTTP ${res.status}${code ? ` (${code})` : ""}`;
    throw makeApiError(code, message, res.status);
  }
  return { httpCode: res.status, json };
}

async function sonlineLogin(login, password) {
  const res = await sonlineExecute("POST", "login", null, {}, { login: login.trim(), password });
  const data = res.json.data;
  if (!data) throw makeApiError("empty-data", res.json.message || "Пустой ответ сервера", res.httpCode);
  const token = String(data.token || "");
  if (!token) throw makeApiError("no-token", data.message || "Сервер не вернул токен доступа", res.httpCode);
  return {
    id: Number(data.id || 0),
    login: String(data.login || login),
    name: String(data.name || login),
    token,
    staffId: Number(data.staff_id || 0),
    isMaster: Boolean(data.is_master),
  };
}

async function sonlinePlaces(token) {
  const res = await sonlineExecute("GET", "places", token);
  const data = res.json.data;
  const arr = Array.isArray(data) ? data : data && Array.isArray(data.places) ? data.places : [];
  const places = [];
  for (const item of arr) {
    if (!item || !item.id) continue;
    places.push({
      id: Number(item.id),
      title: String(item.title || item.name || "Салон"),
      address: String(item.address || ""),
    });
  }
  return places;
}

async function sonlineGlobalMaps(token, placeId) {
  const res = await sonlineExecute("GET", "get_global_data", token, { place_id: placeId });
  return parseSonlineGlobalData(res.json);
}

async function sonlineTimelineRange(token, placeId, fromIso, toIso, maps, staffId = 0, staffName = null) {
  const res = await sonlineExecute("GET", "timeline_get_day_data", token, {
    place_id: placeId,
    date_from: fromIso,
    date_to: toIso,
  });
  const all = parseSonlineTimelineEvents(res.json.data, fromIso, maps, staffId, staffName)
    .sort((a, b) => a.start.localeCompare(b.start));

  const byDay = {};
  for (let offset = 0; ; offset++) {
    const day = addDays(fromIso, offset);
    if (!day || day > toIso) break;
    byDay[day] = all.filter((e) => (e.start || "").startsWith(day));
  }
  return byDay;
}

// ---------------------------------------------------------------------------
// Schedule Resolution & Snapshot Merging (parity with ScheduleRepository.kt)
// ---------------------------------------------------------------------------

function studyEventsForDate(dateIso, schedule) {
  if (!schedule || typeof schedule !== "object") return [];
  if (schedule.semesterStart && dateIso < schedule.semesterStart) return [];
  if (schedule.semesterEnd && dateIso > schedule.semesterEnd) return [];
  if (Array.isArray(schedule.holidays) && schedule.holidays.includes(dateIso)) return [];

  const anchor = schedule.parityAnchor || schedule.semesterStart || dateIso;
  const week = weekNumber(anchor, dateIso);
  const parity = Math.abs(week % 2) === 1 ? "odd" : "even";
  const wd = weekdayIso(dateIso);
  const result = [];

  for (const ex of schedule.exceptions || []) {
    if (!ex || ex.date !== dateIso || ex.canceled) continue;
    result.push({
      id: `study-${ex.date}-${ex.start}-${ex.title}`,
      kind: KIND_STUDY,
      title: ex.title,
      subtitle: ex.teacher ? String(ex.teacher).trim() || null : null,
      client: null,
      start: `${ex.date}T${String(ex.start).slice(0, 5)}`,
      end: `${ex.date}T${String(ex.end).slice(0, 5)}`,
      location: ex.room ? String(ex.room).trim() || null : null,
      statusCode: null,
      statusText: null,
      price: null,
    });
  }

  for (const lesson of schedule.lessons || []) {
    if (!lesson || lesson.weekday !== wd) continue;
    const matchesWeek = Array.isArray(lesson.weeks) && lesson.weeks.length > 0
      ? lesson.weeks.includes(week)
      : String(lesson.parity || "all").toLowerCase() === "all" ||
        String(lesson.parity || "").toLowerCase() === parity;
    if (!matchesWeek) continue;

    result.push({
      id: `study-${dateIso}-${lesson.start}-${lesson.title}`,
      kind: KIND_STUDY,
      title: lesson.title,
      subtitle: lesson.teacher ? String(lesson.teacher).trim() || null : null,
      client: null,
      start: `${dateIso}T${String(lesson.start).slice(0, 5)}`,
      end: `${dateIso}T${String(lesson.end).slice(0, 5)}`,
      location: lesson.room ? String(lesson.room).trim() || null : null,
      statusCode: null,
      statusText: null,
      price: null,
    });
  }

  result.sort((a, b) => a.start.localeCompare(b.start));
  return result;
}

function buildSnapshot(schedule, workByDay, nowParts, meta = {}) {
  const today = nowParts.date;
  const week = [];
  for (let offset = 0; offset < 7; offset++) {
    const date = addDays(today, offset);
    const merged = [...studyEventsForDate(date, schedule), ...(workByDay[date] || [])]
      .sort((a, b) => a.start.localeCompare(b.start));
    week.push({ date, events: merged });
  }
  return {
    date: today,
    events: week[0].events,
    tomorrow: week[1].events,
    week,
    updatedAt: meta.updatedAt || 0,
    sonlineOk: Boolean(meta.sonlineOk),
    message: meta.message || null,
    timezone: (schedule && schedule.timezone) || "",
  };
}

function snapshotForTodayFromCache(schedule, cachedSnapshot, nowDate = new Date()) {
  const nowParts = nowPartsInZone(schedule && schedule.timezone, nowDate);
  const workByDay = {};
  if (cachedSnapshot && Array.isArray(cachedSnapshot.week)) {
    for (const day of cachedSnapshot.week) {
      if (day && day.date) {
        workByDay[day.date] = (day.events || []).filter((e) => e.kind !== KIND_STUDY);
      }
    }
  } else if (cachedSnapshot && cachedSnapshot.date) {
    workByDay[cachedSnapshot.date] = (cachedSnapshot.events || []).filter((e) => e.kind !== KIND_STUDY);
    const tmr = addDays(cachedSnapshot.date, 1);
    workByDay[tmr] = (cachedSnapshot.tomorrow || []).filter((e) => e.kind !== KIND_STUDY);
  }
  return buildSnapshot(schedule, workByDay, nowParts, {
    updatedAt: cachedSnapshot ? cachedSnapshot.updatedAt : 0,
    sonlineOk: cachedSnapshot ? cachedSnapshot.sonlineOk : false,
    message: cachedSnapshot ? cachedSnapshot.message : null,
  });
}

// ---------------------------------------------------------------------------
// Local Storage & Keychain Repository
// ---------------------------------------------------------------------------

function createStorage() {
  const fm = FileManager.local();
  const rootDir = fm.joinPath(fm.documentsDirectory(), "timetable_widget");
  if (!fm.fileExists(rootDir)) {
    fm.createDirectory(rootDir, true);
  }

  const configPath = fm.joinPath(rootDir, "config.json");
  const studyPath = fm.joinPath(rootDir, "study_schedule.json");
  const snapshotPath = fm.joinPath(rootDir, "snapshot.json");

  const readJson = (path, fallback) => {
    if (!fm.fileExists(path)) return fallback;
    try {
      return JSON.parse(fm.readString(path));
    } catch (_) {
      return fallback;
    }
  };

  const writeJson = (path, obj) => {
    fm.writeString(path, JSON.stringify(obj, null, 2));
  };

  const defaultConfig = () => ({
    widgetMode: WIDGET_MODES.TODAY,
    filter: FILTERS.ALL,
    refreshMinutes: 30,
    showClientsInWidget: true,
    sonlineEnabled: false,
    userName: "",
    userLogin: "",
    userId: 0,
    staffId: 0,
    placeId: 0,
    placeTitle: "",
    places: [],
    maps: null,
    finalStudent: "",
    semesterStart: "",
    semesterEnd: "",
  });

  const loadConfig = () => ({ ...defaultConfig(), ...readJson(configPath, {}) });
  const saveConfig = (cfg) => writeJson(configPath, cfg);

  const ensureStudySeeded = () => {
    if (!fm.fileExists(studyPath)) {
      writeJson(studyPath, SAMPLE_STUDY_SCHEDULE);
    }
  };

  const loadStudySchedule = () => {
    ensureStudySeeded();
    return readJson(studyPath, SAMPLE_STUDY_SCHEDULE);
  };

  const saveStudySchedule = (schedule) => {
    writeJson(studyPath, schedule);
  };

  const resetStudySchedule = () => {
    writeJson(studyPath, SAMPLE_STUDY_SCHEDULE);
    return SAMPLE_STUDY_SCHEDULE;
  };

  const loadSnapshot = () => readJson(snapshotPath, null);
  const saveSnapshot = (snap) => writeJson(snapshotPath, snap);

  const getSecret = (k) => (Keychain.contains(k) ? Keychain.get(k) : "");
  const setSecret = (k, v) => {
    if (v) Keychain.set(k, String(v));
    else if (Keychain.contains(k)) Keychain.remove(k);
  };
  const clearSecrets = () => {
    for (const k of Object.values(KEYCHAIN_KEYS)) {
      if (Keychain.contains(k)) Keychain.remove(k);
    }
  };

  return {
    studyPath,
    loadConfig,
    saveConfig,
    loadStudySchedule,
    saveStudySchedule,
    resetStudySchedule,
    loadSnapshot,
    saveSnapshot,
    getSecret,
    setSecret,
    clearSecrets,
  };
}

async function withSonlineAuth(storage, fn) {
  let token = storage.getSecret(KEYCHAIN_KEYS.token);
  try {
    return await fn(token);
  } catch (err) {
    const login = storage.getSecret(KEYCHAIN_KEYS.login);
    const password = storage.getSecret(KEYCHAIN_KEYS.password);
    if (!AUTH_ERRORS.has(err.code) || !login || !password) throw err;
    const user = await sonlineLogin(login, password);
    storage.setSecret(KEYCHAIN_KEYS.token, user.token);
    const cfg = storage.loadConfig();
    cfg.userName = user.name;
    cfg.userLogin = user.login;
    cfg.userId = user.id;
    cfg.staffId = user.staffId;
    storage.saveConfig(cfg);
    return await fn(user.token);
  }
}

async function refreshSnapshot(storage) {
  const cfg = storage.loadConfig();
  const schedule = storage.loadStudySchedule();
  const nowParts = nowPartsInZone(schedule.timezone);
  const today = nowParts.date;
  const weekEnd = addDays(today, 6);

  let workByDay = {};
  let sonlineOk = false;
  let message = null;

  if (cfg.sonlineEnabled) {
    const token = storage.getSecret(KEYCHAIN_KEYS.token);
    if (!token) {
      message = "Sonline: войдите в аккаунт";
    } else {
      try {
        let placeId = cfg.placeId;
        if (!placeId) {
          const places = await withSonlineAuth(storage, (t) => sonlinePlaces(t));
          cfg.places = places;
          if (places.length > 0) {
            placeId = places[0].id;
            cfg.placeId = placeId;
            cfg.placeTitle = places[0].title;
            cfg.maps = null;
          }
          storage.saveConfig(cfg);
        }

        if (!placeId) {
          message = "Sonline: не найден салон";
        } else {
          let maps = cfg.maps;
          if (!maps || !maps.fetchedAt || Date.now() - maps.fetchedAt >= MAPS_TTL_MS) {
            try {
              maps = await withSonlineAuth(storage, (t) => sonlineGlobalMaps(t, placeId));
              cfg.maps = maps;
              storage.saveConfig(cfg);
            } catch (_) {
              maps = maps || { employees: {}, services: {}, statuses: {}, fetchedAt: 0 };
            }
          }
          const latestCfg = storage.loadConfig();
          workByDay = await withSonlineAuth(storage, (t) =>
            sonlineTimelineRange(t, placeId, today, weekEnd, maps, latestCfg.staffId, latestCfg.userName)
          );
          sonlineOk = true;
        }
      } catch (err) {
        message = `Sonline: ${err.message || "ошибка сети"}`;
        // Keep previously cached work events if network failed.
        const prev = storage.loadSnapshot();
        if (prev && Array.isArray(prev.week)) {
          for (const day of prev.week) {
            if (day && day.date) {
              workByDay[day.date] = (day.events || []).filter((e) => e.kind !== KIND_STUDY);
            }
          }
        }
      }
    }
  }

  const snapshot = buildSnapshot(schedule, workByDay, nowParts, {
    updatedAt: Date.now(),
    sonlineOk,
    message,
  });
  storage.saveSnapshot(snapshot);
  return snapshot;
}

// ---------------------------------------------------------------------------
// Widget Parameter Parsing & Filtering
// ---------------------------------------------------------------------------

function parseWidgetParam(paramRaw, fallbackMode, fallbackFilter = FILTERS.ALL) {
  const text = String(paramRaw || "").trim().toLowerCase();
  let mode = fallbackMode;
  let filter = fallbackFilter;
  if (!text) return { mode, filter };

  if (/(^|[\s,;])(week|нед|неделя)([\s,;]|$)/.test(text)) mode = WIDGET_MODES.WEEK;
  else if (/(^|[\s,;])(2|two|2days|two_days|2дня|2 дня)([\s,;]|$)/.test(text)) mode = WIDGET_MODES.TWO_DAYS;
  else if (/(^|[\s,;])(today|day|день|сегодня)([\s,;]|$)/.test(text)) mode = WIDGET_MODES.TODAY;

  if (/(^|[\s,;])(study|учеба|учёба|пары)([\s,;]|$)/.test(text)) filter = FILTERS.STUDY;
  else if (/(^|[\s,;])(work|работа|sonline)([\s,;]|$)/.test(text)) filter = FILTERS.WORK;

  return { mode, filter };
}

function applyFilter(events, filter) {
  if (filter === FILTERS.STUDY) return events.filter((e) => e.kind === KIND_STUDY);
  if (filter === FILTERS.WORK) return events.filter((e) => e.kind !== KIND_STUDY);
  return events;
}

function filterSnapshot(snapshot, filter) {
  if (filter === FILTERS.ALL) return snapshot;
  return {
    ...snapshot,
    events: applyFilter(snapshot.events || [], filter),
    tomorrow: applyFilter(snapshot.tomorrow || [], filter),
    week: (snapshot.week || []).map((d) => ({
      date: d.date,
      events: applyFilter(d.events || [], filter),
    })),
  };
}

// ---------------------------------------------------------------------------
// Basic Adaptive Widget UI (ListWidget + Color.dynamic)
// ---------------------------------------------------------------------------

function makePalette() {
  return {
    bg: Color.dynamic(new Color("#F8FAFC"), new Color("#0F172A")),
    card: Color.dynamic(new Color("#E2E8F0", 0.55), new Color("#1E293B", 0.85)),
    studyCard: Color.dynamic(new Color("#DBEAFE"), new Color("#1E3A8A", 0.45)),
    workCard: Color.dynamic(new Color("#FEF3C7"), new Color("#78350F", 0.45)),
    text: Color.dynamic(new Color("#0F172A"), new Color("#F8FAFC")),
    muted: Color.dynamic(new Color("#475569"), new Color("#CBD5E1")),
    faint: Color.dynamic(new Color("#64748B"), new Color("#94A3B8")),
    study: Color.dynamic(new Color("#1D4ED8"), new Color("#93C5FD")),
    work: Color.dynamic(new Color("#B45309"), new Color("#FCD34D")),
    studyBar: Color.dynamic(new Color("#2563EB"), new Color("#60A5FA")),
    workBar: Color.dynamic(new Color("#D97706"), new Color("#FBBF24")),
    freeBar: Color.dynamic(new Color("#CBD5E1"), new Color("#334155")),
    ok: Color.dynamic(new Color("#16A34A"), new Color("#4ADE80")),
    warn: Color.dynamic(new Color("#DC2626"), new Color("#F87171")),
  };
}

function accentFor(event, palette) {
  if (isCanceled(event)) return palette.faint;
  return event.kind === KIND_STUDY ? palette.studyBar : palette.workBar;
}

function addProgressBar(parent, progress, fillColor, trackColor, width, height = 4) {
  const bar = parent.addStack();
  bar.layoutHorizontally();
  bar.cornerRadius = Math.floor(height / 2);
  const filledW = Math.max(4, Math.round(width * progress));
  const restW = Math.max(0, width - filledW);

  const filled = bar.addStack();
  filled.size = new Size(filledW, height);
  filled.backgroundColor = fillColor;

  if (restW > 0) {
    const rest = bar.addStack();
    rest.size = new Size(restW, height);
    rest.backgroundColor = trackColor;
  }
}

function addOccupancyBar(parent, events, palette, width = 240, height = 4) {
  const slots = buildTimelineSlots(events);
  const runs = [];
  for (const kind of slots) {
    if (runs.length > 0 && runs[runs.length - 1].kind === kind) {
      runs[runs.length - 1].count += 1;
    } else {
      runs.push({ kind, count: 1 });
    }
  }
  const slotW = width / TIMELINE_SLOT_COUNT;
  const bar = parent.addStack();
  bar.layoutHorizontally();
  bar.cornerRadius = 2;

  for (const run of runs) {
    const seg = bar.addStack();
    seg.size = new Size(Math.max(2, Math.round(run.count * slotW)), height);
    seg.backgroundColor =
      run.kind === "STUDY" ? palette.studyBar : run.kind === "WORK" ? palette.workBar : palette.freeBar;
  }
}

function addEventRow(parent, event, nowParts, palette, showClient, options = {}) {
  const isPast = !isUpcoming(event, nowParts);
  const canceled = isCanceled(event);
  const row = parent.addStack();
  row.layoutHorizontally();
  row.centerAlignContent();
  row.spacing = 6;

  const pill = row.addStack();
  pill.size = new Size(3, options.compact ? 22 : 28);
  pill.cornerRadius = 1.5;
  pill.backgroundColor = isPast || canceled ? palette.faint : accentFor(event, palette);

  const body = row.addStack();
  body.layoutVertically();
  body.spacing = 1;

  const top = body.addStack();
  top.layoutHorizontally();
  top.centerAlignContent();

  const titleTxt = top.addText(displayTitle(event));
  titleTxt.font = Font.semiboldSystemFont(options.compact ? 11 : 12);
  titleTxt.textColor = isPast || canceled ? palette.faint : palette.text;
  titleTxt.lineLimit = 1;

  top.addSpacer();

  const timeTxt = top.addText(options.compact ? hhmm(event.start) : timeRange(event));
  timeTxt.font = Font.mediumMonospacedSystemFont(options.compact ? 10 : 11);
  timeTxt.textColor = isPast || canceled ? palette.faint : palette.muted;
  timeTxt.lineLimit = 1;

  const subParts = [];
  const meta = metaLine(event, showClient, false);
  const right = rightLabel(event, showClient);
  if (meta) subParts.push(meta);
  if (right) subParts.push(right);

  if (subParts.length > 0 && !options.hideSub) {
    const subTxt = body.addText(subParts.join(" · "));
    subTxt.font = Font.systemFont(10);
    subTxt.textColor = palette.faint;
    subTxt.lineLimit = 1;
  }
}

function renderSmallWidget(widget, snapshot, nowParts, palette, showClient) {
  widget.setPadding(12, 12, 12, 12);
  const events = snapshot.events || [];
  const next = events.find((e) => isUpcoming(e, nowParts));
  const tomorrowFirst = (snapshot.tomorrow || []).find((e) => !isCanceled(e));
  const target = next || tomorrowFirst;

  if (!target) {
    const hdr = widget.addText("РАСПИСАНИЕ");
    hdr.font = Font.boldSystemFont(10);
    hdr.textColor = palette.faint;
    widget.addSpacer();
    const empty = widget.addText("Событий нет");
    empty.font = Font.semiboldSystemFont(14);
    empty.textColor = palette.text;
    widget.addSpacer();
    return;
  }

  const top = widget.addStack();
  top.layoutHorizontally();
  top.centerAlignContent();
  const cat = top.addText(categoryLabel(target, snapshot.date).toUpperCase());
  cat.font = Font.boldSystemFont(10);
  cat.textColor = target.kind === KIND_STUDY ? palette.study : palette.work;
  top.addSpacer();
  const cd = top.addText(countdownShort(target, nowParts));
  cd.font = Font.semiboldSystemFont(10);
  cd.textColor = isOngoing(target, nowParts) ? palette.ok : palette.muted;

  widget.addSpacer(6);

  const titleTxt = widget.addText(displayTitle(target));
  titleTxt.font = Font.boldSystemFont(14);
  titleTxt.textColor = palette.text;
  titleTxt.lineLimit = 2;

  const prog = eventProgress(target, nowParts);
  if (prog !== null) {
    widget.addSpacer(5);
    addProgressBar(widget, prog, accentFor(target, palette), palette.freeBar, 126, 4);
  }

  widget.addSpacer();

  const timeTxt = widget.addText(timeRange(target));
  timeTxt.font = Font.mediumMonospacedSystemFont(11);
  timeTxt.textColor = palette.muted;

  const right = rightLabel(target, showClient) || metaLine(target, showClient, false);
  if (right) {
    const locTxt = widget.addText(right);
    locTxt.font = Font.systemFont(11);
    locTxt.textColor = palette.faint;
    locTxt.lineLimit = 1;
  }
}

function renderMediumWidget(widget, snapshot, nowParts, palette, showClient) {
  widget.setPadding(12, 12, 12, 12);
  const events = snapshot.events || [];
  const hero = events.find((e) => isUpcoming(e, nowParts)) || (snapshot.tomorrow || []).find((e) => !isCanceled(e));

  const cols = widget.addStack();
  cols.layoutHorizontally();
  cols.spacing = 10;

  // Left: Hero card
  const left = cols.addStack();
  left.layoutVertically();
  left.setPadding(10, 10, 10, 10);
  left.cornerRadius = 12;
  left.backgroundColor = !hero
    ? palette.card
    : hero.kind === KIND_STUDY
      ? palette.studyCard
      : palette.workCard;
  left.size = new Size(136, 0);

  if (hero) {
    const cat = left.addText(categoryLabel(hero, snapshot.date));
    cat.font = Font.boldSystemFont(10);
    cat.textColor = hero.kind === KIND_STUDY ? palette.study : palette.work;
    cat.lineLimit = 1;

    const cd = left.addText(countdown(hero, nowParts));
    cd.font = Font.semiboldSystemFont(11);
    cd.textColor = isOngoing(hero, nowParts) ? palette.ok : palette.muted;
    cd.lineLimit = 1;

    left.addSpacer(4);

    const t = left.addText(displayTitle(hero));
    t.font = Font.boldSystemFont(13);
    t.textColor = palette.text;
    t.lineLimit = 2;

    const prog = eventProgress(hero, nowParts);
    if (prog !== null) {
      left.addSpacer(5);
      addProgressBar(left, prog, accentFor(hero, palette), palette.freeBar, 114, 4);
    }

    left.addSpacer();

    const tm = left.addText(timeRange(hero));
    tm.font = Font.mediumMonospacedSystemFont(11);
    tm.textColor = palette.text;

    const sub = rightLabel(hero, showClient) || metaLine(hero, showClient, false);
    if (sub) {
      const s = left.addText(sub);
      s.font = Font.systemFont(10);
      s.textColor = palette.muted;
      s.lineLimit = 1;
    }
  } else {
    const empty = left.addText("На сегодня событий нет");
    empty.font = Font.semiboldSystemFont(12);
    empty.textColor = palette.text;
    left.addSpacer();
  }

  // Right: Next list
  const right = cols.addStack();
  right.layoutVertically();
  right.spacing = 6;

  const upcomingRest = events.filter((e) => isUpcoming(e, nowParts) && (!hero || e.id !== hero.id));
  const rightTitle = right.addText(upcomingRest.length > 0 ? "ДАЛЕЕ" : "ЗАВТРА");
  rightTitle.font = Font.boldSystemFont(10);
  rightTitle.textColor = palette.faint;

  const list = upcomingRest.length > 0 ? upcomingRest.slice(0, 3) : (snapshot.tomorrow || []).slice(0, 3);
  if (list.length === 0) {
    const none = right.addText("Свободно");
    none.font = Font.systemFont(12);
    none.textColor = palette.muted;
  } else {
    for (const item of list) {
      addEventRow(right, item, nowParts, palette, showClient, { compact: true, hideSub: true });
    }
    const extra = upcomingRest.length > 3 ? upcomingRest.length - 3 : 0;
    if (extra > 0) {
      const more = right.addText(`Ещё ${extra} →`);
      more.font = Font.systemFont(10);
      more.textColor = palette.faint;
    }
  }
  right.addSpacer();
}

function renderLargeHeader(widget, snapshot, mode, filter, palette) {
  const header = widget.addStack();
  header.layoutHorizontally();
  header.centerAlignContent();

  const titleText =
    mode === WIDGET_MODES.WEEK
      ? "Неделя"
      : mode === WIDGET_MODES.TWO_DAYS
        ? `${dayLabelShort(snapshot.date)} · 2 дня`
        : dayLabelShort(snapshot.date);
  const filterTag = filter === FILTERS.STUDY ? " · Учёба" : filter === FILTERS.WORK ? " · Работа" : "";

  const title = header.addText(titleText + filterTag);
  title.font = Font.boldSystemFont(14);
  title.textColor = palette.text;
  title.lineLimit = 1;

  header.addSpacer();

  if (snapshot.message) {
    const err = header.addText(`● ${snapshot.message}`);
    err.font = Font.systemFont(10);
    err.textColor = palette.warn;
    err.lineLimit = 1;
  } else if (snapshot.updatedAt) {
    const upd = header.addText(`● ${formatEpochHHMM(snapshot.updatedAt)}`);
    upd.font = Font.systemFont(10);
    upd.textColor = snapshot.sonlineOk ? palette.ok : palette.faint;
  }
}

function renderLargeToday(widget, snapshot, nowParts, palette, showClient) {
  const events = snapshot.events || [];
  const hero = events.find((e) => isUpcoming(e, nowParts));

  if (hero) {
    const card = widget.addStack();
    card.layoutVertically();
    card.setPadding(9, 10, 9, 10);
    card.cornerRadius = 10;
    card.backgroundColor = hero.kind === KIND_STUDY ? palette.studyCard : palette.workCard;

    const top = card.addStack();
    top.layoutHorizontally();
    const cat = top.addText(categoryLabel(hero, snapshot.date));
    cat.font = Font.boldSystemFont(10);
    cat.textColor = hero.kind === KIND_STUDY ? palette.study : palette.work;
    top.addSpacer();
    const cd = top.addText(countdown(hero, nowParts));
    cd.font = Font.semiboldSystemFont(11);
    cd.textColor = isOngoing(hero, nowParts) ? palette.ok : palette.muted;

    card.addSpacer(3);
    const title = card.addText(displayTitle(hero));
    title.font = Font.boldSystemFont(14);
    title.textColor = palette.text;
    title.lineLimit = 1;

    const bot = card.addStack();
    bot.layoutHorizontally();
    const tm = bot.addText(timeRange(hero));
    tm.font = Font.mediumMonospacedSystemFont(11);
    tm.textColor = palette.text;
    bot.addSpacer();
    const info = [rightLabel(hero, showClient), metaLine(hero, showClient, false)].filter(Boolean).join(" · ");
    if (info) {
      const inf = bot.addText(info);
      inf.font = Font.systemFont(11);
      inf.textColor = palette.muted;
      inf.lineLimit = 1;
    }

    const prog = eventProgress(hero, nowParts);
    if (prog !== null) {
      card.addSpacer(5);
      addProgressBar(card, prog, accentFor(hero, palette), palette.freeBar, 240, 4);
    }
    widget.addSpacer(8);
  }

  const maxSlots = hero ? 5 : 7;
  const visible = pickVisibleWithRecentPast(events, nowParts, maxSlots, hero ? hero.id : null);

  if (!hero && visible.length === 0) {
    widget.addSpacer();
    const empty = widget.addText("На сегодня событий нет");
    empty.font = Font.semiboldSystemFont(14);
    empty.textColor = palette.muted;
    widget.addSpacer();
    return;
  }

  const list = widget.addStack();
  list.layoutVertically();
  list.spacing = 6;
  for (const ev of visible) {
    addEventRow(list, ev, nowParts, palette, showClient);
  }

  const visibleIds = new Set(visible.map((e) => e.id));
  const hiddenCount = events.filter(
    (e) => (!hero || e.id !== hero.id) && isUpcoming(e, nowParts) && !visibleIds.has(e.id)
  ).length;
  if (hiddenCount > 0) {
    widget.addSpacer(6);
    const more = widget.addText(`Ещё ${hiddenCount} →`);
    more.font = Font.systemFont(11);
    more.textColor = palette.faint;
  }
  widget.addSpacer();
}

function renderLargeTwoDays(widget, snapshot, nowParts, palette, showClient) {
  const todayList = snapshot.events || [];
  const tmrList = snapshot.tomorrow || [];
  const tmrIso = addDays(snapshot.date, 1);

  const todayAll = pickVisibleWithRecentPast(todayList, nowParts, 7);
  const tmrCap = Math.max(2, 7 - Math.min(4, todayAll.length));
  const todayCap = Math.max(1, 7 - Math.min(tmrCap, tmrList.length));

  const todaySlice = todayAll.slice(0, todayCap);
  const todaySliceIds = new Set(todaySlice.map((e) => e.id));
  const todayHidden = todayList.filter((e) => isUpcoming(e, nowParts) && !todaySliceIds.has(e.id)).length;

  const tmrSlice = tmrList.slice(0, tmrCap);
  const tmrHidden = Math.max(0, tmrList.length - tmrSlice.length);

  const sections = [
    { label: "Сегодня", items: todaySlice, hidden: todayHidden },
    { label: `Завтра · ${dayLabelShort(tmrIso)}`, items: tmrSlice, hidden: tmrHidden },
  ];

  for (let idx = 0; idx < sections.length; idx++) {
    const sec = sections[idx];
    const hdr = widget.addText(sec.label.toUpperCase());
    hdr.font = Font.boldSystemFont(10);
    hdr.textColor = palette.faint;
    widget.addSpacer(4);

    if (sec.items.length === 0) {
      const none = widget.addText("Свободно");
      none.font = Font.systemFont(12);
      none.textColor = palette.muted;
    } else {
      const box = widget.addStack();
      box.layoutVertically();
      box.spacing = 5;
      for (const ev of sec.items) {
        addEventRow(box, ev, nowParts, palette, showClient, { compact: true });
      }
      if (sec.hidden > 0) {
        const more = widget.addText(`Ещё ${sec.hidden} →`);
        more.font = Font.systemFont(10);
        more.textColor = palette.faint;
      }
    }
    if (idx === 0) widget.addSpacer(8);
  }
  widget.addSpacer();
}

function renderLargeWeek(widget, snapshot, palette) {
  const week = snapshot.week || [];
  const list = widget.addStack();
  list.layoutVertically();
  list.spacing = 6;

  for (let i = 0; i < week.length; i++) {
    const day = week[i];
    const dayEvents = day.events || [];
    const block = list.addStack();
    block.layoutVertically();
    block.spacing = 2;

    const top = block.addStack();
    top.layoutHorizontally();
    top.centerAlignContent();

    const dayName = i === 0 ? "Сегодня" : i === 1 ? "Завтра" : dayLabelShort(day.date);
    const dTxt = top.addText(dayName);
    dTxt.font = i === 0 ? Font.boldSystemFont(11) : Font.semiboldSystemFont(11);
    dTxt.textColor = i === 0 ? palette.study : palette.text;

    const span = daySpan(dayEvents);
    if (span) {
      top.addSpacer(6);
      const sTxt = top.addText(span);
      sTxt.font = Font.mediumMonospacedSystemFont(10);
      sTxt.textColor = palette.faint;
    }

    top.addSpacer();

    const cnt = top.addText(countsCompact(dayEvents));
    cnt.font = Font.systemFont(10);
    cnt.textColor = dayEvents.length > 0 ? palette.muted : palette.faint;

    addOccupancyBar(block, dayEvents, palette, 240, 4);
  }
  widget.addSpacer();
}

function renderAccessoryRectangular(widget, snapshot, nowParts) {
  const next = (snapshot.events || []).find((e) => isUpcoming(e, nowParts));
  if (!next) {
    const t = widget.addText("Расписание: свободно");
    t.font = Font.systemFont(12);
    return;
  }
  const top = widget.addText(`${hhmm(next.start)} · ${countdownShort(next, nowParts)}`);
  top.font = Font.boldSystemFont(11);
  const title = widget.addText(displayTitle(next));
  title.font = Font.semiboldSystemFont(12);
  title.lineLimit = 1;
  if (next.location || next.client) {
    const sub = widget.addText(next.location || next.client);
    sub.font = Font.systemFont(10);
    sub.lineLimit = 1;
  }
}

function buildWidget(snapshot, cfg, options = {}) {
  const family = options.family || (typeof config !== "undefined" && config.widgetFamily) || "large";
  const nowDate = options.nowDate || new Date();
  const scheduleTimezone = snapshot.timezone || "Europe/Bucharest";
  const nowParts = nowPartsInZone(scheduleTimezone, nowDate);
  const { mode, filter } = parseWidgetParam(options.widgetParameter, cfg.widgetMode, FILTERS.ALL);
  const filtered = filterSnapshot(snapshot, filter);
  const showClient = cfg.showClientsInWidget !== false;

  const widget = new ListWidget();
  const palette = makePalette();
  widget.backgroundColor = palette.bg;

  const refreshMin = Math.max(15, Number(cfg.refreshMinutes) || 30);
  widget.refreshAfterDate = new Date(nowDate.getTime() + refreshMin * 60 * 1000);

  if (family === "accessoryRectangular") {
    renderAccessoryRectangular(widget, filtered, nowParts);
  } else if (family === "small") {
    renderSmallWidget(widget, filtered, nowParts, palette, showClient);
  } else if (family === "medium") {
    renderMediumWidget(widget, filtered, nowParts, palette, showClient);
  } else {
    widget.setPadding(12, 14, 12, 14);
    renderLargeHeader(widget, filtered, mode, filter, palette);
    widget.addSpacer(8);
    if (mode === WIDGET_MODES.WEEK) {
      renderLargeWeek(widget, filtered, palette);
    } else if (mode === WIDGET_MODES.TWO_DAYS) {
      renderLargeTwoDays(widget, filtered, nowParts, palette, showClient);
    } else {
      renderLargeToday(widget, filtered, nowParts, palette, showClient);
    }
  }
  return widget;
}

// ---------------------------------------------------------------------------
// In-App Interactive UI (UITable + Alerts + DocumentPicker)
// ---------------------------------------------------------------------------

async function showMessageAlert(title, message) {
  const alert = new Alert();
  alert.title = title;
  alert.message = message;
  alert.addAction("ОК");
  await alert.presentAlert();
}

async function promptTextChoice(title, message, options) {
  const alert = new Alert();
  alert.title = title;
  if (message) alert.message = message;
  for (const opt of options) alert.addAction(opt.label);
  alert.addCancelAction("Отмена");
  const idx = await alert.presentSheet();
  return idx >= 0 ? options[idx].value : null;
}

async function promptFinalImport(storage) {
  const cfg = storage.loadConfig();
  const schedule = storage.loadStudySchedule();
  const today = nowPartsInZone(schedule.timezone).date;
  const defaults = defaultSemesterBounds(today);

  const alert = new Alert();
  alert.title = "Final University";
  alert.message = "Введите логин (например name.surname), пароль и даты семестра (ГГГГ-ММ-ДД). Пароль не сохраняется.";
  alert.addTextField("Логин (name.surname)", cfg.finalStudent || "");
  alert.addSecureTextField("Пароль", "");
  alert.addTextField("Начало (YYYY-MM-DD)", cfg.semesterStart || schedule.semesterStart || defaults.start);
  alert.addTextField("Конец (YYYY-MM-DD)", cfg.semesterEnd || schedule.semesterEnd || defaults.end);
  alert.addAction("Загрузить");
  alert.addCancelAction("Отмена");

  const idx = await alert.presentAlert();
  if (idx !== 0) return false;

  const student = alert.textFieldValue(0).trim();
  const password = alert.textFieldValue(1);
  const start = alert.textFieldValue(2).trim();
  const end = alert.textFieldValue(3).trim();

  if (!student || !password) {
    await showMessageAlert("Ошибка", "Укажите логин и пароль.");
    return false;
  }
  if (!parseDateParts(start) || !parseDateParts(end) || start > end) {
    await showMessageAlert("Ошибка", "Неверные даты семестра (формат YYYY-MM-DD, начало <= конец).");
    return false;
  }

  try {
    const finalData = await fetchFinalSchedule(student, password);
    const converted = toStudySchedule(finalData, start, end, schedule.timezone || "Europe/Bucharest");
    storage.saveStudySchedule(converted);
    cfg.finalStudent = student;
    cfg.semesterStart = start;
    cfg.semesterEnd = end;
    storage.saveConfig(cfg);
    await refreshSnapshot(storage);
    await showMessageAlert(
      "Готово",
      `Студент: ${finalData.student.name || student}\nЗагружено пар: ${converted.lessons.length}`
    );
    return true;
  } catch (err) {
    await showMessageAlert("Ошибка Final", err.message || String(err));
    return false;
  }
}

async function promptEditSemesterDates(storage) {
  const cfg = storage.loadConfig();
  const schedule = storage.loadStudySchedule();
  const today = nowPartsInZone(schedule.timezone).date;
  const defaults = defaultSemesterBounds(today);

  const alert = new Alert();
  alert.title = "Даты семестра";
  alert.message = "Формат YYYY-MM-DD";
  alert.addTextField("Начало", schedule.semesterStart || cfg.semesterStart || defaults.start);
  alert.addTextField("Конец", schedule.semesterEnd || cfg.semesterEnd || defaults.end);
  alert.addAction("Сохранить");
  alert.addCancelAction("Отмена");

  if ((await alert.presentAlert()) !== 0) return;
  const start = alert.textFieldValue(0).trim();
  const end = alert.textFieldValue(1).trim();
  if (!parseDateParts(start) || !parseDateParts(end) || start > end) {
    await showMessageAlert("Ошибка", "Некорректные даты.");
    return;
  }
  schedule.semesterStart = start;
  schedule.semesterEnd = end;
  schedule.parityAnchor = start;
  storage.saveStudySchedule(schedule);
  cfg.semesterStart = start;
  cfg.semesterEnd = end;
  storage.saveConfig(cfg);
  await refreshSnapshot(storage);
}

async function promptSonlineLogin(storage) {
  const cfg = storage.loadConfig();
  const alert = new Alert();
  alert.title = "Вход в Sonline Pro";
  alert.message = "Логин и пароль сохраняются в iOS Keychain для фонового обновления.";
  alert.addTextField("Логин / Email", cfg.userLogin || storage.getSecret(KEYCHAIN_KEYS.login) || "");
  alert.addSecureTextField("Пароль", "");
  alert.addAction("Войти");
  alert.addCancelAction("Отмена");

  if ((await alert.presentAlert()) !== 0) return;
  const login = alert.textFieldValue(0).trim();
  const password = alert.textFieldValue(1);
  if (!login || !password) {
    await showMessageAlert("Ошибка", "Укажите логин и пароль.");
    return;
  }
  try {
    const user = await sonlineLogin(login, password);
    storage.setSecret(KEYCHAIN_KEYS.token, user.token);
    storage.setSecret(KEYCHAIN_KEYS.login, login);
    storage.setSecret(KEYCHAIN_KEYS.password, password);
    const places = await sonlinePlaces(user.token);

    cfg.sonlineEnabled = true;
    cfg.userName = user.name;
    cfg.userLogin = user.login;
    cfg.userId = user.id;
    cfg.staffId = user.staffId;
    cfg.places = places;
    cfg.maps = null;
    if (places.length > 0) {
      cfg.placeId = places[0].id;
      cfg.placeTitle = places[0].title;
    } else {
      cfg.placeId = 0;
      cfg.placeTitle = "";
    }
    storage.saveConfig(cfg);
    await refreshSnapshot(storage);
    await showMessageAlert("Вход выполнен", `Мастер: ${user.name}\nСалон: ${cfg.placeTitle || "не выбран"}`);
  } catch (err) {
    await showMessageAlert("Ошибка Sonline", err.message || String(err));
  }
}

async function presentSettingsMenu(storage) {
  let stay = true;
  while (stay) {
    const cfg = storage.loadConfig();
    const schedule = storage.loadStudySchedule();
    const table = new UITable();
    table.showSeparators = true;

    const addSection = (title) => {
      const r = new UITableRow();
      r.isHeader = true;
      r.addText(title);
      table.addRow(r);
    };

    const addActionRow = (title, subtitle, onSelect) => {
      const r = new UITableRow();
      r.dismissOnSelect = true;
      const cell = r.addText(title, subtitle || "");
      cell.subtitleColor = Color.gray();
      r.onSelect = onSelect;
      table.addRow(r);
    };

    let nextAction = async () => {
      stay = false;
    };

    addActionRow("← Назад к расписанию", "", () => {
      nextAction = async () => {
        stay = false;
      };
    });

    addSection("Виджет");
    const modeTitle = cfg.widgetMode === WIDGET_MODES.WEEK ? "Неделя" : cfg.widgetMode === WIDGET_MODES.TWO_DAYS ? "2 дня" : "Сегодня";
    addActionRow("Режим по умолчанию", modeTitle, () => {
      nextAction = async () => {
        const picked = await promptTextChoice("Режим виджета", null, [
          { label: "Сегодня", value: WIDGET_MODES.TODAY },
          { label: "2 дня", value: WIDGET_MODES.TWO_DAYS },
          { label: "Неделя", value: WIDGET_MODES.WEEK },
        ]);
        if (picked) {
          cfg.widgetMode = picked;
          storage.saveConfig(cfg);
        }
      };
    });

    addActionRow("Интервал обновления", `${cfg.refreshMinutes || 30} мин`, () => {
      nextAction = async () => {
        const picked = await promptTextChoice("Интервал обновления", "iOS обновляет виджет ориентировочно не чаще этого интервала.", [
          { label: "15 минут", value: 15 },
          { label: "30 минут", value: 30 },
          { label: "60 минут", value: 60 },
          { label: "120 минут", value: 120 },
        ]);
        if (picked) {
          cfg.refreshMinutes = picked;
          storage.saveConfig(cfg);
        }
      };
    });

    addActionRow("Показывать имена клиентов в виджете", cfg.showClientsInWidget ? "Включено" : "Выключено", () => {
      nextAction = async () => {
        cfg.showClientsInWidget = !cfg.showClientsInWidget;
        storage.saveConfig(cfg);
      };
    });

    addSection("Final University");
    addActionRow(
      "🎓 Загрузить расписание из Final SIS",
      cfg.finalStudent ? `Логин: ${cfg.finalStudent} · пар: ${(schedule.lessons || []).length}` : `Пар в шаблоне: ${(schedule.lessons || []).length}`,
      () => {
        nextAction = async () => {
          await promptFinalImport(storage);
        };
      }
    );
    addActionRow(
      "📆 Даты семестра",
      `${schedule.semesterStart || "—"} → ${schedule.semesterEnd || "—"}`,
      () => {
        nextAction = async () => {
          await promptEditSemesterDates(storage);
        };
      }
    );

    addSection("Sonline Pro (опционально)");
    const loggedIn = Boolean(storage.getSecret(KEYCHAIN_KEYS.token));
    addActionRow(
      "Интеграция Sonline",
      cfg.sonlineEnabled ? "Включена" : "Отключена (только учёба)",
      () => {
        nextAction = async () => {
          cfg.sonlineEnabled = !cfg.sonlineEnabled;
          storage.saveConfig(cfg);
          await refreshSnapshot(storage);
        };
      }
    );
    addActionRow(
      loggedIn ? `💼 Аккаунт: ${cfg.userName || cfg.userLogin}` : "💼 Войти в Sonline Pro",
      loggedIn ? `Салон: ${cfg.placeTitle || "не выбран"}` : "Нажмите для входа",
      () => {
        nextAction = async () => {
          await promptSonlineLogin(storage);
        };
      }
    );
    if (loggedIn && Array.isArray(cfg.places) && cfg.places.length > 0) {
      addActionRow("🏪 Сменить салон", cfg.placeTitle || "", () => {
        nextAction = async () => {
          const picked = await promptTextChoice(
            "Выберите салон",
            null,
            cfg.places.map((p) => ({ label: p.title, value: p }))
          );
          if (picked) {
            cfg.placeId = picked.id;
            cfg.placeTitle = picked.title;
            cfg.maps = null;
            storage.saveConfig(cfg);
            await refreshSnapshot(storage);
          }
        };
      });
    }
    if (loggedIn) {
      addActionRow("🚪 Выйти из Sonline", "Удалить токен и пароль из Keychain", () => {
        nextAction = async () => {
          storage.clearSecrets();
          cfg.sonlineEnabled = false;
          cfg.userName = "";
          cfg.userLogin = "";
          cfg.userId = 0;
          cfg.staffId = 0;
          cfg.placeId = 0;
          cfg.placeTitle = "";
          cfg.places = [];
          cfg.maps = null;
          storage.saveConfig(cfg);
          await refreshSnapshot(storage);
        };
      });
    }

    addSection("Учебный JSON");
    addActionRow("📥 Импортировать JSON из Файлов", "Заменить study_schedule.json", () => {
      nextAction = async () => {
        try {
          const paths = await DocumentPicker.open(["public.json", "public.plain-text"]);
          if (!paths || paths.length === 0) return;
          const raw = FileManager.local().readString(paths[0]);
          const parsed = JSON.parse(raw);
          if (!Array.isArray(parsed.lessons)) throw new Error("В JSON нет массива lessons");
          storage.saveStudySchedule(parsed);
          await refreshSnapshot(storage);
          await showMessageAlert("Импорт", `Загружено пар: ${parsed.lessons.length}`);
        } catch (err) {
          await showMessageAlert("Ошибка импорта", err.message || String(err));
        }
      };
    });
    addActionRow("📤 Экспортировать JSON", "Сохранить через Файлы", () => {
      nextAction = async () => {
        await DocumentPicker.export(storage.studyPath);
      };
    });
    addActionRow("📋 Скопировать JSON в буфер", "Удобно для редактирования", () => {
      nextAction = async () => {
        Pasteboard.copyString(JSON.stringify(storage.loadStudySchedule(), null, 2));
        await showMessageAlert("Скопировано", "study_schedule.json скопирован в буфер обмена.");
      };
    });
    addActionRow("♻️ Сбросить на пример", "Вернуть тестовое расписание", () => {
      nextAction = async () => {
        storage.resetStudySchedule();
        await refreshSnapshot(storage);
        await showMessageAlert("Сброшено", "Восстановлен пример расписания.");
      };
    });

    await table.present(false);
    await nextAction();
  }
}

async function presentMainApp(storage) {
  let running = true;
  let snapshot = await refreshSnapshot(storage);

  while (running) {
    const cfg = storage.loadConfig();
    const filtered = filterSnapshot(snapshot, cfg.filter);
    const nowParts = nowPartsInZone(snapshot.timezone);
    const table = new UITable();
    table.showSeparators = true;

    let nextAction = async () => {
      running = false;
    };

    const modeLabel = cfg.widgetMode === WIDGET_MODES.WEEK ? "Неделя" : cfg.widgetMode === WIDGET_MODES.TWO_DAYS ? "2 дня" : "Сегодня";
    const filterLabel = cfg.filter === FILTERS.STUDY ? "Учёба" : cfg.filter === FILTERS.WORK ? "Работа" : "Все";
    const statusText = snapshot.message
      ? snapshot.message
      : `Обновлено: ${formatEpochHHMM(snapshot.updatedAt) || "—"}`;

    const hdrRow = new UITableRow();
    hdrRow.isHeader = true;
    hdrRow.addText(`${dayLabelFull(snapshot.date)}`, statusText);
    table.addRow(hdrRow);

    const addButton = (title, subtitle, handler) => {
      const r = new UITableRow();
      r.dismissOnSelect = true;
      const cell = r.addText(title, subtitle || "");
      cell.subtitleColor = Color.gray();
      r.onSelect = handler;
      table.addRow(r);
    };

    addButton("🔄 Обновить", "Подтянуть Sonline и пересобрать расписание", () => {
      nextAction = async () => {
        snapshot = await refreshSnapshot(storage);
      };
    });
    addButton(`📅 Режим: ${modeLabel}`, "Нажмите, чтобы переключить (Сегодня / 2 дня / Неделя)", () => {
      nextAction = async () => {
        const picked = await promptTextChoice("Режим", null, [
          { label: "Сегодня", value: WIDGET_MODES.TODAY },
          { label: "2 дня", value: WIDGET_MODES.TWO_DAYS },
          { label: "Неделя", value: WIDGET_MODES.WEEK },
        ]);
        if (picked) {
          cfg.widgetMode = picked;
          storage.saveConfig(cfg);
        }
      };
    });
    addButton(`🔎 Фильтр: ${filterLabel}`, "Все / Только учёба / Только работа", () => {
      nextAction = async () => {
        const picked = await promptTextChoice("Фильтр", null, [
          { label: "Все", value: FILTERS.ALL },
          { label: "Только учёба", value: FILTERS.STUDY },
          { label: "Только работа", value: FILTERS.WORK },
        ]);
        if (picked) {
          cfg.filter = picked;
          storage.saveConfig(cfg);
        }
      };
    });
    addButton("👁 Предпросмотр виджета", "Small / Medium / Large", () => {
      nextAction = async () => {
        const fam = await promptTextChoice("Размер виджета", null, [
          { label: "Маленький (Small)", value: "small" },
          { label: "Средний (Medium)", value: "medium" },
          { label: "Большой (Large)", value: "large" },
        ]);
        if (fam) {
          const w = buildWidget(snapshot, cfg, { family: fam });
          if (fam === "small") await w.presentSmall();
          else if (fam === "medium") await w.presentMedium();
          else await w.presentLarge();
        }
      };
    });
    addButton("⚙️ Настройки", "Final SIS, Sonline Pro, JSON, виджет", () => {
      nextAction = async () => {
        await presentSettingsMenu(storage);
        snapshot = snapshotForTodayFromCache(storage.loadStudySchedule(), storage.loadSnapshot());
      };
    });

    const daysToShow =
      cfg.widgetMode === WIDGET_MODES.WEEK
        ? filtered.week
        : cfg.widgetMode === WIDGET_MODES.TWO_DAYS
          ? filtered.week.slice(0, 2)
          : filtered.week.slice(0, 1);

    for (let i = 0; i < daysToShow.length; i++) {
      const day = daysToShow[i];
      const dHdr = new UITableRow();
      dHdr.isHeader = true;
      const prefix = day.date === snapshot.date ? "Сегодня · " : day.date === addDays(snapshot.date, 1) ? "Завтра · " : "";
      dHdr.addText(`${prefix}${dayLabelShort(day.date)} (${countsLabel(day.events)})`);
      table.addRow(dHdr);

      if (!day.events || day.events.length === 0) {
        const emptyRow = new UITableRow();
        const c = emptyRow.addText("Событий нет");
        c.titleColor = Color.gray();
        table.addRow(emptyRow);
      } else {
        for (const ev of day.events) {
          const evRow = new UITableRow();
          evRow.dismissOnSelect = true;
          const kindEmoji = ev.kind === KIND_STUDY ? "🎓" : isCanceled(ev) ? "🚫" : "💼";
          const sub = [
            timeRange(ev),
            countdown(ev, nowParts),
            ev.location,
            ev.client,
            ev.price ? `${ev.price}` : null,
            ev.subtitle,
          ]
            .filter(Boolean)
            .join(" · ");
          const cell = evRow.addText(`${kindEmoji} ${displayTitle(ev)}`, sub);
          if (!isUpcoming(ev, nowParts) || isCanceled(ev)) {
            cell.titleColor = Color.gray();
          }
          cell.subtitleColor = Color.gray();
          evRow.onSelect = () => {
            nextAction = async () => {
              const details = [
                `Время: ${timeRange(ev)} (${countdown(ev, nowParts)})`,
                ev.kind === KIND_STUDY ? `Код: ${courseCode(ev) || "—"}` : null,
                ev.location ? `${ev.kind === KIND_STUDY ? "Аудитория" : "Сотрудник"}: ${ev.location}` : null,
                ev.client ? `Клиент: ${ev.client}` : null,
                ev.price ? `Цена: ${ev.price}` : null,
                ev.statusText ? `Статус: ${ev.statusText}` : null,
                ev.subtitle ? `Детали: ${ev.subtitle}` : null,
              ]
                .filter(Boolean)
                .join("\n");
              await showMessageAlert(displayTitle(ev), details);
            };
          };
          table.addRow(evRow);
        }
      }
    }

    await table.present(false);
    await nextAction();
  }
}

async function main() {
  const storage = createStorage();
  const cfg = storage.loadConfig();

  if (config.runsInWidget) {
    const schedule = storage.loadStudySchedule();
    const cached = storage.loadSnapshot();
    const nowParts = nowPartsInZone(schedule.timezone);
    const staleMs = Math.max(15, Number(cfg.refreshMinutes) || 30) * 60 * 1000;
    const needsRefresh =
      !cached ||
      cached.date !== nowParts.date ||
      (cfg.sonlineEnabled && Date.now() - (cached.updatedAt || 0) >= staleMs);

    let snapshot;
    if (needsRefresh) {
      snapshot = await refreshSnapshot(storage);
    } else {
      snapshot = snapshotForTodayFromCache(schedule, cached);
    }

    const widget = buildWidget(snapshot, cfg, {
      family: config.widgetFamily,
      widgetParameter: args.widgetParameter,
    });
    Script.setWidget(widget);
    Script.complete();
    return;
  }

  await presentMainApp(storage);
  Script.complete();
}

if (typeof module !== "undefined" && module.exports) {
  module.exports = {
    WIDGET_MODES,
    FILTERS,
    KIND_STUDY,
    KIND_WORK,
    SAMPLE_STUDY_SCHEDULE,
    parseDateParts,
    addDays,
    weekdayIso,
    mondayOf,
    weekNumber,
    parseDateTime,
    nowPartsInZone,
    hhmm,
    timeRange,
    isCanceled,
    isUpcoming,
    isOngoing,
    eventProgress,
    pickVisibleWithRecentPast,
    buildTimelineSlots,
    splitStudyTitle,
    displayTitle,
    courseCode,
    metaLine,
    rightLabel,
    countdown,
    countdownShort,
    dayLabelShort,
    dayLabelFull,
    categoryLabel,
    countsLabel,
    countsCompact,
    daySpan,
    parseFinalSlots,
    parseFinalCourses,
    mergeFinalSlots,
    toStudySchedule,
    cleanServiceName,
    parseSonlineGlobalData,
    parseSonlineTimelineEvents,
    studyEventsForDate,
    buildSnapshot,
    snapshotForTodayFromCache,
    parseWidgetParam,
    filterSnapshot,
    buildWidget,
  };
} else {
  main();
}
