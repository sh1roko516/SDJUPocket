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
function integer(value, limit2 = 1e3) {
  check(typeof value === "number" && Number.isSafeInteger(value) && value >= 0 && value <= limit2);
  return value;
}
function text(value, optional = false, limit2 = 256) {
  check(typeof value === "string" && (optional || value.length > 0) && value.length <= limit2 && value.trim() === value && !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value));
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
var overviewCapability = "local.overview@1";
function time(value) {
  return typeof value === "number" && Number.isSafeInteger(value) && value > 0 && value <= 253402300799999;
}
function fields2(value, allowed) {
  return !!value && typeof value === "object" && !Array.isArray(value) && Object.keys(value).every((key) => allowed.includes(key));
}
function readOverviewRequest(payload) {
  if (typeof payload !== "string" || payload.length > 64) throw new TypeError("Invalid overview request");
  const request4 = JSON.parse(payload);
  if (fields2(request4, ["now", "refresh"]) && time(request4.now) && typeof request4.refresh === "boolean" && JSON.stringify(request4) === payload) {
    return Object.freeze({ now: request4.now, refresh: request4.refresh });
  }
  throw new TypeError("Invalid overview request");
}
function encodeOverview(card) {
  const text2 = JSON.stringify(card);
  if (!text2 || utf8Size(text2) > 4096) throw new TypeError("Invalid overview size");
  const value = JSON.parse(text2);
  if (!fields2(value, ["title", "subtitle", "rows", "footer", "updatedAt"]) || !isLabel(value.title, 24) || !Array.isArray(value.rows) || value.rows.length > 5 || !value.rows.length && !("subtitle" in value) || "subtitle" in value && !isLabel(value.subtitle, 72) || "footer" in value && !isLabel(value.footer, 72) || "updatedAt" in value && !time(value.updatedAt)) throw new TypeError("Invalid overview card");
  for (const row of value.rows) {
    if (!fields2(row, ["label", "title", "detail"]) || !isLabel(row.label, 16) || !isLabel(row.title, 64) || "detail" in row && !isLabel(row.detail, 72)) throw new TypeError("Invalid overview row");
  }
  return text2;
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
    if (request4.capability === overviewCapability) throw new ServiceError("unsupported_service");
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
  async function call(service, request4, source, options) {
    if (options !== void 0 && (options?.cacheOnly !== true || Object.keys(options).length !== 1)) {
      throw new ServiceError("invalid_options");
    }
    const query = service.request(request4);
    const message = { op: "call", capability: service.capability, payload: encode(query) };
    if (source !== void 0) message.source = source;
    if (options !== void 0) message.cacheOnly = "1";
    const text2 = await send(message);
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
    call: (service, request4, options) => call(service, request4, void 0, options),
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
    async callSource(service, source, request4, options) {
      if (!isSource(source)) throw new ServiceError("invalid_source");
      return call(service, request4, source, options);
    }
  };
}
async function serve(service, request4, handler) {
  if (service.capability !== request4.capability || request4.capability === overviewCapability) {
    throw new ServiceError("unsupported_service");
  }
  const query = service.request(JSON.parse(request4.payload));
  return encode(service.reply(await handler(query), query));
}
function definePlugin(plugin) {
  return async function invoke2(input, exchange) {
    if (input.kind === "subscription" || input.capability === overviewCapability) {
      if (input.kind !== "subscription" || input.capability !== overviewCapability || !plugin.overview) {
        throw new ServiceError("unsupported_service");
      }
      const request4 = readOverviewRequest(input.payload);
      const { settings, storage, call, callSource, sources, sourceRevision } = connect(input.settings, exchange);
      const ctx = Object.freeze({ settings, get: storage.get, call, callSource, sources, sourceRevision });
      return encodeOverview(await plugin.overview(ctx, request4));
    }
    if (input.kind === "backup" || input.capability === "local.backup@1") {
      if (input.kind !== "backup" || input.capability !== "local.backup@1" || typeof input.payload !== "string" || !plugin.backup) throw new ServiceError("unsupported_service");
      const { storage } = connect({}, exchange);
      const deny = async () => {
        throw new ServiceError("read_only");
      };
      return plugin.backup({ storage: input.payload ? storage : { get: storage.get, set: deny, remove: deny } }, input.payload);
    }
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
var MAX_WEEKLY_COURSES = 35;
var MAX_SCHEDULE_REPLY_BYTES = 12 * 1024;
function check2(ok) {
  if (!ok) throw new TypeError("Invalid weekly schedule");
}
function fields3(value, keys) {
  check2(value !== null && typeof value === "object" && !Array.isArray(value) && Object.keys(value).length === keys.length && keys.every((key) => Object.prototype.hasOwnProperty.call(value, key)));
}
function integer2(value, max) {
  check2(typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= max);
  return value;
}
function request2(value) {
  const query = value;
  const keys = ["week"];
  if (query?.term !== void 0) {
    keys.push("term");
    check2(isLabel(query.term, 48));
  }
  if (query?.refresh !== void 0) {
    keys.push("refresh");
    check2(typeof query.refresh === "boolean");
  }
  fields3(value, keys);
  integer2(query.week, 30);
  return query;
}
function validCourseTime(value) {
  return typeof value === "string" && /^(?:[01][0-9]|2[0-3]):[0-5][0-9]$/.test(value);
}
function course2(value) {
  const keys = ["id", "name", "teacher", "room", "day", "first", "last"];
  const row = value;
  if (row?.startTime !== void 0 || row?.endTime !== void 0) keys.push("startTime", "endTime");
  fields3(value, keys);
  const { id, name, teacher, room } = value;
  check2(isLabel(id, 48) && isLabel(name, 80) && isLabel(teacher, 48, true) && isLabel(room, 48, true));
  const first = integer2(value.first, 16);
  const last = integer2(value.last, 16);
  check2(first <= last);
  const base = { id, name, teacher, room, day: integer2(value.day, 7), first, last };
  if ("startTime" in value) {
    const { startTime, endTime } = value;
    check2(validCourseTime(startTime) && validCourseTime(endTime) && startTime < endTime);
    return { ...base, startTime, endTime };
  }
  return base;
}
function reply2(value, query) {
  const metadata = value;
  const keys = ["term", "start", "weeks", "week", "courses"];
  if (metadata?.updatedAt !== void 0) keys.push("updatedAt");
  if (metadata?.terms !== void 0) keys.push("terms");
  if (metadata?.counts !== void 0) keys.push("counts");
  if (metadata?.catalog !== void 0) keys.push("catalog");
  fields3(value, keys);
  const { term, start } = value;
  check2(isLabel(term, 48));
  check2(typeof start === "string" && /^\d{4}-\d{2}-\d{2}$/.test(start) && !start.startsWith("0000"));
  const monday = /* @__PURE__ */ new Date(start + "T00:00:00Z");
  check2(monday.getUTCDay() === 1 && monday.toISOString().slice(0, 10) === start);
  const weeks = integer2(value.weeks, 30);
  const week = integer2(value.week, weeks);
  if (query) check2(week === query.week);
  check2(Array.isArray(value.courses) && value.courses.length <= MAX_WEEKLY_COURSES);
  const courses = Array.from(value.courses, course2);
  check2(new Set(courses.map((item) => item.id)).size === courses.length);
  if (query?.term !== void 0) check2(query.term === term);
  const { terms, counts, catalog, updatedAt } = metadata;
  if (updatedAt !== void 0) integer2(updatedAt, 253402300799999);
  if (catalog !== void 0) {
    check2(Array.isArray(catalog) && catalog.length <= 100 && catalog.every((name) => isLabel(name, 80)) && new Set(catalog).size === catalog.length);
  }
  if (terms !== void 0) {
    check2(Array.isArray(terms) && terms.length >= 1 && terms.length <= 20 && terms.includes(term) && terms.every((name) => isLabel(name, 48)) && new Set(terms).size === terms.length);
  }
  if (counts !== void 0) {
    check2(Array.isArray(counts) && counts.length === weeks);
    for (const row of counts) {
      check2(Array.isArray(row) && row.length === 7);
      for (const count2 of row) check2(Number.isInteger(count2) && count2 >= 0 && count2 <= 99);
    }
  }
  const result = {
    term,
    start,
    weeks,
    week,
    courses,
    ...updatedAt === void 0 ? {} : { updatedAt },
    ...catalog === void 0 ? {} : { catalog },
    ...terms === void 0 ? {} : { terms },
    ...counts === void 0 ? {} : { counts }
  };
  check2(utf8Size(JSON.stringify(result)) <= MAX_SCHEDULE_REPLY_BYTES);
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
var times = ["08:10-09:40", "10:00-11:30", "12:30-14:00", "14:20-15:50", "17:30-19:05"];
function timeRange({ first, last, startTime, endTime }) {
  if (startTime && endTime) return startTime + "-" + endTime;
  return times[last - 1] ? times[first - 1].slice(0, 5) + "-" + times[last - 1].slice(-5) : "";
}
function unusualTime(slot2) {
  const value = timeRange(slot2);
  return value === timeRange({ first: slot2.first, last: slot2.last }) ? "" : value;
}
function chronological(a, b) {
  const order = a.day - b.day || a.first - b.first;
  if (order) return order;
  const left = timeRange(a);
  const right = timeRange(b);
  return left < right ? -1 : left > right ? 1 : a.last - b.last;
}
function period(course3) {
  const { day, first, last } = course3;
  const range = first === last ? String(first) : `${first}–${last}`;
  const time2 = unusualTime(course3);
  return `周${"一二三四五六日"[day - 1]} · 第 ${range} 节` + (time2 ? " · " + time2 : "");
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
  const title = heading + ` · 共 ${courses.length} 次课`;
  const output = [title];
  let remaining = 4096 - 120;
  for (const line of [title, ...rows]) {
    let bytes = 1;
    for (const char of line) {
      const point = char.codePointAt(0);
      bytes += point < 128 ? 1 : point < 2048 ? 2 : point < 65536 ? 3 : 4;
    }
    remaining -= bytes;
    if (line === title) continue;
    if (remaining < 0 || output.length >= 31) {
      output.push(`另有 ${rows.length - output.length + 1} 次课，请打开课表查看`);
      break;
    }
    output.push(line);
  }
  return output.join("\n");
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
function label(value, limit2, optional = false) {
  check3(typeof value === "string" && (optional || value.length > 0) && value.length <= limit2 && value.trim() === value && !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value));
}
function fields4(value, names) {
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
  if (stored) keys.push("enabled", "day", "first", "last", "targetRoom", "targetTeacher", "targetStartTime", "targetEndTime");
  else keys.push("targetName");
  fields4(rule, keys);
  const { kind, weeks, id, course: course3, target } = rule;
  check3(["add", "edit", "editAll", "hide", "hideAll"].includes(kind));
  const all = kind === "hideAll" || kind === "editAll";
  check3(Array.isArray(weeks) && (all ? weeks.length === 0 : weeks.length > 0) && weeks.length <= 30);
  for (const week of weeks) integer3(week, 30);
  check3(new Set(weeks).size === weeks.length);
  if (stored || id !== void 0) label(id, 32);
  if (!stored && "targetName" in rule) {
    check3(all && id === void 0 && target === void 0);
    label(rule.targetName, 80);
  } else if (kind === "add" || !stored && id !== void 0) check3(target === void 0);
  else label(target, stored ? 80 : 48);
  if (stored) {
    check3("enabled" in rule && typeof rule.enabled === "boolean");
    if (kind !== "add" && !all) {
      slot(rule);
      label(rule.targetRoom, 48, true);
      label(rule.targetTeacher, 48, true);
      if (rule.targetStartTime !== void 0 || rule.targetEndTime !== void 0) {
        check3(validCourseTime(rule.targetStartTime) && validCourseTime(rule.targetEndTime) && rule.targetStartTime < rule.targetEndTime);
      }
    } else {
      check3(rule.day === void 0 && rule.first === void 0 && rule.last === void 0);
      check3(rule.targetRoom === void 0 && rule.targetTeacher === void 0);
      check3(rule.targetStartTime === void 0 && rule.targetEndTime === void 0);
    }
  }
  if (kind === "hide" || kind === "hideAll") check3(course3 === void 0);
  else {
    check3(course3);
    fields4(course3, ["name", "teacher", "room", "day", "first", "last"]);
    label(course3.name, 80);
    label(course3.teacher, 48, true);
    label(course3.room, 48, true);
    slot(course3);
  }
}
function request3(value) {
  const query = value;
  const keys = ["op", "week"];
  if (query?.term !== void 0) {
    label(query.term, 48);
    keys.push("term");
  }
  if (query?.op === "week") {
    keys.push("refresh");
    check3(query.refresh === void 0 || typeof query.refresh === "boolean");
  } else if (query?.op === "catalog") {
    keys.push("offset");
    integer3(query.offset, 300, 0);
  } else if (query?.op === "save" || query?.op === "delete" || query?.op === "toggle") {
    keys.push("version", query.op === "save" ? "rule" : "id");
    label(query.version, 64);
    if (query.op === "save") checkRule(query.rule, false);
    else label(query.id, 32);
  } else check3(query?.op === "rules" || query?.op === "calendar");
  fields4(query, keys);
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
    fields4(data, ["op", "message"]);
    label(data.message, 100);
  } else if (data?.op === "saved") {
    fields4(data, ["op"]);
    check3(!query || op === "save" || op === "toggle" || op === "delete");
  } else {
    check3(!query || data?.op === op);
    if (data?.op === "week") {
      fields4(data, ["op", "data", "version", "cache", "custom"]);
      const row = scheduleService.reply(data.data, query);
      label(data.version, 64);
      check3(typeof data.cache === "boolean");
      fields4(data.custom, row.courses.map((c) => c.id));
      for (const key of Object.values(data.custom)) label(key, 32);
    } else if (data?.op === "catalog") {
      fields4(data, ["op", "version", "names", "offset", "total"]);
      label(data.version, 64);
      integer3(data.total, 300, 0);
      integer3(data.offset, data.total, 0);
      if (query?.op === "catalog") check3(data.offset === query.offset);
      check3(Array.isArray(data.names) && data.names.length <= 12 && data.offset + data.names.length <= data.total && (data.names.length || data.offset === data.total));
      check3(new Set(data.names).size === data.names.length);
      for (const name of data.names) label(name, 80);
    } else if (data?.op === "calendar") {
      fields4(data, ["op", "term", "terms", "start", "weeks", "counts"]);
      const { term, start, weeks, counts } = data;
      scheduleService.reply({
        term,
        start,
        weeks,
        week: query?.week ?? 1,
        courses: [],
        ...data.terms === void 0 ? {} : { terms: data.terms }
      }, query);
      check3(Array.isArray(counts) && counts.length === weeks);
      for (const row of counts) {
        if (row === null) continue;
        check3(Array.isArray(row) && row.length === 7);
        for (const day of row) integer3(day, MAX_WEEKLY_COURSES, 0);
        check3(row.reduce((x, y) => x + y, 0) <= MAX_WEEKLY_COURSES);
      }
    } else {
      check3(data?.op === "rules");
      fields4(data, ["op", "version", "weeks", "rules"]);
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
function fits(value, bytes = MAX_SCHEDULE_REPLY_BYTES) {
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
async function load(ctx, key, limit2) {
  const first = await ctx.storage.get(key + 0);
  if (first === null) return null;
  const count2 = Number(first[0]);
  if (!Number.isInteger(count2) || count2 < 1 || count2 > limit2) throw new TypeError("Invalid chunk count");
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
  const { term, start, weeks, terms, counts } = archive.rows[0];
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
  const updates = archive.rows.map((row) => row.updatedAt ?? null);
  return {
    source: archive.source,
    version: archive.version,
    catalog: archive.catalog,
    term,
    start,
    weeks,
    terms,
    counts,
    pool,
    rows,
    ...updates.some((stamp) => stamp !== null) && { updates }
  };
}
async function loadCache(ctx, source) {
  try {
    const data = await load(ctx, "cache", CACHE_KEYS);
    if (data?.source !== source) return;
    const { term, start, weeks, terms, counts, version, pool, rows, updates } = data;
    if (typeof version !== "string" || !/^[a-z0-9-]{1,32}$/.test(version) || !Array.isArray(pool) || !Array.isArray(rows) || rows.length < 1 || rows.length > 30) return;
    if (updates !== void 0 && (!Array.isArray(updates) || updates.length !== rows.length)) return;
    const raw = [];
    for (const row of rows) {
      if (!Array.isArray(row) || row.length < 1 || row.length > 1 + MAX_WEEKLY_COURSES) return;
      const [week, ...indices] = row;
      if (raw.some((item) => item.week === week)) return;
      const courses = indices.map((i) => Number.isInteger(i) ? pool[i] : null);
      const updatedAt = updates?.[raw.length];
      raw.push(scheduleService.reply({
        term,
        start,
        weeks,
        week,
        courses,
        ...updatedAt != null && { updatedAt },
        ...terms && { terms },
        ...counts && { counts }
      }));
    }
    const { catalog } = data;
    if (catalog !== void 0 && (!Array.isArray(catalog) || catalog.length > 300 || catalog.some((name) => typeof name !== "string" || name.length < 1 || name.length > 80 || name.trim() !== name || /[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(name)))) return;
    return { source, version, rows: raw, catalog };
  } catch (error) {
    if (!(error instanceof TypeError || error instanceof SyntaxError)) throw error;
  }
}
async function cacheWeek(ctx, source, previous, row, catalog) {
  const prior = (previous?.rows ?? []).filter((item) => item.week !== row.week && item.term === row.term && item.start === row.start && item.weeks === row.weeks);
  const version = Date.now().toString(36) + "-" + Math.random().toString(36).slice(2, 12);
  const cached = previous?.rows[0];
  const keepCatalog = cached && cached.term === row.term && cached.start === row.start && cached.weeks === row.weeks;
  const archive = { source, version, rows: [row, ...prior], catalog: catalog ?? (keepCatalog ? previous?.catalog : void 0) };
  let parts = chunks(pack(archive));
  while (parts.length > CACHE_KEYS && archive.rows.length > 1) {
    archive.rows.pop();
    parts = chunks(pack(archive));
  }
  if (parts.length > CACHE_KEYS && archive.catalog) {
    archive.catalog = void 0;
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
    const time2 = unusualTime(original);
    const matches = active.filter((r) => r.target === original.name && (r.day === void 0 || r.day === original.day && r.first === original.first && r.last === original.last && r.targetTeacher === original.teacher && r.targetRoom === original.room && (r.targetStartTime ? r.targetStartTime + "-" + r.targetEndTime : "") === time2));
    if (matches.some((r) => r.kind === "hide" || r.kind === "hideAll")) continue;
    const change = (matches.find((r) => r.kind === "edit") ?? matches.find((r) => r.kind === "editAll"))?.course;
    courses.push(change ? {
      ...original,
      name: change.name,
      room: change.room || original.room,
      teacher: change.teacher || original.teacher
    } : original);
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
  const { counts: _rawCounts, catalog: _catalog, ...metadata } = raw;
  return { data: { ...metadata, courses: courses.sort(chronological) }, custom };
}
function matchingScope(entry, other) {
  return entry.kind !== "add" && entry.kind === other.kind && entry.target === other.target && entry.day === other.day && entry.first === other.first && entry.last === other.last && entry.targetTeacher === other.targetTeacher && entry.targetRoom === other.targetRoom && entry.targetStartTime === other.targetStartTime && entry.targetEndTime === other.targetEndTime && entry.weeks.join() === other.weeks.join();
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
  if (!old && !original && !draft.targetName) throw new ScheduleError("课程已变化，请重新打开课程详情。");
  const target = old?.target ?? original?.name ?? draft.targetName;
  const timing = old ?? (original && unusualTime(original) ? { targetStartTime: original.startTime, targetEndTime: original.endTime } : void 0);
  const slot2 = kind === "hideAll" || kind === "editAll" ? {} : {
    ...timing?.targetStartTime && { targetStartTime: timing.targetStartTime, targetEndTime: timing.targetEndTime },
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
var limit = 11e3;
function check4(value) {
  if (!value) throw new TypeError("Invalid schedule backup");
}
function record2(value) {
  check4(value !== null && typeof value === "object" && !Array.isArray(value));
}
function validate(terms) {
  record2(terms);
  let count2 = 0;
  for (const [start, rules] of Object.entries(terms)) {
    check4(/^\d{4}-\d\d-\d\d$/.test(start) && !start.startsWith("0000"));
    const date = /* @__PURE__ */ new Date(start + "T00:00:00Z");
    check4(date.getUTCDay() === 1 && date.toISOString().slice(0, 10) === start);
    checkRules(rules);
    check4(rules.length && fits(rules, 3900));
    count2 += rules.length;
  }
  return count2;
}
function conflicts2(a, b) {
  if (a.kind === "add" || b.kind === "add") {
    const x = a.course, y = b.course;
    return a.kind === b.kind && x && y && x.name === y.name && x.day === y.day && x.first === y.first && x.last === y.last;
  }
  return a.target === b.target && (a.day === void 0 || b.day === void 0 || a.day === b.day && a.first === b.first && a.last === b.last && a.targetTeacher === b.targetTeacher && a.targetRoom === b.targetRoom && a.targetStartTime === b.targetStartTime && a.targetEndTime === b.targetEndTime);
}
async function backupRules(ctx, payload) {
  const book = await loadRules(ctx);
  const total = validate(book.terms);
  if (!payload) {
    const backup2 = { total, data: { version: 1, terms: book.terms } };
    check4(fits(backup2, limit));
    return JSON.stringify(backup2);
  }
  check4(payload.length <= limit);
  const backup = JSON.parse(payload);
  record2(backup);
  record2(backup.data);
  check4(JSON.stringify(backup) === payload && fits(backup, limit));
  check4(Object.keys(backup).length === 2 && Object.keys(backup.data).length === 2 && backup.data.version === 1);
  const terms = backup.data.terms;
  const requested = validate(terms);
  check4(backup.total === requested);
  let added = 0;
  for (const [start, incoming] of Object.entries(terms)) {
    const local = book.terms[start] ?? [];
    const appended = [];
    const seen = /* @__PURE__ */ new Set();
    for (const rule of incoming) {
      const existing = local.filter((item) => conflicts2(item, rule));
      const weeks = rule.weeks.filter((week) => !existing.some((item) => !item.weeks.length || item.weeks.includes(week))).sort((a, b) => a - b);
      if (rule.weeks.length ? !weeks.length : existing.length) continue;
      const keys = [...Object.keys(rule), ...Object.keys(rule.course ?? {})].filter((key) => key !== "id").sort();
      const signature = JSON.stringify({ ...rule, weeks }, keys);
      if (seen.has(signature)) continue;
      seen.add(signature);
      let id;
      do {
        check4(Number.isSafeInteger(++book.revision));
        id = "r" + book.revision.toString(36);
      } while (local.some((item) => item.id === id));
      appended.push({ ...rule, id, weeks });
    }
    if (appended.length) {
      book.terms[start] = local.concat(appended);
      added += appended.length;
    }
  }
  if (added) {
    validate(book.terms);
    await saveRules(ctx, book);
  }
  return JSON.stringify({ total: requested, added, skipped: requested - added });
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
      const key = JSON.stringify([day, first, last, name, teacher, room, unusualTime(course3)]);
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
  if (replies.length === 1) return { ...term, courses: courses.sort(chronological) };
  const catalog = [...new Set(replies.flatMap((item) => item.catalog ?? []))];
  const dates = replies.map((item) => item.updatedAt ?? 0);
  const updatedAt = Math.min(...dates);
  const terms = term.terms?.filter((name) => replies.every((item) => item.terms?.includes(name)));
  return {
    term: term.term,
    start: term.start,
    weeks: term.weeks,
    week: term.week,
    courses: courses.sort(chronological),
    ...terms?.length && { terms },
    ...catalog.length && { catalog },
    ...updatedAt && { updatedAt }
  };
}
async function read(ctx, query, cacheOnly = false) {
  const options = cacheOnly ? { cacheOnly: true } : void 0;
  if (ctx.settings.merge === "false") return combine([await ctx.call(scheduleSource, query, options)]);
  const replies = [];
  for (const source of await ctx.sources(scheduleSource)) {
    replies.push(await ctx.callSource(scheduleSource, source, query, options));
  }
  return combine(replies);
}
function courseNames(archive) {
  const names = new Set(archive.catalog);
  for (const row of archive.rows) for (const course3 of row.courses) names.add(course3.name);
  return [...names].sort().slice(0, 300);
}
async function workspace(ctx, query, activation) {
  const { week } = query;
  const mutation = "version" in query;
  if (mutation) {
    const form = query.op === "save" && (query.rule.id || !query.rule.kind.startsWith("hide"));
    if (activation !== (form ? "submit" : "button")) throw new ScheduleError("请返回课表插件详情，在「配置课表服务」中开启「允许本地编辑」，再通过课程详情或规则页面确认修改。");
  }
  if (activation === "trial") {
    if (query.op !== "week") throw new ScheduleError("试读仅支持读取原始周课表。");
    const { counts: _counts, terms: _terms, catalog: _catalog, ...data } = await read(ctx, { week });
    return { op: "week", data, version: "trial", cache: false, custom: {} };
  }
  const source = await ctx.sourceRevision(scheduleSource);
  const book = await loadRules(ctx);
  let archive = await loadCache(ctx, source);
  const active = archive?.rows[0];
  const switching = !!query.term && query.term !== active?.term;
  let row = switching ? void 0 : archive?.rows.find((item) => item.week === week);
  const stale = "课表或规则已变化，请重新打开后再修改。";
  if (switching && !active?.terms?.includes(query.term)) throw new ScheduleError("来源或学期已变化，请重新读取课表。");
  let cache = !!row && !(query.op === "week" && query.refresh);
  if (archive && row?.terms && query.op === "week" && !query.term && !query.refresh) {
    let snapshot;
    try {
      snapshot = await read(ctx, { week, term: row.term }, true);
    } catch (error) {
      if (error instanceof ServiceError ? error.code !== "cache_miss" : !(error instanceof TypeError || error instanceof SyntaxError)) throw error;
    }
    if (snapshot?.updatedAt && snapshot.updatedAt > (row.updatedAt ?? 0)) {
      const { catalog, ...raw } = snapshot;
      archive = await cacheWeek(ctx, source, void 0, raw, catalog);
      row = raw;
      cache = false;
    }
  } else if (!archive || !row || !cache) {
    if (mutation) throw new ScheduleError(stale);
    const term2 = query.term ?? (active?.terms ? active.term : void 0);
    const refresh = query.op === "week" && query.refresh;
    const request4 = term2 ? { week, term: term2, ...refresh && { refresh } } : { week };
    const { catalog, ...raw } = await read(ctx, request4);
    row = scheduleService.reply(raw, request4);
    const newer = active?.term === row.term && (row.updatedAt ?? 0) > (active.updatedAt ?? 0);
    archive = await cacheWeek(ctx, source, row.terms && (refresh || newer) ? void 0 : archive, row, catalog);
  }
  const { term, start, weeks } = row;
  const version = archive.version + "." + book.revision;
  const rules = book.terms[start] ?? [];
  if (mutation) {
    if (query.version !== version) throw new ScheduleError(stale);
    if (query.op === "save" && query.rule.targetName && !courseNames(archive).includes(query.rule.targetName)) {
      throw new ScheduleError("课程目录已变化，请重新选择。");
    }
    const updated = editRules(book, row, query);
    for (const item of archive.rows) {
      const result2 = applyRules(item, updated.terms[start] ?? []);
      if (result2.data.courses.length > MAX_WEEKLY_COURSES || !fits({ op: "week", version, cache: false, ...result2 })) {
        const before = applyRules(item, rules);
        if (before.data.courses.length > MAX_WEEKLY_COURSES || !fits({ op: "week", version, cache: false, ...before })) {
          if (query.op === "delete" || query.op === "toggle" && rules.some((r) => r.id === query.id && r.enabled)) continue;
        }
        throw new ScheduleError("修改后第 " + item.week + " 周将超出课表容量，请减少课次或缩短课程信息。");
      }
    }
    await saveRules(ctx, updated);
    return { op: "saved" };
  }
  if (query.op === "catalog") {
    const names = courseNames(archive);
    const offset = query.offset;
    if (offset > names.length) throw new ScheduleError("课程目录已变化，请重新选择。");
    return { op: "catalog", version, names: names.slice(offset, offset + 12), offset, total: names.length };
  }
  if (query.op === "rules") return { op: "rules", version, weeks, rules };
  if (query.op === "calendar") {
    const { terms, counts: rawCounts } = archive.rows[0];
    const counts = Array(weeks).fill(null);
    rawCounts?.forEach((raw, index) => {
      const effective = rules.filter((rule) => rule.enabled && (!rule.weeks.length || rule.weeks.includes(index + 1)));
      if (effective.some((rule) => rule.kind === "hideAll" || rule.kind === "hide")) return;
      const days = [...raw];
      for (const rule of effective) if (rule.kind === "add" && rule.course) days[rule.course.day - 1]++;
      if (days.reduce((sum, day) => sum + day, 0) <= MAX_WEEKLY_COURSES) counts[index] = days;
    });
    for (const item of archive.rows) {
      const { courses } = applyRules(item, rules).data;
      if (courses.length > MAX_WEEKLY_COURSES) continue;
      const days = Array(7).fill(0);
      for (const course3 of courses) days[course3.day - 1]++;
      counts[item.week - 1] = days;
    }
    return { op: "calendar", term, start, weeks, counts, ...terms && { terms } };
  }
  const result = applyRules(row, rules);
  if (result.data.courses.length > MAX_WEEKLY_COURSES) throw new ScheduleError("本周超过 35 次课，请减少课程来源或调整规则。");
  return { op: "week", version, cache, ...result };
}
async function weekly(ctx, query) {
  const activation = await ctx.activation();
  if (activation === "trial") {
    const { counts, terms, catalog, updatedAt, ...data2 } = await read(ctx, query);
    return data2;
  }
  if (query.term) {
    const raw = await read(ctx, query);
    const book = await loadRules(ctx);
    return applyRules(raw, book.terms[raw.start] ?? []).data;
  }
  const result = await workspace(ctx, { op: "week", ...query }, activation);
  if (result.op !== "week") throw new TypeError("Invalid weekly reply");
  const { terms: _choices, updatedAt: _stamp, ...data } = result.data;
  return data;
}
var invoke = definePlugin({
  backup: backupRules,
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
