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
  const { section: section2, offset } = value;
  if (section2 === "assignments") {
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
    return { section: section2, offset: integer(offset), ...options };
  }
  fields(value, ["section", "offset"]);
  if (section2 === "summary") {
    check(offset === 0);
    return { section: section2, offset };
  }
  check(section2 === "courses" || section2 === "exams");
  return { section: section2, offset: integer(offset) };
}
function reply(value, query) {
  record(value);
  const { section: section2, offset } = request({ section: value.section, offset: value.offset });
  if (query) check(section2 === query.section && offset === query.offset);
  if (section2 === "summary") {
    fields(value, ["section", "offset", "fetchedAt", "courses", "assignments", "exams"]);
    return {
      section: section2,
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
  switch (section2) {
    case "courses":
      return { ...page, section: section2, items: items.map(course) };
    case "assignments":
      return { ...page, section: section2, items: items.map(assignment) };
    case "exams":
      return { ...page, section: section2, items: items.map(exam) };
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
function encodeReminders(list3, now) {
  const { text: text2, value } = serialized(list3);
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
var academicRecords = {
  capability: "academic.records@1",
  request: request2,
  reply: reply2
};
function check3(ok, field) {
  if (!ok) throw new TypeError(`Invalid page ${field}`);
}
var id = /^[a-z][a-z0-9_-]{0,31}$/;
function checkState(state) {
  check3(typeof state === "string" && state.length <= 2048 && !hidden.test(state) && utf8Size(state) <= 2048, "state");
}
function only(value, keys) {
  check3(Object.keys(value).every((key) => keys.includes(key)), "fields");
}
function hostUpdate(target) {
  return target === "@tick" || target === "@refresh" || target === "@back";
}
function readEvent(payload) {
  const event = JSON.parse(payload);
  only(event, ["state", "target", "value"]);
  checkState(event.state);
  check3(typeof event.target === "string" && typeof event.value === "string", "event");
  if (event.target === "") check3(event.state === "" && event.value === "", "initial event");
  else if (hostUpdate(event.target)) check3(event.value === "", "host event");
  else {
    check3(id.test(event.target), "event target");
    if (event.value.startsWith("[")) {
      check3(utf8Size(event.value) <= 1536, "form event size");
      let values;
      try {
        values = JSON.parse(event.value);
      } catch {
        throw new TypeError("Invalid form event");
      }
      check3(Array.isArray(values) && values.length > 0 && values.length <= 8 && values.every((value) => isLabel(value, 96, true)), "form event");
    } else check3(/^(?:[0-9]|[12][0-9]|30|previous|next|open|(?:[0-9]|1[0-5]),[0-6])?$/.test(event.value), "event");
  }
  return Object.freeze(event);
}
function label(value, max, optional = false) {
  check3(isLabel(value, max, optional), "label");
}
function list(items, max) {
  check3(Array.isArray(items) && items.length >= 1 && items.length <= max, "list size");
  return items;
}
function integer3(value, min, max) {
  return Number.isInteger(value) && value >= min && value <= max;
}
function checkFrame(raw, requireRender) {
  check3(raw.length <= 16384 && utf8Size(raw) <= 16384, "frame size");
  const fields3 = ["id", "type", "label", "hint"];
  const interactive = [...fields3, "enabled"];
  const frame = JSON.parse(raw);
  checkState(frame.state);
  const ids = /* @__PURE__ */ new Set();
  let count2 = 0;
  let gridSlots = 0;
  function unique(key) {
    check3(typeof key === "string" && id.test(key) && !ids.has(key), "id");
    ids.add(key);
  }
  function node(item) {
    check3(++count2 <= 96, "node count");
    unique(item.id);
    label(item.label, item.type === "record" ? 256 : 64);
    if ("hint" in item) label(item.hint, item.type === "record" ? 256 : 160, true);
    if ("enabled" in item) check3(item.enabled === 0 || item.enabled === 1, "enabled");
    switch (item.type) {
      case "pager":
        only(item, [...fields3, "index", "count"]);
        return check3(integer3(item.count, 1, 30) && integer3(item.index, 1, item.count), "pager");
      case "calendar": {
        only(item, ["id", "type", "label", "start", "selected", "counts"]);
        check3(typeof item.start === "string" && /^\d{4}-\d{2}-\d{2}$/.test(item.start) && !item.start.startsWith("0000"), "calendar start");
        const start = /* @__PURE__ */ new Date(item.start + "T00:00:00Z");
        check3(start.getUTCDay() === 1 && start.toISOString().slice(0, 10) === item.start, "calendar monday");
        for (const row of list(item.counts, 30)) {
          check3(
            typeof row === "string" && (row === "" || /^(?:0|[1-9]\d?)(?:,(?:0|[1-9]\d?)){6}$/.test(row)),
            "daily counts"
          );
        }
        return check3(integer3(item.selected, 1, item.counts.length), "calendar selection");
      }
      case "form":
        only(item, ["id", "type", "label", "fields", "submit"]);
        label(item.submit, 24);
        for (const field of list(item.fields, 8)) {
          only(field, ["label", "value", "max"]);
          label(field.label, 24);
          check3(integer3(field.max, 1, 96), "field length");
          label(field.value, field.max, true);
        }
        return;
      case "grid": {
        only(item, ["id", "type", "label", "columns", "rows", "cells", "activeColumn", "empty", "presentation"]);
        if ("presentation" in item) check3(item.presentation === "timetable", "presentation");
        for (const name of list(item.columns, 7)) label(name, 16, true);
        for (const name of list(item.rows, 16)) label(name, 16, true);
        const width = item.columns.length;
        const height = item.rows.length;
        gridSlots += width * height;
        check3(gridSlots <= 128 && Array.isArray(item.cells) && item.cells.length <= width * height, "grid size");
        if ("empty" in item) check3(item.empty === 0 || item.empty === 1, "empty");
        if ("activeColumn" in item) check3(integer3(item.activeColumn, 0, width - 1), "column");
        const used = /* @__PURE__ */ new Set();
        for (const cell of item.cells) {
          only(cell, ["row", "col", "span", "label", "hint", "tone", "enabled", "badge"]);
          if ("badge" in cell) label(cell.badge, 16, true);
          const span = "span" in cell ? cell.span : 1;
          check3(integer3(cell.row, 0, height - 1) && integer3(cell.col, 0, width - 1) && integer3(span, 1, height - cell.row), "grid position");
          label(cell.label, 80, true);
          if ("hint" in cell) label(cell.hint, 80, true);
          if ("enabled" in cell) check3(cell.enabled === 0 || cell.enabled === 1, "cell enabled");
          if ("tone" in cell) check3(cell.tone === "normal" || cell.tone === "accent" || cell.tone === "urgent", "tone");
          for (let i = 0; i < span; i++) {
            const key = (cell.row + i) * width + cell.col;
            check3(!used.has(key), "grid overlap");
            used.add(key);
          }
        }
        return;
      }
      case "text":
        return only(item, fields3);
      case "record":
        only(item, [...fields3, "detail", "badge", "tone"]);
        if ("detail" in item) label(item.detail, 256, true);
        if ("badge" in item) label(item.badge, 256, true);
        if ("tone" in item) check3(item.tone === "normal" || item.tone === "urgent", "tone");
        return;
      case "metrics":
        only(item, ["id", "type", "label", "labels", "values"]);
        for (const name of list(item.labels, 3)) label(name, 16);
        for (const value of list(item.values, 3)) label(value, 24);
        return check3(item.labels.length >= 2 && item.labels.length === item.values.length, "metrics");
      case "button":
        return only(item, interactive);
      case "progress":
        only(item, [...fields3, "value"]);
        return check3(Number.isInteger(item.value) && item.value >= 0 && item.value <= 100, "progress");
      case "toggle":
        only(item, [...interactive, "checked"]);
        return check3(item.checked === 0 || item.checked === 1, "checked");
      case "menu":
      case "choice":
      case "tabs":
        only(item, [...interactive, "options", "selected"]);
        for (const option of list(item.options, item.type === "menu" ? 20 : 4)) label(option, item.type === "menu" ? 48 : 16);
        check3(item.options.length >= (item.type === "menu" ? 1 : 2) && new Set(item.options).size === item.options.length, "options");
        return check3(
          Number.isInteger(item.selected) && item.selected >= 0 && item.selected < item.options.length,
          "selected option"
        );
      default:
        throw new TypeError("Unknown page node");
    }
  }
  if (frame.op === "render") {
    only(frame, ["op", "sections", "state", "back", "title", "actions"]);
    if ("title" in frame) label(frame.title, 24);
    if ("back" in frame) check3(frame.back === 1, "back");
    for (const section2 of list(frame.sections, 32)) {
      only(section2, ["id", "title", "nodes"]);
      unique(section2.id);
      label(section2.title, 40, true);
      list(section2.nodes, 16).forEach(node);
    }
    if ("actions" in frame) {
      const actions = list(frame.actions, 2);
      check3(new Set(actions).size === actions.length, "unique actions");
      const nodes = frame.sections.flatMap((section2) => section2.nodes);
      for (const id2 of actions) {
        const item = nodes.find((candidate) => candidate.id === id2);
        check3(item !== void 0 && (item.type === "button" && item.label.length <= 6 || actions.length === 1 && item.type === "menu" && item.label.length <= 12), "action");
      }
    }
  } else {
    check3(frame.op === "patch" && !requireRender, "patch");
    only(frame, ["op", "changes", "state"]);
    list(frame.changes, 96).forEach(node);
  }
}
function definePage(page) {
  return async function invoke2(input, exchange) {
    const service = definePlugin({
      activate: page.activate,
      deactivate: page.deactivate,
      call: page.call,
      trial: page.trial,
      overview: page.overview,
      reminders: page.reminders,
      async run(context) {
        const event = readEvent(input.payload);
        const frame2 = JSON.stringify(await page.render(context, event));
        checkFrame(frame2, event.target === "" || hostUpdate(event.target));
        return frame2;
      }
    });
    if (input.kind === "call" || input.kind === "trial" || input.kind === "subscription") {
      return service({ ...input, kind: input.kind }, exchange);
    }
    if (input.kind !== "page" || input.capability !== "") throw new ServiceError("unsupported_service");
    const frame = await service({ ...input, kind: "run" }, exchange);
    const ack = JSON.parse(exchange(frame));
    if (!ack || typeof ack !== "object" || !("ok" in ack)) throw new ServiceError("invalid_reply");
    if (ack.ok === false && "error" in ack && typeof ack.error === "string") throw new ServiceError(ack.error);
    if (ack.ok !== true || !("value" in ack) || ack.value !== null) throw new ServiceError("invalid_reply");
    return "rendered";
  };
}
function preview(service) {
  return async (ctx, capability) => {
    if (capability !== service.capability) throw new ServiceError("unsupported_service");
    const reply3 = await ctx.call(service, { column: "exams", group: 0, offset: 0, refresh: false });
    const count2 = reply3.groups.reduce((sum, group) => sum + group.count, 0);
    return `考试安排 · 共 ${count2} 场${reply3.cached ? " · 本地记录" : ""}`;
  };
}
var groupWindow = 4;
var fieldWindow = 5;
function section(id2, ...nodes) {
  return { id: id2, title: "", nodes };
}
function button(id2, label2, hint) {
  return { id: id2, type: "button", label: label2, hint };
}
function tabs(view, body) {
  return {
    op: "render",
    state: JSON.stringify(view),
    title: "考试与成绩",
    actions: ["refresh"],
    sections: [
      section("categories", {
        id: "column",
        type: "tabs",
        label: "教务记录",
        options: ["考试安排", "成绩"],
        selected: view.column === "exams" ? 0 : 1
      }),
      section("actions", button("refresh", "刷新")),
      ...body
    ]
  };
}
function failure(view) {
  const column = view.column === "exams" ? "考试安排" : "成绩";
  return tabs(view, [section("failure", {
    type: "text",
    id: "message",
    label: "暂时无法读取" + column,
    hint: "请检查网络、校园账号和插件设置中的教务来源与授权，再重试。"
  }, button("retry", "重试"))]);
}
function groupName(group) {
  if ("finished" in group && !group.finished && group.name === "未结束") return "待参加";
  return group.name;
}
function heading(group) {
  if ("finished" in group) {
    return { id: "summary", type: "record", label: groupName(group), badge: `${group.count} 场` };
  }
  const { gpa } = group;
  return {
    id: "summary",
    type: "record",
    label: `${group.name} · ${group.count} 门`,
    badge: "GPA " + (gpa.average || "—"),
    hint: gpa.count ? `计入 ${gpa.count} 门 · ${gpa.credits} 学分` : "暂无可计入的课程"
  };
}
function groupHeader(group, index, open) {
  const nodes = [];
  if (open) {
    nodes.push(heading(group));
    if ("problem" in group && group.problem) {
      nodes.push({
        id: "problem",
        type: "record",
        label: group.count ? "上次记录" : "该学期暂未同步",
        hint: group.problem
      });
    }
  }
  const name = groupName(group);
  const caption = "finished" in group ? `${group.count} 场` : `${group.count} 门 · GPA ${group.gpa.average || "—"}${group.problem ? " · 同步异常" : ""}`;
  nodes.push(button("group_" + index, open ? "收起" : "展开 · " + brief(name), open ? void 0 : caption));
  return section("heading_" + index, ...nodes);
}
function brief(text2) {
  return text2.length > 48 ? text2.slice(0, 47).replace(/[\uD800-\uDBFF]$/, "").trimEnd() + "…" : text2;
}
function summary(row, index) {
  const id2 = "row_" + index;
  if ("time" in row) {
    return {
      type: "record",
      id: id2,
      label: row.title,
      badge: row.type,
      hint: row.time || "考试时间待公布",
      detail: row.place || "考试地点待公布"
    };
  }
  return {
    type: "record",
    id: id2,
    label: row.title,
    badge: row.score || "—",
    tone: row.passed === false ? "urgent" : "normal",
    hint: [
      row.credits && row.credits + " 学分",
      row.converted ? "折算绩点 " + row.converted : row.points && "绩点 " + row.points,
      !row.included && "未计入 GPA"
    ].filter(Boolean).join(" · "),
    detail: [
      brief(row.fields["修读要求"] || ""),
      brief(row.fields["修读方式"] || ""),
      row.passed === null ? "" : row.passed ? "通过" : "未通过"
    ].filter(Boolean).join(" · ")
  };
}
function records(data, group) {
  const body = [];
  if (!group.count) {
    const label2 = "finished" in group ? group.finished ? "暂无已结束的考试" : "暂无待参加的考试" : "暂无已公布成绩";
    if (!("problem" in group && group.problem)) body.push(section("empty_group", { id: "empty", type: "text", label: label2 }));
  }
  data.rows.forEach((row, i) => {
    const nodes = [summary(row, i)];
    if (Object.keys(row.fields).length) nodes.push(button("detail_" + i, "查看明细"));
    body.push(section("course_" + i, ...nodes));
  });
  const end = data.offset + data.rows.length;
  if (data.offset || end < group.count) {
    const nodes = [{ id: "range", type: "text", label: `第 ${data.offset + 1}–${end} 条 · 共 ${group.count} 条` }];
    if (data.offset) nodes.push(button("previous", "上一页"));
    if (end < group.count) nodes.push(button("next", "下一页"));
    body.push(section("paging", ...nodes));
  }
  if ("notes" in group && group.notes?.length) {
    const notes = group.notes.join("　");
    body.push(section("instructions", notes.length <= 256 ? { id: "note", type: "record", label: "考试须知", hint: notes } : button("notes", "考试须知", `查看全部 ${group.notes.length} 条`)));
  }
  return body;
}
function list2(view, data, changed) {
  const body = [];
  const { groups, group, column } = data;
  if (changed) body.push(section("reset", { id: "changed", type: "text", label: "教务记录已变化，请重新选择。" }));
  if (data.warning) body.push(section("notice", {
    id: "warning",
    type: "record",
    label: data.cached ? "正在显示本地记录" : "同步提示",
    hint: data.warning
  }, button("retry", "重试")));
  if (!groups.length) body.push(section("no_records", {
    id: "empty",
    type: "text",
    label: column === "exams" ? "暂无考试安排" : "暂无已公布成绩"
  }));
  const start = group - group % groupWindow;
  if (start) body.push(section("earlier", button("groups_previous", "上一组")));
  groups.slice(start, start + groupWindow).forEach((item, i) => {
    const active = start + i === group && view[column].open;
    body.push(groupHeader(item, start + i, active));
    if (active) body.push(...records(data, item));
  });
  if (start + groupWindow < groups.length) body.push(section("later", button("groups_next", "下一组")));
  const time2 = new Date(data.updatedAt + 8 * 36e5).toISOString().slice(0, 16).replace("T", " ");
  body.push(section("footer", {
    type: "text",
    id: "updated",
    label: (data.cached ? "本地记录" : "教务系统") + " · 更新于 " + time2
  }));
  body[0] = { ...body[0], id: `${body[0].id}_${group}_${data.offset}` };
  return tabs(view, body);
}
function fieldNodes(index, name, value) {
  const nodes = [];
  let rest = value || "—";
  do {
    const part = rest.slice(0, 256).replace(/[\uD800-\uDBFF]$/, "");
    const text2 = part.trim();
    if (text2) nodes.push({ id: `field_${index}_${nodes.length}`, type: "record", label: name, hint: text2 });
    rest = rest.slice(part.length);
  } while (rest);
  return nodes;
}
function detail(view, data) {
  if (!view.detail) return;
  const { row, start } = view.detail;
  const sections = [];
  const notes = row === -1;
  if (notes) {
    const messages = data.column === "exams" && data.groups[data.group]?.notes;
    if (!messages || !messages.length) return;
    sections.push(section("instructions", ...messages.map((label2, i) => ({
      id: "note_" + i,
      type: "record",
      label: label2
    }))));
  } else {
    const selected = data.rows[row];
    if (!selected) return;
    const fields3 = Object.entries(selected.fields);
    if (start >= fields3.length) return;
    sections.push(section(`course_${row}_${start}`, summary(selected, row)));
    const nodes = fields3.slice(start, start + fieldWindow).flatMap(([key, value], i) => fieldNodes(start + i, key, value));
    sections.push(section("fields", ...nodes));
    const actions = [];
    if (start) actions.push(button("fields_previous", "上一页明细"));
    if (start + fieldWindow < fields3.length) actions.push(button("fields_next", "下一页明细"));
    if (actions.length) sections.push(section("more_fields", ...actions));
  }
  sections.push(section("close", button("back", notes ? "返回考试安排" : "收起明细")));
  return {
    op: "render",
    title: notes ? "考试须知" : data.column === "exams" ? "考试明细" : "成绩明细",
    back: 1,
    state: JSON.stringify(view),
    sections
  };
}
function initial(group = 0) {
  return { group, offset: 0, open: true, sizes: "", returned: 0, total: 0, groups: 0, stamp: 0 };
}
var NavigationError = class extends TypeError {
};
function check4(ok) {
  if (!ok) throw new NavigationError("Invalid academic navigation");
}
function navigate({ target, value, state }) {
  if (!state) {
    check4(target === "" || target === "@refresh" || target === "@tick");
    return { column: "exams", exams: initial(), grades: initial() };
  }
  const view = JSON.parse(state);
  const column = view.column;
  check4(column === "exams" || column === "grades");
  const cursor = view[column];
  if (target === "@tick") return view;
  if (target === "@refresh" || target === "refresh" || target === "retry" || target === "@back" || target === "back") {
    delete view.detail;
    return view;
  }
  if (view.detail) {
    const next = target === "fields_next";
    check4(next || target === "fields_previous" && view.detail.start > 0);
    view.detail.start += next ? fieldWindow : -fieldWindow;
    return view;
  }
  if (target === "column") {
    check4(value === "0" || value === "1");
    view.column = value === "0" ? "exams" : "grades";
    return view;
  }
  const group = /^group_(\d+)$/.exec(target);
  if (group || target === "groups_previous" || target === "groups_next") {
    const window = cursor.group - cursor.group % groupWindow;
    const index = group ? Number(group[1]) : window + (target === "groups_next" ? groupWindow : -groupWindow);
    check4(index >= 0 && index < cursor.groups);
    if (index === cursor.group) cursor.open = !cursor.open;
    else view[column] = initial(index);
    return view;
  }
  check4(cursor.open);
  if (target === "next") {
    check4(cursor.returned > 0 && cursor.offset + cursor.returned < cursor.total);
    cursor.sizes = (cursor.sizes + cursor.returned).slice(-512);
    cursor.offset += cursor.returned;
  } else if (target === "previous") {
    check4(cursor.offset > 0);
    cursor.offset -= Number(cursor.sizes.slice(-1)) || 1;
    cursor.sizes = cursor.sizes.slice(0, -1);
  } else if (target === "notes") {
    check4(column === "exams");
    view.detail = { row: -1, start: 0 };
  } else {
    const match = /^detail_(\d+)$/.exec(target);
    check4(match && Number(match[1]) < cursor.returned);
    view.detail = { row: Number(match[1]), start: 0 };
  }
  return view;
}
async function render(ctx, event) {
  const view = navigate(event);
  const { column } = view;
  const cursor = view[column];
  const refresh = ["refresh", "@refresh", "retry"].includes(event.target);
  let data;
  try {
    const query = { column, group: cursor.group, offset: cursor.offset, refresh };
    data = await ctx.call(academicRecords, query);
    if (data.column === "exams" && !cursor.groups && !cursor.stamp && !data.group && (event.target === "" || event.target === "retry" || event.target === "column") && !data.groups[0]?.count && !data.warning) {
      const first = data.groups.findIndex((item) => item.count > 0);
      if (first > 0) data = await ctx.call(academicRecords, { ...query, group: first, refresh: false });
    }
  } catch (error) {
    if (!(error instanceof ServiceError || error instanceof SyntaxError || error instanceof TypeError)) throw error;
    delete view.detail;
    return failure(view);
  }
  const changed = !!cursor.stamp && (cursor.stamp !== data.updatedAt || cursor.group !== data.group || cursor.offset !== data.offset);
  view[column] = {
    group: data.group,
    offset: data.offset,
    open: cursor.open,
    sizes: changed ? "" : cursor.sizes,
    returned: data.rows.length,
    total: data.groups[data.group]?.count ?? 0,
    groups: data.groups.length,
    stamp: data.updatedAt
  };
  if (view.detail && !changed) {
    const frame = detail(view, data);
    if (frame) return frame;
  }
  const reset = !!view.detail || changed && !refresh;
  delete view.detail;
  return list2(view, data, reset);
}
var invoke = definePage({ render, trial: preview(academicRecords) });
export {
  invoke
};
