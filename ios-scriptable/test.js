const assert = require("assert");
const tt = require("./TimetableWidget.js");

let passed = 0;
function test(name, fn) {
  try {
    fn();
    passed += 1;
    console.log(`PASS: ${name}`);
  } catch (err) {
    console.error(`FAIL: ${name}`);
    console.error(err);
    process.exitCode = 1;
  }
}

// ---------------------------------------------------------------------------
// 1. FinalScheduleConverter parity (matches FinalScheduleConverterTest.kt)
// ---------------------------------------------------------------------------

function makeSlot(date, start, end, title, room = "CR120") {
  return {
    title,
    location: `MÜHENDİSLİK FAKÜLTESİ ${room}`,
    notes: "Teacher",
    start: tt.parseDateTime(`${date}T${start}`),
    end: tt.parseDateTime(`${date}T${end}`),
  };
}

test("merges consecutive 45-minute slots with five-minute gaps", () => {
  const d = "2026-11-30";
  const slots = [
    makeSlot(d, "08:30", "09:15", "ELEE426 Section: CR120 Teacher"),
    makeSlot(d, "09:20", "10:05", "ELEE426 Section: CR120 Teacher"),
    makeSlot(d, "10:10", "10:55", "ELEE426 Section: CR120 Teacher"),
    makeSlot(d, "11:00", "11:45", "PHYS122 Section:1 CR120 Teacher"),
    makeSlot(d, "11:50", "12:35", "PHYS122 Section:1 CR120 Teacher"),
  ];

  const blocks = tt.mergeFinalSlots(slots);
  assert.strictEqual(blocks.length, 2);
  assert.strictEqual(blocks[0].start.time, "08:30");
  assert.strictEqual(blocks[0].end.time, "10:55");
  assert.strictEqual(blocks[1].end.time, "12:35");

  const study = tt.toStudySchedule(
    {
      student: { no: "1", name: "Test", department: "Dept", className: "3" },
      slots,
      courses: { ELEE426: "EMBEDDED SYSTEMS", PHYS122: "PHYSICS-II" },
    },
    "2026-09-14",
    "2027-02-07"
  );

  assert.strictEqual(study.lessons.length, 2);
  assert.strictEqual(study.lessons[0].weekday, 1);
  assert.strictEqual(study.lessons[0].start, "08:30");
  assert.strictEqual(study.lessons[0].end, "10:55");
  assert.strictEqual(study.lessons[0].room, "CR120");
  assert.ok(study.lessons[0].title.includes("ELEE426"));
  assert.ok(study.lessons[0].title.includes("EMBEDDED SYSTEMS"));
});

test("does not merge different courses or a long gap", () => {
  const d = "2026-11-30";
  const slots = [
    makeSlot(d, "08:30", "09:15", "A Section: CR1 T", "CR1"),
    makeSlot(d, "09:20", "10:05", "B Section: CR1 T", "CR1"),
    makeSlot(d, "11:00", "11:45", "A Section: CR1 T", "CR1"),
  ];
  const blocks = tt.mergeFinalSlots(slots);
  assert.strictEqual(blocks.length, 3);
});

test("parses both space and T separators in Final slot timestamps", () => {
  const parsed = tt.parseFinalSlots([
    { start: "2026-11-30 08:30:00", end: "2026-11-30T09:15:00", title: "CENG101", loc: "A-201", notes: "Dr" },
  ]);
  assert.strictEqual(parsed.length, 1);
  assert.strictEqual(parsed[0].start.time, "08:30");
  assert.strictEqual(parsed[0].end.time, "09:15");
});

// ---------------------------------------------------------------------------
// 2. EventFormat parity (matches EventFormatTest.kt)
// ---------------------------------------------------------------------------

test("formats uppercase Final course titles while keeping code", () => {
  const r1 = tt.splitStudyTitle("ELEE426 EMBEDDED SYSTEMS");
  assert.strictEqual(r1.title, "Embedded Systems");
  assert.strictEqual(r1.code, "ELEE426");

  const r2 = tt.splitStudyTitle("PHYS122 PHYSICS-II");
  assert.strictEqual(r2.title, "Physics-II");
  assert.strictEqual(r2.code, "PHYS122");

  const r3 = tt.splitStudyTitle("Математический анализ");
  assert.strictEqual(r3.title, "Математический анализ");
  assert.strictEqual(r3.code, null);
});

test("formats countdown and progress for ongoing and upcoming events", () => {
  const event = {
    id: "1",
    kind: tt.KIND_STUDY,
    title: "ELEE426 EMBEDDED SYSTEMS",
    start: "2026-12-03T10:10",
    end: "2026-12-03T11:40",
    location: "CR120",
  };

  const before = tt.parseDateTime("2026-12-03T09:52");
  assert.strictEqual(tt.countdown(event, before), "через 18 мин");
  assert.strictEqual(tt.eventProgress(event, before), null);

  const during = tt.parseDateTime("2026-12-03T11:10");
  assert.strictEqual(tt.countdown(event, during), "идёт · ещё 30 мин");

  const mid = tt.parseDateTime("2026-12-03T10:55");
  const prog = tt.eventProgress(event, mid);
  assert.ok(prog >= 0.45 && prog <= 0.55);

  const after = tt.parseDateTime("2026-12-03T11:45");
  assert.strictEqual(tt.countdown(event, after), "прошло");
  assert.strictEqual(tt.eventProgress(event, after), null);
});

test("computes day span ignoring canceled events when active exist", () => {
  const events = [
    { id: "1", kind: tt.KIND_STUDY, title: "Math", start: "2026-12-03T08:30", end: "2026-12-03T10:00" },
    { id: "2", kind: tt.KIND_WORK, title: "Haircut", start: "2026-12-03T17:00", end: "2026-12-03T18:00" },
    { id: "3", kind: tt.KIND_WORK, title: "Late", start: "2026-12-03T19:00", end: "2026-12-03T20:00", statusCode: 25 },
  ];
  assert.strictEqual(tt.daySpan(events), "08:30 – 18:00");
  assert.strictEqual(tt.countsCompact(events), "1п · 1с");
});

test("prioritizes upcoming events and keeps at most one recent past when space allows", () => {
  const now = tt.parseDateTime("2026-12-03T11:00");
  const events = [
    { id: "p1", kind: tt.KIND_STUDY, title: "Early", start: "2026-12-03T08:30", end: "2026-12-03T09:30" },
    { id: "p2", kind: tt.KIND_STUDY, title: "Recent", start: "2026-12-03T09:40", end: "2026-12-03T10:50" },
    { id: "u1", kind: tt.KIND_STUDY, title: "Next", start: "2026-12-03T12:00", end: "2026-12-03T13:30" },
    { id: "u2", kind: tt.KIND_WORK, title: "Work", start: "2026-12-03T17:00", end: "2026-12-03T18:00" },
  ];

  assert.deepStrictEqual(
    tt.pickVisibleWithRecentPast(events, now, 4).map((e) => e.id),
    ["p2", "u1", "u2"]
  );
  assert.deepStrictEqual(
    tt.pickVisibleWithRecentPast(events, now, 2).map((e) => e.id),
    ["u1", "u2"]
  );
});

test("maps day events into 30 half-hour timeline bar slots", () => {
  const events = [
    { id: "1", kind: tt.KIND_STUDY, title: "Class", start: "2026-12-03T08:30", end: "2026-12-03T10:00" },
    { id: "2", kind: tt.KIND_WORK, title: "Shift", start: "2026-12-03T17:00", end: "2026-12-03T18:00" },
    { id: "3", kind: tt.KIND_WORK, title: "Canceled", start: "2026-12-03T20:00", end: "2026-12-03T21:00", statusCode: 25 },
  ];
  const slots = tt.buildTimelineSlots(events);
  assert.strictEqual(slots.length, 30);
  assert.strictEqual(slots[0], "FREE");
  assert.strictEqual(slots[1], "STUDY");
  assert.strictEqual(slots[3], "STUDY");
  assert.strictEqual(slots[4], "FREE");
  assert.strictEqual(slots[18], "WORK");
  assert.strictEqual(slots[19], "WORK");
  assert.strictEqual(slots[24], "FREE");
});

// ---------------------------------------------------------------------------
// 3. StudySchedule resolution (parity, holidays, exceptions, semester bounds)
// ---------------------------------------------------------------------------

test("resolves study events respecting parity, exceptions, and holidays", () => {
  // 2026-09-01 is Tuesday of week 1 (odd).
  // 2026-09-07 is Monday of week 2 (even).
  // 2026-09-14 is Monday of week 3 (odd).
  const week2Mon = tt.studyEventsForDate("2026-09-07", tt.SAMPLE_STUDY_SCHEDULE);
  assert.strictEqual(week2Mon.some((e) => e.title === "Программирование"), false);
  assert.strictEqual(week2Mon.some((e) => e.title === "Математический анализ"), true);

  const week3Mon = tt.studyEventsForDate("2026-09-14", tt.SAMPLE_STUDY_SCHEDULE);
  assert.strictEqual(week3Mon.some((e) => e.title === "Программирование"), true);

  const holidayEvents = tt.studyEventsForDate("2026-11-04", tt.SAMPLE_STUDY_SCHEDULE);
  assert.strictEqual(holidayEvents.length, 0);

  // Exception on 2026-12-05 (Saturday)
  const excDay = tt.studyEventsForDate("2026-12-05", tt.SAMPLE_STUDY_SCHEDULE);
  assert.strictEqual(excDay.some((e) => e.title === "Консультация по матанализу"), true);
});

// ---------------------------------------------------------------------------
// 4. Sonline response parser parity
// ---------------------------------------------------------------------------

test("parses Sonline global data and timeline filtering by staff_id", () => {
  const maps = tt.parseSonlineGlobalData({
    data: {
      employees: [
        { id: 100001, name: "Мастер" },
        { id: 999, name: "Другой" },
      ],
      services: [{ id: 20000001, name: "Стрижка мужская | Men's haircut (45 мин)" }],
      place: {
        orders_custom_statuses: [{ id: 10, name: "Подтверждена" }],
      },
    },
  });

  const events = tt.parseSonlineTimelineEvents(
    [
      {
        date: "2026-12-04",
        employees: [
          {
            id: 100001,
            orders: [
              {
                id: 100000001,
                services_order: {
                  date: "2026-12-04",
                  from_time: "17:00",
                  to_time: "18:00",
                  status: "10",
                  discount_price: "32.00",
                },
                info: [],
                client: { id: 42, name: "Иван", phone: "+00000" },
                services: [{ id: 20000001 }],
                comment: "Без окантовки",
                employees: [{ id: "100001" }],
              },
            ],
          },
          {
            id: 999,
            orders: [
              {
                id: 777,
                services_order: { date: "2026-12-04", from_time: "12:00", to_time: "13:00", status: "10" },
                client: { name: "Чужой клиент" },
                services: [{ id: 20000001 }],
                employees: [{ id: "999" }],
              },
            ],
          },
        ],
      },
    ],
    "2026-12-04",
    maps,
    100001,
    "Мастер"
  );

  assert.strictEqual(events.length, 1);
  assert.strictEqual(events[0].title, "Стрижка мужская");
  assert.strictEqual(events[0].client, "Иван");
  assert.strictEqual(events[0].price, "32");
  assert.strictEqual(events[0].statusText, "Подтверждена");
  assert.strictEqual(events[0].start, "2026-12-04T17:00");
  assert.strictEqual(events[0].end, "2026-12-04T18:00");
});

// ---------------------------------------------------------------------------
// 5. Widget Parameter parsing & Scriptable Widget rendering smoke test
// ---------------------------------------------------------------------------

test("parses widget parameters for mode and filter", () => {
  assert.deepStrictEqual(tt.parseWidgetParam("неделя", tt.WIDGET_MODES.TODAY), {
    mode: tt.WIDGET_MODES.WEEK,
    filter: tt.FILTERS.ALL,
  });
  assert.deepStrictEqual(tt.parseWidgetParam("2 дня учёба", tt.WIDGET_MODES.TODAY), {
    mode: tt.WIDGET_MODES.TWO_DAYS,
    filter: tt.FILTERS.STUDY,
  });
  assert.deepStrictEqual(tt.parseWidgetParam("", tt.WIDGET_MODES.WEEK), {
    mode: tt.WIDGET_MODES.WEEK,
    filter: tt.FILTERS.ALL,
  });
});

function installScriptableMocks() {
  class MockText {
    constructor(text) {
      this.text = text;
    }
  }
  class MockStack {
    constructor() {
      this.children = [];
    }
    layoutHorizontally() {}
    layoutVertically() {}
    centerAlignContent() {}
    setPadding() {}
    addSpacer() {}
    addStack() {
      const s = new MockStack();
      this.children.push(s);
      return s;
    }
    addText(txt) {
      const t = new MockText(txt);
      this.children.push(t);
      return t;
    }
  }
  global.Size = class Size {
    constructor(w, h) {
      this.width = w;
      this.height = h;
    }
  };
  global.Color = class Color {
    constructor(hex, alpha = 1) {
      this.hex = hex;
      this.alpha = alpha;
    }
    static dynamic(l, d) {
      return { light: l, dark: d };
    }
  };
  global.Font = {
    systemFont: (s) => ({ s }),
    semiboldSystemFont: (s) => ({ s }),
    boldSystemFont: (s) => ({ s }),
    mediumMonospacedSystemFont: (s) => ({ s }),
  };
  global.ListWidget = MockStack;
}

function collectTexts(node, out = []) {
  if (!node || !Array.isArray(node.children)) return out;
  for (const child of node.children) {
    if (typeof child.text === "string") out.push(child.text);
    else collectTexts(child, out);
  }
  return out;
}

test("renders small, medium, large (today/2days/week) and accessory widgets without errors", () => {
  installScriptableMocks();
  const nowDate = new Date("2026-12-04T09:00:00Z"); // 11:00 in Europe/Bucharest (UTC+2)
  const snapshot = tt.snapshotForTodayFromCache(tt.SAMPLE_STUDY_SCHEDULE, null, nowDate);
  const cfg = { widgetMode: tt.WIDGET_MODES.TODAY, refreshMinutes: 30, showClientsInWidget: true };

  const small = tt.buildWidget(snapshot, cfg, { family: "small", nowDate });
  assert.ok(collectTexts(small).some((t) => t.includes("Физика") || t.includes("Математический")));

  const medium = tt.buildWidget(snapshot, cfg, { family: "medium", nowDate });
  assert.ok(collectTexts(medium).some((t) => t === "ДАЛЕЕ" || t === "ЗАВТРА"));

  const largeToday = tt.buildWidget(snapshot, cfg, { family: "large", nowDate, widgetParameter: "день" });
  assert.ok(collectTexts(largeToday).length > 0);

  const largeTwo = tt.buildWidget(snapshot, cfg, { family: "large", nowDate, widgetParameter: "2 дня" });
  assert.ok(collectTexts(largeTwo).some((t) => t.includes("СЕГОДНЯ")));

  const largeWeek = tt.buildWidget(snapshot, cfg, { family: "large", nowDate, widgetParameter: "неделя" });
  assert.ok(collectTexts(largeWeek).some((t) => t === "Сегодня"));

  const lock = tt.buildWidget(snapshot, cfg, { family: "accessoryRectangular", nowDate });
  assert.ok(collectTexts(lock).length > 0);
});

console.log(`\nAll ${passed} tests completed.`);
