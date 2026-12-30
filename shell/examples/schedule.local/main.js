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
function connect(settings, exchange, trial) {
  async function send(request3) {
    if (trial && (request3.capability !== trial.capability || request3.op !== "sources" && request3.op !== "call")) {
      throw new ServiceError("trial_denied");
    }
    const result = JSON.parse(exchange(encode(request3)));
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
  async function call(service, request3, source) {
    const query = service.request(request3);
    const message = { op: "call", capability: service.capability, payload: encode(query) };
    const text2 = await send(source === void 0 ? message : { ...message, source });
    if (text2 === null) throw new ServiceError("missing_reply");
    const result = service.reply(JSON.parse(text2), query);
    if (trial) trial.called = true;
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
      async read(request3) {
        const query = chaoxingRecords.request(request3);
        const text2 = await send({ op: "chaoxing", ...query, offset: String(query.offset) });
        return text2 === null ? null : decodeSnapshot(query, text2);
      }
    },
    call: (service, request3) => call(service, request3),
    async activation() {
      const kind = trial ? "trial" : await send({ op: "activation" });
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
      if (!Array.isArray(ids) || ids.length > 3 || trial && ids.length !== 1 || !ids.every(isSource) || new Set(ids).size !== ids.length) throw new ServiceError("invalid_reply");
      return Object.freeze(ids);
    },
    async callSource(service, source, request3) {
      if (!isSource(source)) throw new ServiceError("invalid_source");
      return call(service, request3, source);
    }
  };
}
async function serve(service, request3, handler) {
  if (service.capability !== request3.capability) throw new ServiceError("unsupported_service");
  const query = service.request(JSON.parse(request3.payload));
  return encode(service.reply(await handler(query), query));
}
function definePlugin(plugin) {
  return async function invoke2(input, exchange) {
    if (input.kind === "backup" || input.capability === "local.backup@1") {
      if (input.kind !== "backup" || input.capability !== "local.backup@1" || typeof input.payload !== "string" || !plugin.backup) throw new ServiceError("unsupported_service");
      const { storage } = connect({}, exchange);
      const deny = async () => {
        throw new ServiceError("read_only");
      };
      return plugin.backup({ storage: input.payload ? storage : { get: storage.get, set: deny, remove: deny } }, input.payload);
    }
    const trial = input.kind === "trial" ? { capability: input.capability, called: false } : void 0;
    if (trial && (input.payload !== "" || typeof trial.capability !== "string" || trial.capability.indexOf("@") > 80 || !/^[a-z][a-z0-9-]*(?:\.[a-z][a-z0-9-]*)+@[1-9][0-9]{0,3}$/.test(trial.capability))) {
      throw new ServiceError("invalid_trial");
    }
    const context = connect(input.settings, exchange, trial);
    try {
      await plugin.activate?.(context);
      if (trial) {
        if (!plugin.trial) throw new ServiceError("unsupported_service");
        const summary2 = await plugin.trial(context, trial.capability);
        if (!trial.called || !isLabel(summary2, 120)) throw new ServiceError("invalid_trial");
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
function fields2(value, keys) {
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
  fields2(value, keys);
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
  fields2(value, keys);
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
  fields2(value, keys);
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
var times = ["08:10-09:40", "10:00-11:30", "12:30-14:00", "14:20-15:50", "17:30-19:05"];
function timeRange({ first, last, startTime, endTime }) {
  if (startTime && endTime) return startTime + "-" + endTime;
  return times[last - 1] ? times[first - 1].slice(0, 5) + "-" + times[last - 1].slice(-5) : "";
}
function unusualTime(slot) {
  const value = timeRange(slot);
  return value === timeRange({ first: slot.first, last: slot.last }) ? "" : value;
}
function period(course3) {
  const { day, first, last } = course3;
  const range = first === last ? String(first) : `${first}–${last}`;
  const time = unusualTime(course3);
  return `周${"一二三四五六日"[day - 1]} · 第 ${range} 节` + (time ? " · " + time : "");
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
function local({ settings }, { week }) {
  const { name, teacher, room, day, first, last } = settings;
  return {
    term: "模拟春季学期",
    start: "2027-02-22",
    weeks: 18,
    week,
    courses: [{ id: "local", name, teacher, room, day: Number(day), first: Number(first), last: Number(last) }]
  };
}
var invoke = definePlugin({
  run(ctx) {
    try {
      return summary(scheduleSource.reply(local(ctx, { week: 1 })));
    } catch (error) {
      if (!(error instanceof TypeError)) throw error;
      return "请填写课程名称，检查地点和教师是否超过 48 字，并确认结束节次不早于起始节次。";
    }
  },
  call(ctx, request3) {
    return serve(scheduleSource, request3, (query) => local(ctx, query));
  }
});
export {
  invoke
};
