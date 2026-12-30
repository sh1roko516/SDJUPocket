function check(ok) {
  if (!ok) throw new TypeError("Invalid chaoxing record");
}
function record(value) {
  check(value !== null && typeof value === "object" && !Array.isArray(value));
}
function fields(value, keys) {
  record(value);
  check(Object.keys(value).length === keys.length && keys.every((key) => Object.prototype.hasOwnProperty.call(value, key)));
}
function integer(value, limit = 1e3) {
  check(typeof value === "number" && Number.isSafeInteger(value) && value >= 0 && value <= limit);
  return value;
}
function text(value, optional = false, limit = 256) {
  check(typeof value === "string" && (optional || value.length > 0) && value.length <= limit && value.trim() === value && !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value));
  return value;
}
function count(value) {
  fields(value, ["status", "count"]);
  const { status } = value;
  if (status === "ok") return { status, count: integer(value.count) };
  check((status === "changed" || status === "unavailable") && value.count === null);
  return { status, count: null };
}
function course(value) {
  fields(value, ["id", "name"]);
  return { id: text(value.id, false, 96), name: text(value.name) };
}
function assignment(value) {
  fields(value, ["title", "course", "courseId", "deadline", "approximateDeadline"]);
  check(typeof value.approximateDeadline === "boolean");
  return {
    title: text(value.title),
    course: text(value.course, true),
    courseId: value.courseId === null ? null : text(value.courseId, false, 96),
    deadline: integer(value.deadline, Number.MAX_SAFE_INTEGER),
    approximateDeadline: value.approximateDeadline
  };
}
function exam(value) {
  fields(value, ["title", "course", "time", "status"]);
  return {
    title: text(value.title),
    course: text(value.course, true),
    time: text(value.time, true),
    status: text(value.status, true)
  };
}
function request(value) {
  record(value);
  const { section, offset } = value;
  if (section === "assignments") {
    const keys = ["section", "offset"];
    const options = {};
    if ("order" in value) {
      check(value.order === "deadline" || value.order === "course");
      options.order = value.order;
      keys.push("order");
    }
    if ("filter" in value) {
      check(value.filter === "all" || value.filter === "urgent");
      options.filter = value.filter;
      keys.push("filter");
    }
    fields(value, keys);
    return { section, offset: integer(offset), ...options };
  }
  fields(value, ["section", "offset"]);
  if (section === "summary") {
    check(offset === 0);
    return { section, offset };
  }
  check(section === "courses" || section === "exams");
  return { section, offset: integer(offset) };
}
function reply(value, query) {
  record(value);
  const { section, offset } = request({ section: value.section, offset: value.offset });
  if (query) check(section === query.section && offset === query.offset);
  if (section === "summary") {
    fields(value, ["section", "offset", "fetchedAt", "courses", "assignments", "exams"]);
    return {
      section,
      offset,
      fetchedAt: integer(value.fetchedAt, Number.MAX_SAFE_INTEGER),
      courses: count(value.courses),
      assignments: count(value.assignments),
      exams: count(value.exams)
    };
  }
  fields(value, ["section", "offset", "status", "count", "items", "next"]);
  const total = count({ status: value.status, count: value.count });
  const { items } = value;
  check(Array.isArray(items) && items.length <= 20);
  const remaining = Math.max(0, (total.count ?? 0) - offset);
  check(remaining === 0 ? items.length === 0 : items.length > 0 && items.length <= remaining);
  const next = items.length < remaining ? offset + items.length : null;
  check(value.next === next);
  const page = { ...total, offset, next };
  switch (section) {
    case "courses":
      return { ...page, section, items: items.map(course) };
    case "assignments":
      return { ...page, section, items: items.map(assignment) };
    case "exams":
      return { ...page, section, items: items.map(exam) };
  }
}
function decodeSnapshot(query, raw) {
  const value = JSON.parse(raw);
  record(value);
  check(!("section" in value || "offset" in value));
  return reply({ section: query.section, offset: query.offset, ...value }, query);
}
var chaoxingRecords = {
  capability: "chaoxing.records.read@1",
  request,
  reply
};
var hidden = /[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u;
function isLabel(value, max, optional = false) {
  return typeof value === "string" && (optional || value.length > 0) && value.length <= max && value.trim() === value && !hidden.test(value);
}
function utf8Size(value) {
  let bytes = 0;
  for (const char of value) {
    const code = char.codePointAt(0);
    bytes += code < 128 ? 1 : code < 2048 ? 2 : code < 65536 ? 3 : 4;
  }
  return bytes;
}
var ServiceError = class extends Error {
  constructor(code) {
    super(code);
    this.code = code;
  }
};
function encode(value) {
  const text2 = JSON.stringify(value);
  if (typeof text2 !== "string") throw new ServiceError("invalid_value");
  return text2;
}
function isSource(value) {
  return typeof value === "string" && /^[0-9a-f]{64}$/.test(value);
}
function connect(settings, exchange, trial2) {
  async function send(request4) {
    if (trial2 && (request4.capability !== trial2.capability || request4.op !== "sources" && request4.op !== "call")) {
      throw new ServiceError("trial_denied");
    }
    const result = JSON.parse(exchange(encode(request4)));
    if (result && typeof result === "object" && "ok" in result) {
      if (result.ok === false && "error" in result && typeof result.error === "string") {
        throw new ServiceError(result.error);
      }
      if (result.ok === true && "value" in result && (typeof result.value === "string" || result.value === null)) {
        return result.value;
      }
    }
    throw new ServiceError("invalid_reply");
  }
  async function call(service, request4, source) {
    const query = service.request(request4);
    const message = { op: "call", capability: service.capability, payload: encode(query) };
    const text2 = await send(source === void 0 ? message : { ...message, source });
    if (text2 === null) throw new ServiceError("missing_reply");
    const result = service.reply(JSON.parse(text2), query);
    if (trial2) trial2.called = true;
    return result;
  }
  return {
    settings: Object.freeze(settings),
    storage: {
      get: (key) => send({ op: "get", key }),
      async set(key, value) {
        await send({ op: "set", key, value });
      },
      async remove(key) {
        await send({ op: "remove", key });
      }
    },
    events: {
      async emit(topic, value) {
        await send({ op: "emit", topic, value });
      },
      poll: (capability, topic) => send({ op: "poll", capability, topic })
    },
    session: {
      async query(session, operation, params) {
        const text2 = await send({ op: "query", session, operation, params: encode(params) });
        if (text2 === null) throw new ServiceError("missing_reply");
        return text2;
      },
      async propose(session, operation, params) {
        const ack = await send({ op: "propose", session, operation, params: encode(params) });
        if (ack !== null) throw new ServiceError("invalid_reply");
      }
    },
    chaoxing: {
      async read(request4) {
        const query = chaoxingRecords.request(request4);
        const text2 = await send({ op: "chaoxing", ...query, offset: String(query.offset) });
        return text2 === null ? null : decodeSnapshot(query, text2);
      }
    },
    call: (service, request4) => call(service, request4),
    async activation() {
      const kind = trial2 ? "trial" : await send({ op: "activation" });
      if (kind !== "none" && kind !== "button" && kind !== "submit" && kind !== "trial") {
        throw new ServiceError("invalid_reply");
      }
      return kind;
    },
    async sourceRevision(service) {
      const token = await send({ op: "sourceRevision", capability: service.capability });
      if (!isSource(token)) throw new ServiceError("invalid_reply");
      return token;
    },
    async sources(service) {
      const text2 = await send({ op: "sources", capability: service.capability });
      if (text2 === null) throw new ServiceError("missing_reply");
      let ids;
      try {
        ids = JSON.parse(text2);
      } catch {
        throw new ServiceError("invalid_reply");
      }
      if (!Array.isArray(ids) || ids.length > 3 || trial2 && ids.length !== 1 || !ids.every(isSource) || new Set(ids).size !== ids.length) throw new ServiceError("invalid_reply");
      return Object.freeze(ids);
    },
    async callSource(service, source, request4) {
      if (!isSource(source)) throw new ServiceError("invalid_source");
      return call(service, request4, source);
    }
  };
}
async function serve(service, request4, handler) {
  if (service.capability !== request4.capability) throw new ServiceError("unsupported_service");
  const query = service.request(JSON.parse(request4.payload));
  return encode(service.reply(await handler(query), query));
}
function definePlugin(plugin) {
  return async function invoke2(input, exchange) {
    const trial2 = input.kind === "trial" ? { capability: input.capability, called: false } : void 0;
    if (trial2 && (input.payload !== "" || typeof trial2.capability !== "string" || trial2.capability.indexOf("@") > 80 || !/^[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+@[1-9][0-9]{0,3}$/.test(trial2.capability))) {
      throw new ServiceError("invalid_trial");
    }
    const context = connect(input.settings, exchange, trial2);
    try {
      await plugin.activate?.(context);
      if (trial2) {
        if (!plugin.trial) throw new ServiceError("unsupported_service");
        const summary2 = await plugin.trial(context, trial2.capability);
        if (!trial2.called || !isLabel(summary2, 120)) throw new ServiceError("invalid_trial");
        return summary2;
      }
      if (input.kind === "run") return await plugin.run(context);
      if (input.kind !== "call" || !plugin.call) throw new ServiceError("unsupported_service");
      return await plugin.call(context, { capability: input.capability, payload: input.payload });
    } finally {
      await plugin.deactivate?.(context);
    }
  };
}
function check2(ok) {
  if (!ok) throw new TypeError("Invalid weekly schedule");
}
function fields2(value, keys) {
  check2(value !== null && typeof value === "object" && !Array.isArray(value) && Object.keys(value).length === keys.length && keys.every((key) => Object.prototype.hasOwnProperty.call(value, key)));
}
function integer2(value, max) {
  check2(typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= max);
  return value;
}
function request2(value) {
  fields2(value, ["week"]);
  return { week: integer2(value.week, 30) };
}
function course2(value) {
  fields2(value, ["id", "name", "teacher", "room", "day", "first", "last"]);
  const { id, name, teacher, room } = value;
  check2(isLabel(id, 48) && isLabel(name, 80) && isLabel(teacher, 48, true) && isLabel(room, 48, true));
  const first = integer2(value.first, 16);
  const last = integer2(value.last, 16);
  check2(first <= last);
  return { id, name, teacher, room, day: integer2(value.day, 7), first, last };
}
function reply2(value, query) {
  fields2(value, ["term", "start", "weeks", "week", "courses"]);
  const { term, start } = value;
  check2(isLabel(term, 48));
  check2(typeof start === "string" && /^\d{4}-\d{2}-\d{2}$/.test(start) && !start.startsWith("0000"));
  const monday = /* @__PURE__ */ new Date(start + "T00:00:00Z");
  check2(monday.getUTCDay() === 1 && monday.toISOString().slice(0, 10) === start);
  const weeks = integer2(value.weeks, 30);
  const week = integer2(value.week, weeks);
  if (query) check2(week === query.week);
  check2(Array.isArray(value.courses) && value.courses.length <= 20);
  const courses = Array.from(value.courses, course2);
  check2(new Set(courses.map((item) => item.id)).size === courses.length);
  const result = { term, start, weeks, week, courses };
  check2(utf8Size(JSON.stringify(result)) <= 4096);
  return result;
}
var scheduleSource = {
  capability: "schedule.source@1",
  request: request2,
  reply: reply2
};
var scheduleService = {
  capability: "schedule.service@1",
  request: request2,
  reply: reply2
};
function chronological(a, b) {
  return a.day - b.day || a.first - b.first || a.last - b.last;
}
function period({ day, first, last }) {
  const range = first === last ? String(first) : `${first}–${last}`;
  return `周${"一二三四五六日"[day - 1]} · 第 ${range} 节`;
}
function conflicts(courses) {
  const ids = /* @__PURE__ */ new Set();
  for (const a of courses) {
    if (courses.some((b) => a.id !== b.id && a.day === b.day && a.first <= b.last && b.first <= a.last)) {
      ids.add(a.id);
    }
  }
  return ids;
}
function summary({ term, week, courses }) {
  const heading = `${term} · 第 ${week} 周`;
  if (!courses.length) return heading + " · 本周无课";
  const clashes = conflicts(courses);
  const rows = courses.map((course3) => {
    const { id, name, room, teacher } = course3;
    return [period(course3), name, room, teacher, clashes.has(id) ? "时间冲突" : ""].filter(Boolean).join(" · ");
  });
  return [heading + ` · 共 ${courses.length} 次课`, ...rows].join("\n");
}
function trial(service) {
  return async (ctx, capability) => {
    if (capability !== service.capability) throw new ServiceError("unsupported_service");
    const { term, week, courses } = await ctx.call(service, { week: 1 });
    const heading = `${term} · 第 ${week} 周`;
    if (!courses.length) return heading + " · 本周无课";
    const first = [...courses].sort(chronological)[0];
    const text2 = `${heading}共 ${courses.length} 次课，首课为${period(first)} · ${first.name}`;
    return text2.length <= 120 ? text2 : text2.slice(0, 119).replace(/[\uD800-\uDBFF]$/, "").trimEnd() + "…";
  };
}
function check3(value) {
  if (!value) throw new TypeError("Invalid schedule workspace data");
}
function label(value, limit, optional = false) {
  check3(typeof value === "string" && (optional || value.length > 0) && value.length <= limit && value.trim() === value && !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value));
}
function fields3(value, names) {
  check3(value !== null && typeof value === "object" && !Array.isArray(value) && Object.keys(value).every((key) => names.includes(key)));
}
function integer3(value, max, min = 1) {
  check3(typeof value === "number" && Number.isInteger(value) && value >= min && value <= max);
}
function slot(value) {
  integer3(value.day, 7);
  integer3(value.first, 16);
  integer3(value.last, 16, value.first);
}
function checkRule(rule, stored) {
  const keys = ["kind", "weeks", "id", "target", "course"];
  if (stored) keys.push("enabled", "day", "first", "last", "targetRoom", "targetTeacher");
  fields3(rule, keys);
  const { kind, weeks, id, course: course3, target } = rule;
  check3(["add", "edit", "editAll", "hide", "hideAll"].includes(kind));
  const all = kind === "hideAll" || kind === "editAll";
  check3(Array.isArray(weeks) && (all ? weeks.length === 0 : weeks.length > 0) && weeks.length <= 30);
  for (const week of weeks) integer3(week, 30);
  check3(new Set(weeks).size === weeks.length);
  if (stored || id !== void 0) label(id, 32);
  if (kind === "add" || !stored && id !== void 0) check3(target === void 0);
  else label(target, stored ? 80 : 48);
  if (stored) {
    check3("enabled" in rule && typeof rule.enabled === "boolean");
    if (kind !== "add" && !all) {
      slot(rule);
      label(rule.targetRoom, 48, true);
      label(rule.targetTeacher, 48, true);
    } else {
      check3(rule.day === void 0 && rule.first === void 0 && rule.last === void 0);
      check3(rule.targetRoom === void 0 && rule.targetTeacher === void 0);
    }
  }
  if (kind === "hide" || kind === "hideAll") check3(course3 === void 0);
  else {
    check3(course3);
    fields3(course3, ["name", "teacher", "room", "day", "first", "last"]);
    label(course3.name, 80);
    label(course3.teacher, 48, true);
    label(course3.room, 48, true);
    slot(course3);
  }
}
function request3(value) {
  const query = value;
  const keys = ["op", "week"];
  if (query?.op === "week") {
    keys.push("refresh");
    check3(query.refresh === void 0 || typeof query.refresh === "boolean");
  } else if (query?.op === "save" || query?.op === "delete" || query?.op === "toggle") {
    keys.push("version", query.op === "save" ? "rule" : "id");
    label(query.version, 64);
    if (query.op === "save") checkRule(query.rule, false);
    else label(query.id, 32);
  } else check3(query?.op === "rules" || query?.op === "calendar");
  fields3(query, keys);
  integer3(query.week, 30);
  return query;
}
function checkRules(rules) {
  check3(Array.isArray(rules) && rules.length <= 12);
  for (const rule of rules) checkRule(rule, true);
  check3(new Set(rules.map((rule) => rule.id)).size === rules.length);
}
function reply3(value, query) {
  const data = value;
  const op = query?.op;
  if (data?.op === "error") {
    fields3(data, ["op", "message"]);
    label(data.message, 100);
  } else if (data?.op === "saved") {
    fields3(data, ["op"]);
    check3(!query || op === "save" || op === "toggle" || op === "delete");
  } else {
    check3(!query || data?.op === op);
    if (data?.op === "week") {
      fields3(data, ["op", "data", "version", "cache", "custom"]);
      const row = scheduleService.reply(data.data, query);
      label(data.version, 64);
      check3(typeof data.cache === "boolean");
      fields3(data.custom, row.courses.map((c) => c.id));
      for (const key of Object.values(data.custom)) label(key, 32);
    } else if (data?.op === "calendar") {
      fields3(data, ["op", "term", "start", "weeks", "counts"]);
      const { term, start, weeks, counts } = data;
      scheduleService.reply({ term, start, weeks, week: query?.week ?? 1, courses: [] });
      check3(Array.isArray(counts) && counts.length === weeks);
      for (const row of counts) {
        if (row === null) continue;
        check3(Array.isArray(row) && row.length === 7);
        for (const day of row) integer3(day, 20, 0);
        check3(row.reduce((x, y) => x + y, 0) <= 20);
      }
    } else {
      check3(data?.op === "rules");
      fields3(data, ["op", "version", "weeks", "rules"]);
      integer3(data.weeks, 30, query?.week);
      label(data.version, 64);
      checkRules(data.rules);
    }
  }
  return data;
}
var scheduleWorkspace = {
  capability: "schedule.workspace@1",
  request: request3,
  reply: reply3
};
var ScheduleError = class extends Error {
};
var CACHE_KEYS = 9;
var RULE_KEYS = 4;
function width(char) {
  const point = char.codePointAt(0);
  return point < 128 ? 1 : point < 2048 ? 2 : point < 65536 ? 3 : 4;
}
function fits(value, bytes = 4096) {
  for (const char of JSON.stringify(value)) {
    bytes -= width(char);
    if (bytes < 0) return false;
  }
  return true;
}
function chunks(value) {
  const parts = [];
  let part = "";
  let bytes = 1;
  for (const char of JSON.stringify(value)) {
    const size = width(char);
    if (bytes + size > 2048) {
      parts.push(part);
      part = "";
      bytes = 0;
    }
    part += char;
    bytes += size;
  }
  parts.push(part);
  parts[0] = parts.length + parts[0];
  return parts;
}
async function load(ctx, key, limit) {
  const first = await ctx.storage.get(key + 0);
  if (first === null) return null;
  const count2 = Number(first[0]);
  if (!Number.isInteger(count2) || count2 < 1 || count2 > limit) throw new TypeError("Invalid chunk count");
  let text2 = first.slice(1);
  for (let i = 1; i < count2; i++) {
    const part = await ctx.storage.get(key + i);
    if (part === null) throw new TypeError("Missing chunk");
    text2 += part;
  }
  const value = JSON.parse(text2);
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new TypeError("Invalid snapshot");
  return value;
}
async function store(ctx, key, parts) {
  for (const [i, part] of parts.entries()) await ctx.storage.set(key + i, part);
}
async function loadRules(ctx) {
  try {
    const data = await load(ctx, "rules", RULE_KEYS);
    if (data === null) return { revision: 0, terms: {} };
    if (!Number.isSafeInteger(data.revision) || data.revision < 0 || !data.terms || typeof data.terms !== "object" || Array.isArray(data.terms)) throw new TypeError();
    for (const key of Object.keys(data.terms)) {
      if (!/^\d{4}-\d\d-\d\d$/.test(key)) throw new TypeError();
      checkRules(data.terms[key]);
    }
    return data;
  } catch (error) {
    if (!(error instanceof SyntaxError || error instanceof TypeError)) throw error;
    throw new ScheduleError("本地规则无法读取，已保留原记录。请在插件设置中检查数据。");
  }
}
async function saveRules(ctx, book) {
  const parts = chunks(book);
  if (parts.length > RULE_KEYS) throw new ScheduleError("规则存储已满，请删除不再使用的规则。");
  await store(ctx, "rules", parts);
}
function pack(archive) {
  const { term, start, weeks } = archive.rows[0];
  const pool = [];
  const indices = /* @__PURE__ */ new Map();
  const rows = archive.rows.map(({ week, courses }) => [week, ...courses.map((item) => {
    const key = JSON.stringify(item);
    if (!indices.has(key)) {
      indices.set(key, pool.length);
      pool.push(item);
    }
    return indices.get(key);
  })]);
  return { source: archive.source, version: archive.version, term, start, weeks, pool, rows };
}
async function loadCache(ctx, source) {
  try {
    const data = await load(ctx, "cache", CACHE_KEYS);
    if (data?.source !== source) return;
    const { term, start, weeks, version, pool, rows } = data;
    if (typeof version !== "string" || !/^[a-z0-9-]{1,32}$/.test(version) || !Array.isArray(pool) || !Array.isArray(rows) || rows.length < 1 || rows.length > 30) return;
    const raw = [];
    for (const row of rows) {
      if (!Array.isArray(row) || row.length < 1 || row.length > 21) return;
      const [week, ...indices] = row;
      if (raw.some((item) => item.week === week)) return;
      const courses = indices.map((i) => Number.isInteger(i) ? pool[i] : null);
      raw.push(scheduleService.reply({ term, start, weeks, week, courses }));
    }
    return { source, version, rows: raw };
  } catch (error) {
    if (!(error instanceof TypeError || error instanceof SyntaxError)) throw error;
  }
}
async function cacheWeek(ctx, source, previous, row) {
  const prior = (previous?.rows ?? []).filter((item) => item.week !== row.week && item.term === row.term && item.start === row.start && item.weeks === row.weeks);
  const version = Date.now().toString(36) + "-" + Math.random().toString(36).slice(2, 12);
  const archive = { source, version, rows: [row, ...prior] };
  let parts = chunks(pack(archive));
  while (parts.length > CACHE_KEYS && archive.rows.length > 1) {
    archive.rows.pop();
    parts = chunks(pack(archive));
  }
  if (parts.length > CACHE_KEYS) throw new ScheduleError("本周课表超出可用缓存空间。");
  await store(ctx, "cache", parts);
  return archive;
}
function applyRules(raw, rules) {
  const courses = [];
  const custom = /* @__PURE__ */ Object.create(null);
  const active = rules.filter((rule) => rule.enabled && (!rule.weeks.length || rule.weeks.includes(raw.week)));
  for (const original of raw.courses) {
    const matches = active.filter((r) => r.target === original.name && (r.day === void 0 || r.day === original.day && r.first === original.first && r.last === original.last && r.targetTeacher === original.teacher && r.targetRoom === original.room));
    if (matches.some((r) => r.kind === "hide" || r.kind === "hideAll")) continue;
    const change = (matches.find((r) => r.kind === "edit") ?? matches.find((r) => r.kind === "editAll"))?.course;
    courses.push(change ? { ...original, name: change.name, room: change.room, teacher: change.teacher } : original);
  }
  const reserved = new Set(raw.courses.map((c) => c.id));
  for (const rule of active) {
    if (rule.kind !== "add" || !rule.course) continue;
    let id = "custom:" + rule.id;
    while (reserved.has(id)) id += "_";
    reserved.add(id);
    custom[id] = rule.id;
    courses.push({ ...rule.course, id });
  }
  return { data: { ...raw, courses: courses.sort(chronological) }, custom };
}
function matchingScope(entry, other) {
  return entry.kind !== "add" && entry.kind === other.kind && entry.target === other.target && entry.day === other.day && entry.first === other.first && entry.last === other.last && entry.targetTeacher === other.targetTeacher && entry.targetRoom === other.targetRoom && entry.weeks.join() === other.weeks.join();
}
function materialize(raw, rules, draft, nextId) {
  const { kind, course: course3 } = draft;
  const weeks = [...draft.weeks].sort((a, b) => a - b);
  if (weeks.some((n) => n > raw.weeks)) throw new ScheduleError("所选周次超出当前学期，请调整后重试。");
  const old = rules.find((rule2) => rule2.id === draft.id);
  if (draft.id && old?.kind !== kind) throw new ScheduleError("这条规则已变化，请重新打开规则列表。");
  const base = { id: old?.id ?? nextId, enabled: old?.enabled ?? true, weeks, kind };
  if (kind === "add") return { ...base, course: course3 };
  const original = raw.courses.find((c) => c.id === draft.target);
  if (!old && !original) throw new ScheduleError("课程已变化，请重新打开课程详情。");
  const target = old?.target ?? original?.name;
  const slot2 = kind === "hideAll" || kind === "editAll" ? {} : {
    targetRoom: old?.targetRoom ?? original?.room,
    targetTeacher: old?.targetTeacher ?? original?.teacher,
    day: old?.day ?? original?.day,
    first: old?.first ?? original?.first,
    last: old?.last ?? original?.last
  };
  const rule = { ...base, ...slot2, target, ...course3 && { course: course3 } };
  const prior = rules.find((item) => matchingScope(item, rule));
  if (!old && prior) rule.id = prior.id;
  return rule;
}
function editRules(book, raw, action) {
  const terms = { ...book.terms };
  let rules = terms[raw.start] ?? [];
  const revision = book.revision + 1;
  if (action.op === "save") {
    const rule = materialize(raw, rules, action.rule, "r" + revision.toString(36));
    rules = [rule, ...rules.filter((item) => item.id !== rule.id)];
  } else {
    const current = rules.find((item) => item.id === action.id);
    if (!current) throw new ScheduleError("未找到该规则，请重新打开规则列表。");
    rules = action.op === "toggle" ? rules.map((item) => item === current ? { ...current, enabled: !current.enabled } : item) : rules.filter((item) => item !== current);
  }
  if (rules.length > 12 || !fits(rules, 3900)) throw new ScheduleError("本学期规则已满，请删除部分规则或缩短课程信息。");
  checkRules(rules);
  if (rules.length) terms[raw.start] = rules;
  else delete terms[raw.start];
  return { revision, terms };
}
function combine(replies) {
  const [term] = replies;
  if (!term) throw new ServiceError("missing_reply");
  const unique = /* @__PURE__ */ new Map();
  for (const reply4 of replies) {
    if (reply4.start !== term.start || reply4.weeks !== term.weeks || reply4.term !== term.term) {
      throw new TypeError("Inconsistent academic terms");
    }
    for (const course3 of reply4.courses) {
      const { name, teacher, room, day, first, last } = course3;
      const key = JSON.stringify([day, first, last, name, teacher, room]);
      if (!unique.has(key)) unique.set(key, course3);
    }
  }
  const rows = [...unique.values()];
  const reserved = new Set(rows.map((row) => row.id));
  const used = /* @__PURE__ */ new Set();
  let serial = 0;
  const courses = rows.map((course3) => {
    if (!used.has(course3.id)) {
      used.add(course3.id);
      return course3;
    }
    let id;
    do {
      id = "merged_" + ++serial;
    } while (reserved.has(id));
    return { ...course3, id };
  });
  return { ...term, courses: courses.sort(chronological) };
}
async function read(ctx, query) {
  if (ctx.settings.merge === "false") return combine([await ctx.call(scheduleSource, query)]);
  const replies = [];
  for (const source of await ctx.sources(scheduleSource)) {
    replies.push(await ctx.callSource(scheduleSource, source, query));
  }
  return combine(replies);
}
async function workspace(ctx, query, activation) {
  const { week } = query;
  const mutation = "version" in query;
  if (mutation) {
    const form = query.op === "save" && (query.rule.id || !query.rule.kind.startsWith("hide"));
    if (activation !== (form ? "submit" : "button")) throw new ScheduleError("请在「来源」中开启「允许本地编辑」，再通过课程详情或规则页面确认修改。");
  }
  if (activation === "trial") {
    if (query.op !== "week") throw new ScheduleError("试读仅支持读取原始周课表。");
    const data = await read(ctx, { week });
    return { op: "week", data, version: "trial", cache: false, custom: {} };
  }
  const source = await ctx.sourceRevision(scheduleSource);
  const book = await loadRules(ctx);
  let archive = await loadCache(ctx, source);
  let row = archive?.rows.find((item) => item.week === week);
  const stale = "课表或规则已变化，请重新打开后再修改。";
  const cache = !!row && !(query.op === "week" && query.refresh);
  if (!archive || !row || !cache) {
    if (mutation) throw new ScheduleError(stale);
    row = scheduleService.reply(await read(ctx, { week }), { week });
    archive = await cacheWeek(ctx, source, archive, row);
  }
  const { term, start, weeks } = row;
  const version = archive.version + "." + book.revision;
  const rules = book.terms[start] ?? [];
  if (mutation) {
    if (query.version !== version) throw new ScheduleError(stale);
    const updated = editRules(book, row, query);
    for (const item of archive.rows) {
      const result2 = applyRules(item, updated.terms[start] ?? []);
      if (result2.data.courses.length > 20 || !fits({ op: "week", version, cache: false, ...result2 })) {
        const before = applyRules(item, rules);
        if (before.data.courses.length > 20 || !fits({ op: "week", version, cache: false, ...before })) {
          if (query.op === "delete" || query.op === "toggle" && rules.some((r) => r.id === query.id && r.enabled)) continue;
        }
        throw new ScheduleError("修改后第 " + item.week + " 周将超出课表容量，请减少课次或缩短课程信息。");
      }
    }
    await saveRules(ctx, updated);
    return { op: "saved" };
  }
  if (query.op === "rules") return { op: "rules", version, weeks, rules };
  if (query.op === "calendar") {
    const counts = Array(weeks).fill(null);
    for (const item of archive.rows) {
      const { courses } = applyRules(item, rules).data;
      if (courses.length > 20) continue;
      const days = Array(7).fill(0);
      for (const course3 of courses) days[course3.day - 1]++;
      counts[item.week - 1] = days;
    }
    return { op: "calendar", term, start, weeks, counts };
  }
  const result = applyRules(row, rules);
  if (result.data.courses.length > 20) throw new ScheduleError("本周超过 20 次课，请减少课程来源或调整规则。");
  return { op: "week", version, cache, ...result };
}
async function weekly(ctx, query) {
  const activation = await ctx.activation();
  if (activation === "trial") return read(ctx, query);
  const result = await workspace(ctx, { op: "week", week: query.week }, activation);
  if (result.op !== "week") throw new TypeError("Invalid weekly reply");
  return result.data;
}
var invoke = definePlugin({
  trial: trial(scheduleSource),
  async run(ctx) {
    try {
      return summary(scheduleService.reply(await weekly(ctx, { week: 1 })));
    } catch (error) {
      if (error instanceof ScheduleError) return error.message;
      if (error instanceof ServiceError) return "无法读取课程，请检查已选择的课程来源和授权。";
      if (error instanceof TypeError || error instanceof SyntaxError) {
        return "无法汇总课表，请逐一试读来源，核对学期、开学日期和总周数，或减少合并的来源。";
      }
      throw error;
    }
  },
  call(ctx, request4) {
    if (request4.capability === scheduleService.capability) {
      return serve(scheduleService, request4, (query) => weekly(ctx, query));
    }
    return serve(scheduleWorkspace, request4, async (query) => {
      try {
        const result = await workspace(ctx, query, await ctx.activation());
        if (!fits(result)) throw new ScheduleError("本周课表内容过长，请减少课程来源或缩短课程信息。");
        return result;
      } catch (error) {
        if (error instanceof ScheduleError) return { op: "error", message: error.message };
        if (error instanceof TypeError || error instanceof SyntaxError) {
          return { op: "error", message: "请检查所选来源的学期、课次和规则信息。" };
        }
        throw error;
      }
    });
  }
});
export {
  invoke
};
