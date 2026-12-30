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
var overviewCapability = "local.overview@1";
var reminderCapability = "local.reminders@1";
function isSubscription(capability) {
  return capability === overviewCapability || capability === reminderCapability;
}
function time(value) {
  return typeof value === "number" && Number.isSafeInteger(value) && value > 0 && value <= 253402300799999;
}
function fields2(value, allowed) {
  return !!value && typeof value === "object" && !Array.isArray(value) && Object.keys(value).every((key) => allowed.includes(key));
}
function readSubscription(payload, allowed) {
  if (typeof payload !== "string" || payload.length > 64) throw new TypeError("Invalid subscription request");
  const request3 = JSON.parse(payload);
  if (!fields2(request3, allowed) || !time(request3.now) || JSON.stringify(request3) !== payload) {
    throw new TypeError("Invalid subscription request");
  }
  return { now: request3.now, fields: request3 };
}
function serialized(snapshot) {
  const text2 = JSON.stringify(snapshot);
  if (!text2 || utf8Size(text2) > 4096) throw new TypeError("Invalid subscription size");
  return { text: text2, value: JSON.parse(text2) };
}
function readReminderRequest(payload) {
  const { now } = readSubscription(payload, ["now"]);
  return Object.freeze({ now });
}
function encodeReminders(list, now) {
  const { text: text2, value } = serialized(list);
  if (!fields2(value, ["events"]) || !Array.isArray(value.events) || value.events.length > 10) {
    throw new TypeError("Invalid reminder list");
  }
  const ids = /* @__PURE__ */ new Set();
  for (const event of value.events) {
    if (!fields2(event, ["id", "at", "title", "detail"]) || typeof event.id !== "string" || !/^[a-zA-Z0-9_.:-]{1,72}$/.test(event.id) || ids.has(event.id) || !time(event.at) || event.at <= now || event.at > now + 864e5 || !isLabel(event.title, 64) || "detail" in event && !isLabel(event.detail, 72)) {
      throw new TypeError("Invalid reminder event");
    }
    ids.add(event.id);
  }
  return text2;
}
function readOverviewRequest(payload) {
  const { now, fields: { refresh } } = readSubscription(payload, ["now", "refresh"]);
  if (typeof refresh !== "boolean") throw new TypeError("Invalid overview request");
  return Object.freeze({ now, refresh });
}
function encodeOverview(card) {
  const { text: text2, value } = serialized(card);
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
function connect(settings, exchange, trial) {
  async function send(request3) {
    if (isSubscription(request3.capability)) throw new ServiceError("unsupported_service");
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
  async function call(service, request3, source, options) {
    if (options !== void 0 && (options?.cacheOnly !== true || Object.keys(options).length !== 1)) {
      throw new ServiceError("invalid_options");
    }
    const query = service.request(request3);
    const message = { op: "call", capability: service.capability, payload: encode(query) };
    if (source !== void 0) message.source = source;
    if (options !== void 0) message.cacheOnly = "1";
    const text2 = await send(message);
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
    call: (service, request3, options) => call(service, request3, void 0, options),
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
    async callSource(service, source, request3, options) {
      if (!isSource(source)) throw new ServiceError("invalid_source");
      return call(service, request3, source, options);
    }
  };
}
async function serve(service, request3, handler) {
  if (service.capability !== request3.capability || isSubscription(request3.capability)) {
    throw new ServiceError("unsupported_service");
  }
  const query = service.request(JSON.parse(request3.payload));
  return encode(service.reply(await handler(query), query));
}
function definePlugin(plugin) {
  return async function invoke2(input, exchange) {
    if (input.kind === "subscription" || isSubscription(input.capability)) {
      if (input.kind !== "subscription") throw new ServiceError("unsupported_service");
      const { settings, storage, call, callSource, sources, sourceRevision } = connect(input.settings, exchange);
      const ctx = Object.freeze({ settings, get: storage.get, call, callSource, sources, sourceRevision });
      if (input.capability === overviewCapability && plugin.overview) {
        return encodeOverview(await plugin.overview(ctx, readOverviewRequest(input.payload)));
      }
      if (input.capability === reminderCapability && plugin.reminders) {
        const request3 = readReminderRequest(input.payload);
        return encodeReminders(await plugin.reminders(ctx, request3), request3.now);
      }
      throw new ServiceError("unsupported_service");
    }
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
        const summary = await plugin.trial(context, trial.capability);
        if (!trial.called || !isLabel(summary, 120)) throw new ServiceError("invalid_trial");
        return summary;
      }
      if (input.kind === "run") return await plugin.run(context);
      if (input.kind !== "call" || !plugin.call) throw new ServiceError("unsupported_service");
      return await plugin.call(context, { capability: input.capability, payload: input.payload });
    } finally {
      await plugin.deactivate?.(context);
    }
  };
}
var MAX_GROUPS = 48;
var MAX_RECORDS = 2e3;
var MAX_ACADEMIC_ROWS = 5;
var MAX_ACADEMIC_REPLY_BYTES = 12 * 1024;
function check2(valid) {
  if (!valid) throw new TypeError("Invalid academic records");
}
function record2(value) {
  check2(value !== null && typeof value === "object" && !Array.isArray(value));
  const proto = Object.getPrototypeOf(value);
  check2(proto === Object.prototype || proto === null);
}
function exact(value, required, optional = []) {
  record2(value);
  const keys = Object.keys(value);
  check2(required.every((k) => keys.includes(k)) && keys.every((k) => required.includes(k) || optional.includes(k) && value[k] !== void 0));
}
function integer2(value, max) {
  check2(typeof value === "number" && Number.isInteger(value) && value >= 0 && value <= max);
}
function request2(value) {
  exact(value, ["column", "group", "offset", "refresh"]);
  const { column, group, offset, refresh } = value;
  check2((column === "exams" || column === "grades") && typeof refresh === "boolean");
  integer2(group, MAX_GROUPS - 1);
  integer2(offset, MAX_RECORDS - 1);
  return { column, group, offset, refresh };
}
function decimal(value) {
  return isLabel(value, 32) && /^\d+(?:\.\d+)?$/.test(value);
}
function validateGroup(value, column) {
  if (column === "exams") {
    exact(value, ["name", "count", "finished"], ["notes"]);
    check2(typeof value.finished === "boolean");
    if (value.notes !== void 0) {
      check2(Array.isArray(value.notes) && value.notes.length <= 8);
      for (const note of value.notes) check2(isLabel(note, 256));
    }
  } else {
    exact(value, ["name", "count", "semester", "gpa"], ["problem"]);
    check2(isLabel(value.semester, 64) && (value.problem === void 0 || isLabel(value.problem, 256)));
    const { gpa } = value;
    exact(gpa, ["average", "credits", "count"]);
    integer2(value.count, MAX_RECORDS);
    integer2(gpa.count, value.count);
    check2(decimal(gpa.credits));
    check2(gpa.count === 0 ? gpa.average === "" && Number(gpa.credits) === 0 : decimal(gpa.average) && Number(gpa.credits) > 0);
  }
  integer2(value.count, MAX_RECORDS);
  check2(isLabel(value.name, 64));
}
function validateRow(value, column) {
  if (column === "exams") {
    exact(value, ["title", "type", "time", "place", "fields"]);
    for (const key of ["type", "time", "place"]) check2(isLabel(value[key], 128, true));
  } else {
    exact(value, ["title", "score", "passed", "credits", "points", "included", "fields"], ["converted"]);
    for (const key of ["score", "credits", "points"]) check2(isLabel(value[key], 64, true));
    check2((value.passed === null || typeof value.passed === "boolean") && typeof value.included === "boolean" && (value.converted === void 0 || isLabel(value.converted, 64)));
  }
  check2(isLabel(value.title, 128));
  record2(value.fields);
  const fields3 = Object.entries(value.fields);
  check2(fields3.length <= 32);
  for (const [key, text2] of fields3) check2(isLabel(key, 64) && isLabel(text2, 512, true));
}
function reply2(value, query) {
  exact(value, ["column", "group", "offset", "updatedAt", "cached", "groups", "rows"], ["warning"]);
  const { column, group, offset, updatedAt, cached, groups, rows, warning } = value;
  check2(column === "exams" || column === "grades");
  integer2(updatedAt, 253402300799999);
  check2(updatedAt > 0 && typeof cached === "boolean" && (warning === void 0 || isLabel(warning, 256)));
  check2(Array.isArray(groups) && groups.length <= MAX_GROUPS && Array.isArray(rows));
  for (const item of groups) validateGroup(item, column);
  integer2(group, Math.max(0, groups.length - 1));
  const count2 = groups[group]?.count ?? 0;
  integer2(offset, Math.max(0, count2 - 1));
  if (query) {
    const reset = query.group >= groups.length;
    check2(column === query.column && group === (reset ? 0 : query.group) && offset === (reset || query.offset >= count2 ? 0 : query.offset));
  }
  check2(rows.length <= MAX_ACADEMIC_ROWS && offset + rows.length <= count2 && (rows.length > 0 || count2 === 0));
  for (const row of rows) validateRow(row, column);
  check2(utf8Size(JSON.stringify(value)) <= MAX_ACADEMIC_REPLY_BYTES);
  return value;
}
var academicSource = {
  capability: "academic.source@1",
  request: request2,
  reply: reply2
};
function createSource(operation) {
  async function read(ctx, query) {
    const text2 = await ctx.session.query("sdju.jwgl.session@1", operation, {
      column: query.column,
      group: String(query.group),
      offset: String(query.offset),
      refresh: query.refresh ? "1" : "0"
    });
    let page;
    try {
      page = JSON.parse(text2);
    } catch {
      throw new TypeError("Invalid academic records");
    }
    return academicSource.reply(page, query);
  }
  return definePlugin({
    async run(ctx) {
      const page = await read(ctx, { column: "exams", group: 0, offset: 0, refresh: false });
      const total = page.groups.reduce((count2, item) => count2 + item.count, 0);
      return `考试安排 · 共 ${total} 场${page.cached ? " · 本地缓存" : ""}`;
    },
    call(ctx, request3) {
      return serve(academicSource, request3, (query) => read(ctx, query));
    }
  });
}
var invoke = createSource("jwgl.academic.read");
export {
  invoke
};
