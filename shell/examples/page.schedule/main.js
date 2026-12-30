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
  const request4 = JSON.parse(payload);
  if (!fields2(request4, allowed) || !time(request4.now) || JSON.stringify(request4) !== payload) {
    throw new TypeError("Invalid subscription request");
  }
  return { now: request4.now, fields: request4 };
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
function encodeReminders(list2, now) {
  const { text: text2, value } = serialized(list2);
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
function encodeOverview(card2) {
  const { text: text2, value } = serialized(card2);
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
  async function send(request4) {
    if (isSubscription(request4.capability)) throw new ServiceError("unsupported_service");
    if (trial && (request4.capability !== trial.capability || request4.op !== "sources" && request4.op !== "call")) {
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
      async read(request4) {
        const query = chaoxingRecords.request(request4);
        const text2 = await send({ op: "chaoxing", ...query, offset: String(query.offset) });
        return text2 === null ? null : decodeSnapshot(query, text2);
      }
    },
    call: (service, request4, options) => call(service, request4, void 0, options),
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
    async callSource(service, source, request4, options) {
      if (!isSource(source)) throw new ServiceError("invalid_source");
      return call(service, request4, source, options);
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
        const request4 = readReminderRequest(input.payload);
        return encodeReminders(await plugin.reminders(ctx, request4), request4.now);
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
function check2(ok, field) {
  if (!ok) throw new TypeError(`Invalid page ${field}`);
}
var id = /^[a-z][a-z0-9_-]{0,31}$/;
function checkState(state) {
  check2(typeof state === "string" && state.length <= 2048 && !hidden.test(state) && utf8Size(state) <= 2048, "state");
}
function only(value, keys) {
  check2(Object.keys(value).every((key) => keys.includes(key)), "fields");
}
function hostUpdate(target) {
  return target === "@tick" || target === "@refresh" || target === "@back";
}
function readEvent(payload) {
  const event = JSON.parse(payload);
  only(event, ["state", "target", "value"]);
  checkState(event.state);
  check2(typeof event.target === "string" && typeof event.value === "string", "event");
  if (event.target === "") check2(event.state === "" && event.value === "", "initial event");
  else if (hostUpdate(event.target)) check2(event.value === "", "host event");
  else {
    check2(id.test(event.target), "event target");
    if (event.value.startsWith("[")) {
      check2(utf8Size(event.value) <= 1536, "form event size");
      let values2;
      try {
        values2 = JSON.parse(event.value);
      } catch {
        throw new TypeError("Invalid form event");
      }
      check2(Array.isArray(values2) && values2.length > 0 && values2.length <= 8 && values2.every((value) => isLabel(value, 96, true)), "form event");
    } else check2(/^(?:[0-9]|[12][0-9]|30|previous|next|open|(?:[0-9]|1[0-5]),[0-6])?$/.test(event.value), "event");
  }
  return Object.freeze(event);
}
function label(value, max, optional = false) {
  check2(isLabel(value, max, optional), "label");
}
function list(items, max) {
  check2(Array.isArray(items) && items.length >= 1 && items.length <= max, "list size");
  return items;
}
function integer2(value, min, max) {
  return Number.isInteger(value) && value >= min && value <= max;
}
function checkFrame(raw, requireRender) {
  check2(raw.length <= 16384 && utf8Size(raw) <= 16384, "frame size");
  const fields5 = ["id", "type", "label", "hint"];
  const interactive = [...fields5, "enabled"];
  const frame2 = JSON.parse(raw);
  checkState(frame2.state);
  const ids = /* @__PURE__ */ new Set();
  let count2 = 0;
  let gridSlots = 0;
  function unique(key) {
    check2(typeof key === "string" && id.test(key) && !ids.has(key), "id");
    ids.add(key);
  }
  function node(item) {
    check2(++count2 <= 96, "node count");
    unique(item.id);
    label(item.label, item.type === "record" ? 256 : 64);
    if ("hint" in item) label(item.hint, item.type === "record" ? 256 : 160, true);
    if ("enabled" in item) check2(item.enabled === 0 || item.enabled === 1, "enabled");
    switch (item.type) {
      case "pager":
        only(item, [...fields5, "index", "count"]);
        return check2(integer2(item.count, 1, 30) && integer2(item.index, 1, item.count), "pager");
      case "calendar": {
        only(item, ["id", "type", "label", "start", "selected", "counts"]);
        check2(typeof item.start === "string" && /^\d{4}-\d{2}-\d{2}$/.test(item.start) && !item.start.startsWith("0000"), "calendar start");
        const start = /* @__PURE__ */ new Date(item.start + "T00:00:00Z");
        check2(start.getUTCDay() === 1 && start.toISOString().slice(0, 10) === item.start, "calendar monday");
        for (const row of list(item.counts, 30)) {
          check2(
            typeof row === "string" && (row === "" || /^(?:0|[1-9]\d?)(?:,(?:0|[1-9]\d?)){6}$/.test(row)),
            "daily counts"
          );
        }
        return check2(integer2(item.selected, 1, item.counts.length), "calendar selection");
      }
      case "form":
        only(item, ["id", "type", "label", "fields", "submit"]);
        label(item.submit, 24);
        for (const field of list(item.fields, 8)) {
          only(field, ["label", "value", "max"]);
          label(field.label, 24);
          check2(integer2(field.max, 1, 96), "field length");
          label(field.value, field.max, true);
        }
        return;
      case "grid": {
        only(item, ["id", "type", "label", "columns", "rows", "cells", "activeColumn", "empty", "presentation"]);
        if ("presentation" in item) check2(item.presentation === "timetable", "presentation");
        for (const name of list(item.columns, 7)) label(name, 16, true);
        for (const name of list(item.rows, 16)) label(name, 16, true);
        const width = item.columns.length;
        const height = item.rows.length;
        gridSlots += width * height;
        check2(gridSlots <= 128 && Array.isArray(item.cells) && item.cells.length <= width * height, "grid size");
        if ("empty" in item) check2(item.empty === 0 || item.empty === 1, "empty");
        if ("activeColumn" in item) check2(integer2(item.activeColumn, 0, width - 1), "column");
        const used = /* @__PURE__ */ new Set();
        for (const cell of item.cells) {
          only(cell, ["row", "col", "span", "label", "hint", "tone", "enabled", "badge"]);
          if ("badge" in cell) label(cell.badge, 16, true);
          const span = "span" in cell ? cell.span : 1;
          check2(integer2(cell.row, 0, height - 1) && integer2(cell.col, 0, width - 1) && integer2(span, 1, height - cell.row), "grid position");
          label(cell.label, 80, true);
          if ("hint" in cell) label(cell.hint, 80, true);
          if ("enabled" in cell) check2(cell.enabled === 0 || cell.enabled === 1, "cell enabled");
          if ("tone" in cell) check2(cell.tone === "normal" || cell.tone === "accent" || cell.tone === "urgent", "tone");
          for (let i = 0; i < span; i++) {
            const key = (cell.row + i) * width + cell.col;
            check2(!used.has(key), "grid overlap");
            used.add(key);
          }
        }
        return;
      }
      case "text":
        return only(item, fields5);
      case "record":
        only(item, [...fields5, "detail", "badge", "tone"]);
        if ("detail" in item) label(item.detail, 256, true);
        if ("badge" in item) label(item.badge, 256, true);
        if ("tone" in item) check2(item.tone === "normal" || item.tone === "urgent", "tone");
        return;
      case "metrics":
        only(item, ["id", "type", "label", "labels", "values"]);
        for (const name of list(item.labels, 3)) label(name, 16);
        for (const value of list(item.values, 3)) label(value, 24);
        return check2(item.labels.length >= 2 && item.labels.length === item.values.length, "metrics");
      case "button":
        return only(item, interactive);
      case "progress":
        only(item, [...fields5, "value"]);
        return check2(Number.isInteger(item.value) && item.value >= 0 && item.value <= 100, "progress");
      case "toggle":
        only(item, [...interactive, "checked"]);
        return check2(item.checked === 0 || item.checked === 1, "checked");
      case "menu":
      case "choice":
      case "tabs":
        only(item, [...interactive, "options", "selected"]);
        for (const option of list(item.options, item.type === "menu" ? 20 : 4)) label(option, item.type === "menu" ? 48 : 16);
        check2(item.options.length >= (item.type === "menu" ? 1 : 2) && new Set(item.options).size === item.options.length, "options");
        return check2(
          Number.isInteger(item.selected) && item.selected >= 0 && item.selected < item.options.length,
          "selected option"
        );
      default:
        throw new TypeError("Unknown page node");
    }
  }
  if (frame2.op === "render") {
    only(frame2, ["op", "sections", "state", "back", "title", "actions"]);
    if ("title" in frame2) label(frame2.title, 24);
    if ("back" in frame2) check2(frame2.back === 1, "back");
    for (const section2 of list(frame2.sections, 32)) {
      only(section2, ["id", "title", "nodes"]);
      unique(section2.id);
      label(section2.title, 40, true);
      list(section2.nodes, 16).forEach(node);
    }
    if ("actions" in frame2) {
      const actions = list(frame2.actions, 2);
      check2(new Set(actions).size === actions.length, "unique actions");
      const nodes = frame2.sections.flatMap((section2) => section2.nodes);
      for (const id2 of actions) {
        const item = nodes.find((candidate) => candidate.id === id2);
        check2(item !== void 0 && (item.type === "button" && item.label.length <= 6 || actions.length === 1 && item.type === "menu" && item.label.length <= 12), "action");
      }
    }
  } else {
    check2(frame2.op === "patch" && !requireRender, "patch");
    only(frame2, ["op", "changes", "state"]);
    list(frame2.changes, 96).forEach(node);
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
        const frame3 = JSON.stringify(await page.render(context, event));
        checkFrame(frame3, event.target === "" || hostUpdate(event.target));
        return frame3;
      }
    });
    if (input.kind === "call" || input.kind === "trial" || input.kind === "subscription") {
      return service({ ...input, kind: input.kind }, exchange);
    }
    if (input.kind !== "page" || input.capability !== "") throw new ServiceError("unsupported_service");
    const frame2 = await service({ ...input, kind: "run" }, exchange);
    const ack = JSON.parse(exchange(frame2));
    if (!ack || typeof ack !== "object" || !("ok" in ack)) throw new ServiceError("invalid_reply");
    if (ack.ok === false && "error" in ack && typeof ack.error === "string") throw new ServiceError(ack.error);
    if (ack.ok !== true || !("value" in ack) || ack.value !== null) throw new ServiceError("invalid_reply");
    return "rendered";
  };
}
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
var MAX_WEEKLY_COURSES = 35;
var MAX_SCHEDULE_REPLY_BYTES = 12 * 1024;
function check3(ok) {
  if (!ok) throw new TypeError("Invalid weekly schedule");
}
function fields3(value, keys) {
  check3(value !== null && typeof value === "object" && !Array.isArray(value) && Object.keys(value).length === keys.length && keys.every((key) => Object.prototype.hasOwnProperty.call(value, key)));
}
function integer3(value, max) {
  check3(typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= max);
  return value;
}
function request2(value) {
  const query = value;
  const keys = ["week"];
  if (query?.term !== void 0) {
    keys.push("term");
    check3(isLabel(query.term, 48));
  }
  if (query?.refresh !== void 0) {
    keys.push("refresh");
    check3(typeof query.refresh === "boolean");
  }
  fields3(value, keys);
  integer3(query.week, 30);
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
  const { id: id2, name, teacher, room } = value;
  check3(isLabel(id2, 48) && isLabel(name, 80) && isLabel(teacher, 48, true) && isLabel(room, 48, true));
  const first = integer3(value.first, 16);
  const last = integer3(value.last, 16);
  check3(first <= last);
  const base = { id: id2, name, teacher, room, day: integer3(value.day, 7), first, last };
  if ("startTime" in value) {
    const { startTime, endTime } = value;
    check3(validCourseTime(startTime) && validCourseTime(endTime) && startTime < endTime);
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
  check3(isLabel(term, 48));
  check3(typeof start === "string" && /^\d{4}-\d{2}-\d{2}$/.test(start) && !start.startsWith("0000"));
  const monday2 = /* @__PURE__ */ new Date(start + "T00:00:00Z");
  check3(monday2.getUTCDay() === 1 && monday2.toISOString().slice(0, 10) === start);
  const weeks = integer3(value.weeks, 30);
  const week = integer3(value.week, weeks);
  if (query) check3(week === query.week);
  check3(Array.isArray(value.courses) && value.courses.length <= MAX_WEEKLY_COURSES);
  const courses = Array.from(value.courses, course2);
  check3(new Set(courses.map((item) => item.id)).size === courses.length);
  if (query?.term !== void 0) check3(query.term === term);
  const { terms, counts, catalog, updatedAt } = metadata;
  if (updatedAt !== void 0) integer3(updatedAt, 253402300799999);
  if (catalog !== void 0) {
    check3(Array.isArray(catalog) && catalog.length <= 100 && catalog.every((name) => isLabel(name, 80)) && new Set(catalog).size === catalog.length);
  }
  if (terms !== void 0) {
    check3(Array.isArray(terms) && terms.length >= 1 && terms.length <= 20 && terms.includes(term) && terms.every((name) => isLabel(name, 48)) && new Set(terms).size === terms.length);
  }
  if (counts !== void 0) {
    check3(Array.isArray(counts) && counts.length === weeks);
    for (const row of counts) {
      check3(Array.isArray(row) && row.length === 7);
      for (const count2 of row) check3(Number.isInteger(count2) && count2 >= 0 && count2 <= 99);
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
  check3(utf8Size(JSON.stringify(result)) <= MAX_SCHEDULE_REPLY_BYTES);
  return result;
}
var scheduleService = {
  capability: "schedule.service@1",
  request: request2,
  reply: reply2
};
function check4(value) {
  if (!value) throw new TypeError("Invalid schedule workspace data");
}
function label2(value, limit, optional = false) {
  check4(typeof value === "string" && (optional || value.length > 0) && value.length <= limit && value.trim() === value && !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value));
}
function fields4(value, names) {
  check4(value !== null && typeof value === "object" && !Array.isArray(value) && Object.keys(value).every((key) => names.includes(key)));
}
function integer4(value, max, min = 1) {
  check4(typeof value === "number" && Number.isInteger(value) && value >= min && value <= max);
}
function slot(value) {
  integer4(value.day, 7);
  integer4(value.first, 16);
  integer4(value.last, 16, value.first);
}
function checkRule(rule, stored) {
  const keys = ["kind", "weeks", "id", "target", "course"];
  if (stored) keys.push("enabled", "day", "first", "last", "targetRoom", "targetTeacher", "targetStartTime", "targetEndTime");
  else keys.push("targetName");
  fields4(rule, keys);
  const { kind, weeks, id: id2, course: course3, target } = rule;
  check4(["add", "edit", "editAll", "hide", "hideAll"].includes(kind));
  const all = kind === "hideAll" || kind === "editAll";
  check4(Array.isArray(weeks) && (all ? weeks.length === 0 : weeks.length > 0) && weeks.length <= 30);
  for (const week of weeks) integer4(week, 30);
  check4(new Set(weeks).size === weeks.length);
  if (stored || id2 !== void 0) label2(id2, 32);
  if (!stored && "targetName" in rule) {
    check4(all && id2 === void 0 && target === void 0);
    label2(rule.targetName, 80);
  } else if (kind === "add" || !stored && id2 !== void 0) check4(target === void 0);
  else label2(target, stored ? 80 : 48);
  if (stored) {
    check4("enabled" in rule && typeof rule.enabled === "boolean");
    if (kind !== "add" && !all) {
      slot(rule);
      label2(rule.targetRoom, 48, true);
      label2(rule.targetTeacher, 48, true);
      if (rule.targetStartTime !== void 0 || rule.targetEndTime !== void 0) {
        check4(validCourseTime(rule.targetStartTime) && validCourseTime(rule.targetEndTime) && rule.targetStartTime < rule.targetEndTime);
      }
    } else {
      check4(rule.day === void 0 && rule.first === void 0 && rule.last === void 0);
      check4(rule.targetRoom === void 0 && rule.targetTeacher === void 0);
      check4(rule.targetStartTime === void 0 && rule.targetEndTime === void 0);
    }
  }
  if (kind === "hide" || kind === "hideAll") check4(course3 === void 0);
  else {
    check4(course3);
    fields4(course3, ["name", "teacher", "room", "day", "first", "last"]);
    label2(course3.name, 80);
    label2(course3.teacher, 48, true);
    label2(course3.room, 48, true);
    slot(course3);
  }
}
function request3(value) {
  const query = value;
  const keys = ["op", "week"];
  if (query?.term !== void 0) {
    label2(query.term, 48);
    keys.push("term");
  }
  if (query?.op === "week") {
    keys.push("refresh");
    check4(query.refresh === void 0 || typeof query.refresh === "boolean");
  } else if (query?.op === "catalog") {
    keys.push("offset");
    integer4(query.offset, 300, 0);
  } else if (query?.op === "save" || query?.op === "delete" || query?.op === "toggle") {
    keys.push("version", query.op === "save" ? "rule" : "id");
    label2(query.version, 64);
    if (query.op === "save") checkRule(query.rule, false);
    else label2(query.id, 32);
  } else check4(query?.op === "rules" || query?.op === "calendar");
  fields4(query, keys);
  integer4(query.week, 30);
  return query;
}
function checkRules(rules2) {
  check4(Array.isArray(rules2) && rules2.length <= 12);
  for (const rule of rules2) checkRule(rule, true);
  check4(new Set(rules2.map((rule) => rule.id)).size === rules2.length);
}
function reply3(value, query) {
  const data = value;
  const op = query?.op;
  if (data?.op === "error") {
    fields4(data, ["op", "message"]);
    label2(data.message, 100);
  } else if (data?.op === "saved") {
    fields4(data, ["op"]);
    check4(!query || op === "save" || op === "toggle" || op === "delete");
  } else {
    check4(!query || data?.op === op);
    if (data?.op === "week") {
      fields4(data, ["op", "data", "version", "cache", "custom"]);
      const row = scheduleService.reply(data.data, query);
      label2(data.version, 64);
      check4(typeof data.cache === "boolean");
      fields4(data.custom, row.courses.map((c) => c.id));
      for (const key of Object.values(data.custom)) label2(key, 32);
    } else if (data?.op === "catalog") {
      fields4(data, ["op", "version", "names", "offset", "total"]);
      label2(data.version, 64);
      integer4(data.total, 300, 0);
      integer4(data.offset, data.total, 0);
      if (query?.op === "catalog") check4(data.offset === query.offset);
      check4(Array.isArray(data.names) && data.names.length <= 12 && data.offset + data.names.length <= data.total && (data.names.length || data.offset === data.total));
      check4(new Set(data.names).size === data.names.length);
      for (const name of data.names) label2(name, 80);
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
      check4(Array.isArray(counts) && counts.length === weeks);
      for (const row of counts) {
        if (row === null) continue;
        check4(Array.isArray(row) && row.length === 7);
        for (const day of row) integer4(day, MAX_WEEKLY_COURSES, 0);
        check4(row.reduce((x, y) => x + y, 0) <= MAX_WEEKLY_COURSES);
      }
    } else {
      check4(data?.op === "rules");
      fields4(data, ["op", "version", "weeks", "rules"]);
      integer4(data.weeks, 30, query?.week);
      label2(data.version, 64);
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
function current({ week, weeks, version, start, term }) {
  return { week, weeks, version, start, term };
}
var NavigationError = class extends TypeError {
};
function check5(ok) {
  if (!ok) throw new NavigationError("Invalid schedule navigation");
}
function shorten(text2, limit = 64) {
  return text2.length <= limit ? text2 : text2.slice(0, limit - 1).replace(/[\uD800-\uDBFF]$/, "").trimEnd() + "…";
}
function section(id2, title2, ...nodes) {
  return { id: id2, title: title2, nodes };
}
function button(id2, label3, hint = "") {
  return { id: id2, type: "button", label: shorten(label3), hint: shorten(hint, 160) };
}
function frame(view, ...sections) {
  const nested = view.screen !== "week" && view.screen !== "failure";
  const [first, ...others] = sections;
  const title2 = nested ? first.title : "课表";
  return {
    op: "render",
    title: title2,
    state: JSON.stringify(view),
    sections: [{ ...first, title: "" }, ...others],
    ...nested ? { back: 1 } : {}
  };
}
var days = Array.from("一二三四五六日", (day) => "周" + day);
var dayMs = 864e5;
var campusOffset = 8 * 36e5;
var midnight = (date2) => Date.parse(date2 + "T00:00:00Z");
var monday = (start, week) => midnight(start) + (week - 1) * 7 * dayMs;
function date(value) {
  const d = new Date(value);
  return `${d.getUTCMonth() + 1}/${d.getUTCDate()}`;
}
function semester(term) {
  const match = /^(\d{4})-(\d{4})学年第([12])学期$/.exec(term);
  if (!match) return { short: term, long: term, year: term };
  const [, first, last, n] = match;
  const now = new Date(campusDay());
  const currentYear = now.getUTCFullYear() - (now.getUTCMonth() < 8 ? 1 : 0);
  const short = n === "1" ? "第一学期" : "第二学期";
  const years = `${first}–${last}`;
  return { short, year: years + " 学年", long: currentYear === Number(first) ? short : years + " " + short };
}
function coordinates(value) {
  check5(/^(?:[0-9]|1[0-5]),[0-6]$/.test(value));
  return [Number(value.split(",")[0]), Number(value.slice(-1))];
}
function weekState({ data: { week, weeks, start, term, terms }, version }) {
  return { week, weeks, version, start, ...terms && { term } };
}
function campusDay(now = Date.now()) {
  return Math.floor((now + campusOffset) / dayMs) * dayMs;
}
function currentWeek(start, weeks) {
  const week = Math.floor((campusDay() - midnight(start)) / (7 * dayMs)) + 1;
  return week >= 1 && week <= weeks ? week : 1;
}
function groups(data, col) {
  const blocks = [];
  for (const item of data.courses.filter((course3) => course3.day === col + 1).sort(chronological)) {
    const prior = blocks[blocks.length - 1];
    if (prior && item.first <= prior.last) {
      prior.last = Math.max(prior.last, item.last);
      prior.courses.push(item);
    } else blocks.push({ first: item.first, last: item.last, courses: [item] });
  }
  return blocks;
}
function cells({ data, custom }) {
  return days.flatMap((_, col) => groups(data, col).map(({ first, last, courses }) => {
    const [{ name, room, id: id2 }] = courses;
    const badge = courses.length > 1 ? `共${courses.length}门` : Object.prototype.hasOwnProperty.call(custom, id2) ? "自定义" : unusualTime(courses[0]) ? courses[0].startTime : "";
    return {
      row: first - 1,
      col,
      span: last - first + 1,
      label: name,
      hint: room.slice(room.lastIndexOf(" ") + 1),
      ...badge && { badge },
      tone: "accent"
    };
  }));
}
function freshness({ data, cache }) {
  if (data.updatedAt === void 0) return cache ? "正在显示本地缓存" : "";
  const updated = new Date(data.updatedAt);
  const two = (n) => String(n).padStart(2, "0");
  const date2 = two(updated.getMonth() + 1) + "-" + two(updated.getDate());
  const time2 = two(updated.getHours()) + ":" + two(updated.getMinutes());
  return (cache ? "本地缓存 · " : "") + "更新于 " + date2 + " " + time2;
}
function weekly(reply4, notice = "") {
  const { term, start, week, weeks, courses } = reply4.data;
  const feedback = notice || freshness(reply4);
  const first = monday(start, week);
  const currentDay = (campusDay() - first) / dayMs;
  const rows = Array.from({ length: Math.max(times.length, ...courses.map((c) => c.last)) }, (_, i) => times[i] ?? "");
  const pager = {
    id: "week",
    type: "pager",
    index: week,
    count: weeks,
    label: `第 ${week} 周`,
    hint: `${semester(term).long} · ${date(first)} - ${date(first + 6 * dayMs)}`
  };
  const grid = {
    id: "grid",
    type: "grid",
    presentation: "timetable",
    label: "周课表",
    rows,
    cells: cells(reply4),
    columns: days.map((day, col) => `${currentDay === col ? "今天" : day} / ${date(first + col * dayMs)}`),
    ...currentDay >= 0 && currentDay < 7 ? { activeColumn: currentDay } : {}
  };
  return {
    ...frame(
      { ...weekState(reply4), screen: "week" },
      section("toolbar", "", button("refresh", "刷新", reply4.cache ? "已读取缓存" : "已读取来源"), button("rules", "规则")),
      ...feedback ? [section("feedback", "", { id: "notice", type: "text", label: shorten(feedback) })] : [],
      section("week_view", "", pager, grid)
    ),
    actions: ["refresh", "rules"]
  };
}
var conflictPageSize = 20;
function occupied(reply4, row, col, selected, offset = 0) {
  const list2 = groups(reply4.data, col).find((block) => block.first <= row + 1 && block.last >= row + 1)?.courses ?? [];
  const state = weekState(reply4);
  if (selected === void 0 && list2.length > 1) {
    check5(Number.isInteger(offset) && offset >= 0 && offset < list2.length && offset % conflictPageSize === 0);
    const end = offset + conflictPageSize;
    return frame(
      { ...state, screen: "conflicts", row, col, offset },
      section(
        "conflict_view",
        "课程详情",
        { id: "clashes", type: "text", label: `${days[col]}第 ${row + 1} 节 · 共 ${list2.length} 门课` },
        button("back", "返回周课表")
      ),
      ...list2.slice(offset, end).map((entry, i) => section(
        "option_" + (i + offset),
        "",
        button("pick_" + (i + offset), entry.name, [period(entry), entry.room, entry.teacher].filter(Boolean).join(" · "))
      )),
      ...list2.length > conflictPageSize ? [section(
        "paging",
        "",
        ...offset ? [button("previous_conflicts", "上一页")] : [],
        ...end < list2.length ? [button("next_conflicts", "下一页")] : []
      )] : []
    );
  }
  if (selected !== void 0) check5(Number.isInteger(selected) && selected >= 0 && selected < list2.length);
  const lesson = list2[selected ?? 0];
  if (!lesson) return;
  const custom = Object.prototype.hasOwnProperty.call(reply4.custom, lesson.id) ? reply4.custom[lesson.id] : void 0;
  return detail({ ...state, screen: "detail", lesson, custom, conflict: selected === void 0 ? void 0 : { row, col, offset } });
}
function detail(view) {
  const { lesson, custom, week, start } = view;
  const { day, first, last } = lesson;
  const dateLabel2 = start ? new Date(monday(start, week) + (day - 1) * dayMs).toISOString().slice(0, 10) : "";
  const slot2 = first === last ? `第${first}节` : `第${first}–${last}节`;
  const time2 = timeRange(lesson).replace("-", " – ");
  const actions = custom ? [button("manage_custom", "编辑自定义课程", "修改信息、时间或周次，或停用、删除这条规则")] : [
    button("edit", "编辑本次课程", `第${week}周 · ${days[day - 1]} · ${slot2}`),
    button("edit_all", "编辑整门课程", "本学期全部同名课程"),
    button("hide", "仅隐藏这一次"),
    button("hide_all", "隐藏整门课程")
  ];
  const info = [
    {
      id: "lesson",
      type: "record",
      label: lesson.name,
      hint: [dateLabel2, days[day - 1], `第${week}周`].filter(Boolean).join(" · ")
    },
    { id: "time", type: "text", label: "上课时间", hint: [slot2, time2].filter(Boolean).join("   ") },
    { id: "room", type: "text", label: "上课地点", hint: lesson.room || "未填写" }
  ];
  if (lesson.teacher) info.push({ id: "teacher", type: "text", label: "教师", hint: lesson.teacher });
  return {
    op: "render",
    title: "课程详情",
    back: 1,
    state: JSON.stringify(view),
    sections: [
      section("detail_view", custom ? "自定义课程" : view.term ? "教务课程" : "课程信息", ...info),
      section("actions", "快捷操作", ...actions, button("overlap", "在该时段添加课程"))
    ]
  };
}
function calendar(view, data, notice = "") {
  const { term, start, weeks, counts, terms } = data;
  const { short, year } = semester(term);
  const options = terms ?? [term];
  const menu = { id: "term", type: "menu", label: shorten(short, 12), options, selected: options.indexOf(term) };
  const selection = start === view.start && view.week <= weeks ? view.week : currentWeek(start, weeks);
  const node = {
    id: "calendar",
    type: "calendar",
    label: `${year} · 共 ${weeks} 周`,
    selected: selection,
    start,
    counts: counts.map((row) => row ? row.join(",") : "")
  };
  const state = { ...current(view), week: selection, weeks, start, term: terms ? term : void 0 };
  return {
    ...frame(
      { ...state, screen: "calendar" },
      section("calendar_view", "教学日历", node),
      ...notice ? [section("feedback", "", { id: "notice", type: "text", label: shorten(notice) })] : [],
      section("toolbar", "", menu)
    ),
    actions: ["term"]
  };
}
var titles = {
  add: "自定义课程",
  hide: "按周隐藏",
  hideAll: "隐藏整门课程",
  edit: "按周修改",
  editAll: "修改整门课程"
};
var scope = (rule) => rule.weeks.length === 0 ? "全学期" : "第 " + rule.weeks.join("、") + " 周";
var description = (rule) => rule.target || rule.course.name;
function when(rule) {
  const position = rule.kind === "add" ? rule.course : rule;
  if (!position?.day) return scope(rule);
  const { day, first, last } = position;
  return `${period({ day, first, last, startTime: rule.targetStartTime, endTime: rule.targetEndTime })} · ${scope(rule)}`;
}
function rules(view, reply4, notice = "", choices) {
  const title2 = view.term ? semester(view.term).short : "本学期";
  const state = {
    ...current(view),
    weeks: reply4.weeks,
    version: reply4.version,
    screen: "rules",
    ruleIds: reply4.rules.map((item) => item.id),
    offset: choices?.offset
  };
  const create = [
    button("add", "添加自定义课程", "也可以点击课表空格，自动带入时间"),
    button("pick", "按课程设置", choices ? "收起课程列表" : "隐藏或修改本学期的同名课程")
  ];
  if (notice) create.unshift({ id: "notice", type: "text", label: shorten(notice) });
  const enabled = reply4.rules.filter((item) => item.enabled).length;
  const hint = `本学期 · 已启用 ${enabled} / ${reply4.rules.length}`;
  const sections = [section("rules_view", shorten(title2 + " · 添加规则", 40), ...create)];
  if (choices) {
    const { names, total, offset } = choices;
    const nodes = names.map((name, index) => button("course_" + index, name, name.length > 64 ? name : ""));
    if (!nodes.length) nodes.push({ id: "no_courses", type: "text", label: "暂无课程", hint: "请先刷新课表" });
    if (offset > 0) nodes.push(button("prev", "上一页"));
    if (offset + names.length < total) nodes.push(button("more", "下一页"));
    sections.push(section("choices", total > 12 ? `选择课程 · 第 ${offset / 12 + 1} 页` : "选择课程", ...nodes));
  }
  if (!reply4.rules.length) sections.push(section(
    "empty_view",
    hint,
    { id: "empty", type: "text", label: "暂无规则", hint: "点按课程可隐藏或修改。规则只影响本机显示，刷新后仍然有效。" }
  ));
  for (const [index, item] of reply4.rules.entries()) {
    sections.push(section(
      "entry_" + index,
      index === 0 ? hint : "",
      button("rule_" + index, titles[item.kind] + " · " + description(item), when(item)),
      { id: "enabled_" + index, type: "toggle", label: "启用规则", checked: item.enabled ? 1 : 0 }
    ));
  }
  return { op: "render", title: "课表规则", state: JSON.stringify(state), sections, back: 1 };
}
function courseInfo(view, name, offset, confirm = false) {
  const actions = confirm ? [button("confirm", "确认隐藏", "可在课表右上角「规则」中恢复。"), button("back", "取消")] : [button("edit_all", "编辑整门课程"), button("hide_all", "隐藏整门课程")];
  return frame(
    { ...current(view), screen: confirm ? "hideName" : "course", name, offset },
    section(
      "scope",
      confirm ? "隐藏整门课程" : "按课程设置",
      { id: "name", type: "record", label: name, hint: "本学期全部同名课程" },
      ...actions
    )
  );
}
function editNamed(view, name, offset) {
  return editor(
    { ...current(view), screen: "editor", kind: "editAll", targetName: name, offset },
    [name, "", ""]
  );
}
function ruleInfo(view) {
  const { rule } = view;
  const remove = view.screen === "delete";
  const summary = [{
    id: "summary",
    type: "record",
    label: description(rule),
    hint: when(rule),
    detail: titles[rule.kind],
    badge: rule.enabled ? "已启用" : "已停用"
  }];
  if (rule.targetRoom || rule.targetTeacher) {
    summary.push({
      id: "original",
      type: "text",
      label: "原课次",
      hint: [rule.targetRoom, rule.targetTeacher].filter(Boolean).join(" · ")
    });
  }
  if (rule.course) {
    const { name, room, teacher } = rule.course;
    summary.push({
      id: "result",
      type: "record",
      label: rule.kind === "add" ? "上课信息" : "修改为 " + name,
      hint: `${room || "地点待定"} · ${teacher || "教师待定"}`
    });
  }
  const actions = remove ? [button("confirm", "确认删除", "只删除本地规则，原始课表不受影响")] : [
    button("toggle", rule.enabled ? "停用规则" : "启用规则"),
    ...rule.kind === "hideAll" ? [] : [button("change", "编辑规则")],
    button("delete", "删除规则")
  ];
  return frame(
    view,
    section(remove ? "delete_view" : "rule_view", remove ? "删除规则" : "规则详情", ...summary),
    section("manage", "", ...actions, button("back", remove ? "取消" : view.origin ? "返回课程详情" : "返回规则列表"))
  );
}
function origin(view) {
  return { lessonId: view.lesson.id, conflict: view.conflict };
}
function hide(view, all) {
  const { lesson, conflict } = view;
  return frame(
    { ...current(view), screen: all ? "hideAll" : "hide", lesson, conflict },
    section("hide_view", all ? "隐藏整门课程" : "隐藏本次课程", {
      id: "summary",
      type: "record",
      label: lesson.name,
      hint: all ? "本学期原课程名称相同的所有课次" : `第 ${view.week} 周 · ${period(lesson)}`,
      detail: "稍后可在课表规则中恢复显示。"
    }, button("confirm", "确认隐藏"), button("back", "取消"))
  );
}
function values(course3) {
  return [course3.name, course3.room, course3.teacher];
}
function add(view, day = 1, first = 1, last = first, origin2) {
  return editor(
    { ...current(view), screen: "editor", kind: "add", origin: origin2 },
    ["", "", "", String(day), String(first), String(last), String(view.week)]
  );
}
function edit(view, all) {
  const { lesson } = view;
  const { day, first, last } = lesson;
  return editor(
    { ...current(view), screen: "editor", origin: origin(view), kind: all ? "editAll" : "edit", target: lesson.id, day, first, last },
    [...values(lesson), ...all ? [] : [String(view.week)]]
  );
}
function change(view) {
  const { kind, id: id2, course: course3, weeks } = view.rule;
  check5(kind !== "hideAll");
  const { day, first, last } = course3 ?? view.rule;
  const fields5 = course3 ? values(course3) : [];
  if (kind === "add") fields5.push(String(day), String(first), String(last));
  if (kind !== "editAll") fields5.push(weeks.join(","));
  return editor({ ...current(view), screen: "editor", origin: view.origin, kind, id: id2, day, first, last }, fields5);
}
function schema({ kind }) {
  const fields5 = [];
  if (kind !== "hide") fields5.push(["课程名称", 80], ["上课地点", 48], ["任课教师", 48]);
  if (kind === "add") fields5.push(["星期（周一至周日填 1–7）", 1], ["开始节次", 2], ["结束节次", 2]);
  if (kind !== "editAll") fields5.push(["教学周", 96]);
  return fields5;
}
function editor(view, values2, error = "") {
  const fields5 = schema(view).map(([label3, max], i) => ({ label: label3, max, value: values2[i] }));
  const note = view.kind === "editAll" ? { id: "hint", type: "text", label: "应用到全学期", hint: "本学期同名课程都会更新。时间保持不变，地点和教师留空则沿用原值。" } : {
    id: "hint",
    type: "text",
    label: `教学周可选 1–${view.weeks}`,
    hint: "可填本周、单周、双周、全学期，或输入周次，如 1,3,5-8。"
  };
  const form = { id: "save", type: "form", label: titles[view.kind], fields: fields5, submit: "保存规则" };
  const alert = error ? [{ type: "record", id: "problem", label: error, tone: "urgent" }] : [];
  return frame(
    view,
    section("editor_view", titles[view.kind], ...alert, note),
    section("fields", "", form),
    section("cancel", "", button("back", "取消"))
  );
}
function weeksFor(view, input) {
  const all = Array.from({ length: view.weeks }, (_, i) => i + 1);
  if (input === "本周") return [view.week];
  if (input === "单周") return all.filter((i) => i % 2 === 1);
  if (input === "双周") return all.filter((i) => i % 2 === 0);
  if (input === "全学期") return all;
  const numbers = /* @__PURE__ */ new Set();
  for (const part of input.split(/[,，、]/)) {
    const match = /^(\d{1,2})(?:\s*[-~至～–]\s*(\d{1,2}))?$/.exec(part.trim());
    if (!match) return [];
    const begin = Number(match[1]);
    const end = Number(match[2] ?? begin);
    if (begin < 1 || begin > end || end > view.weeks) return [];
    for (let i = begin; i <= end; i++) numbers.add(i);
  }
  return [...numbers].sort((a, b) => a - b);
}
function submission(view, values2) {
  const limits = schema(view);
  check5(values2.length === limits.length && limits.every(([, max], i) => values2[i].length <= max));
  const { id: id2, kind, target, targetName } = view;
  const weeks = kind === "editAll" ? [] : weeksFor(view, values2[values2.length - 1]);
  if (kind !== "editAll" && !weeks.length) return "请检查教学周，周次须在本学期范围内。";
  if (kind === "hide") return { id: id2, kind, weeks };
  const [name, room, teacher] = values2;
  if (!name) return "请填写课程名称。";
  if (targetName) {
    check5(kind === "editAll");
    return { kind, targetName, weeks, course: { name, room, teacher, day: 1, first: 1, last: 1 } };
  }
  let { day, first, last } = view;
  if (kind === "add") {
    if (!/^[1-7]$/.test(values2[3])) return "请用 1 至 7 表示周一至周日。";
    day = Number(values2[3]);
    first = Number(values2[4]);
    last = Number(values2[5]);
    if (!values2.slice(4, 6).every((s) => /^\d{1,2}$/.test(s)) || first < 1 || first > last || last > 16) {
      return "节次范围为 1 至 16，结束节次不能早于开始节次。";
    }
  }
  check5(day && first && last);
  return { id: id2, target, kind, weeks, course: { name, room, teacher, day, first, last } };
}
async function readWeek(ctx, week, first, refresh = false) {
  const reply4 = await ctx.call(scheduleWorkspace, {
    op: "week",
    week,
    ...refresh && { refresh },
    ...first?.terms && { term: first.term }
  });
  if (reply4.op === "error") return reply4;
  if (reply4.op !== "week" || first && (reply4.data.start !== first.start || reply4.data.term !== first.term || reply4.data.weeks !== first.weeks)) {
    throw new TypeError("Academic term changed");
  }
  return reply4;
}
function semesterDay(data, now) {
  return (campusDay(now) - Date.parse(data.start + "T00:00:00Z")) / dayMs;
}
function lessonsOn(data, day, identity2) {
  const seen = /* @__PURE__ */ new Set();
  const lessons = data.courses.filter((course3) => course3.day === day).map((course3) => {
    const [start, end] = timeRange(course3).split("-");
    return { course: course3, start: start || times[course3.first - 1]?.slice(0, 5), end };
  }).filter(({ start, course: course3 }) => {
    if (!identity2) return true;
    const key = start + ":" + identity2(course3);
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  }).sort((a, b) => {
    if (a.start === b.start) return chronological(a.course, b.course);
    return (a.start ?? "24:00") < (b.start ?? "24:00") ? -1 : 1;
  });
  return lessons.map(({ course: course3, start, end }) => {
    const clash = lessons.some((other) => other.course !== course3 && (start && end && other.start && other.end ? start < other.end && other.start < end : course3.first <= other.course.last && other.course.first <= course3.last));
    return { course: course3, start, clash };
  });
}
var title = "今日课程";
function dateLabel(day) {
  const date2 = new Date(day * dayMs);
  return `${date2.getUTCMonth() + 1}/${date2.getUTCDate()} 周${"日一二三四五六"[date2.getUTCDay()]}`;
}
function card(reply4, request4, day, status, heading = title) {
  const { updatedAt } = reply4.data;
  const lessons = lessonsOn(reply4.data, day);
  const rows = lessons.slice(0, 5).map(({ course: course3, start, clash }) => {
    const label3 = start ?? `第${course3.first}节`;
    const detail2 = [course3.room, clash ? "时间冲突" : ""].filter(Boolean).join(" · ");
    return { label: label3, title: shorten(course3.name), ...detail2 && { detail: detail2 } };
  });
  const more = lessons.length - rows.length;
  const footer = [
    more ? `另有 ${more} 次课，请打开课表查看` : "",
    reply4.cache || !request4.refresh && updatedAt ? "本地缓存" : "",
    updatedAt && request4.now - updatedAt >= dayMs ? "超过 24 小时未更新" : ""
  ].filter(Boolean).join(" · ");
  const subtitle = status + (lessons.length ? ` · 共 ${lessons.length} 门课` : day ? " · 今天没有课" : "");
  return { title: heading, subtitle, rows, ...footer && { footer }, ...updatedAt && { updatedAt } };
}
async function overview(ctx, request4) {
  const first = await readWeek(ctx, 1, void 0, request4.refresh);
  if (first.op === "error") return { title, subtitle: shorten(first.message, 72), rows: [] };
  const { term, weeks, terms, courses } = first.data;
  const elapsed = semesterDay(first.data, request4.now);
  if (elapsed < 0) {
    const monday2 = Date.parse(first.data.start + "T00:00:00Z") / dayMs;
    const day = [...courses].sort(chronological)[0]?.day;
    if (day === 1) return card(first, request4, day, dateLabel(monday2), "开学预览");
    const preview = day ? " · 预览 " + dateLabel(monday2 + day - 1) : " · 首周没有课";
    return card(first, request4, day ?? 0, dateLabel(monday2) + " 开学" + preview, "开学预览");
  }
  if (elapsed >= weeks * 7) {
    return card(first, request4, 0, term + "已结束" + (terms && terms.length > 1 ? "，请切换学期" : ""), "学期课程");
  }
  const week = Math.floor(elapsed / 7) + 1;
  const reply4 = week === 1 ? first : await readWeek(ctx, week, first.data, request4.refresh);
  if (reply4.op === "error") return { title, subtitle: shorten(reply4.message, 72), rows: [] };
  return card(reply4, request4, elapsed % 7 + 1, `${dateLabel(campusDay(request4.now) / dayMs)} · 第 ${week} 周`);
}
var identity = (course3) => JSON.stringify([course3.name, course3.teacher, course3.room]);
function occurrence(at, course3) {
  const text2 = identity(course3);
  let hash = 2166136261;
  for (let i = 0; i < text2.length; i++) hash = Math.imul(hash ^ text2.charCodeAt(i), 16777619);
  return `lesson.${at.toString(36)}.${(hash >>> 0).toString(36)}`;
}
async function reminders(ctx, { now }) {
  const first = await readWeek(ctx, 1);
  if (first.op === "error") throw new TypeError("Schedule unavailable");
  const elapsed = semesterDay(first.data, now);
  const midnight2 = campusDay(now) - campusOffset;
  const events = [];
  let week = first.data;
  for (const offset of [0, 1]) {
    const day = elapsed + offset;
    if (day < 0 || day >= first.data.weeks * 7) continue;
    const target = Math.floor(day / 7) + 1;
    if (week.week !== target) {
      const reply4 = await readWeek(ctx, target, first.data);
      if (reply4.op === "error") throw new TypeError("Schedule unavailable");
      week = reply4.data;
    }
    for (const { course: course3, start, clash } of lessonsOn(week, day % 7 + 1, identity)) {
      if (!start) continue;
      const [hours, minutes] = start.split(":").map(Number);
      const at = midnight2 + offset * dayMs + (hours * 60 + minutes) * 6e4;
      if (at <= now || at > now + dayMs) continue;
      let id2 = occurrence(at, course3);
      while (events.some((event) => event.id === id2)) id2 += "_";
      const detail2 = [start, shorten(course3.room, 32), clash ? "时间冲突" : ""].filter(Boolean).join(" · ");
      events.push({ id: id2, at, title: shorten(course3.name), detail: detail2 });
      if (events.length === 10) return { events };
    }
  }
  return { events };
}
var ReadError = class extends Error {
};
function failure(view, reason) {
  return frame({ ...current(view), term: void 0, screen: "failure" }, section("failure_view", "", {
    id: "message",
    type: "text",
    label: `无法读取第 ${view.week} 周课表`,
    hint: reason
  }, button("retry", "重试"), button("rules", "课表规则"), { id: "first", type: "button", label: "返回第 1 周", enabled: view.week > 1 ? 1 : 0 }));
}
async function render(ctx, event) {
  const { target, value } = event;
  const view = event.state ? JSON.parse(event.state) : { screen: "week", week: 1, weeks: 1, version: "" };
  const { week, weeks, version, screen } = view;
  check5(Number.isInteger(week) && Number.isInteger(weeks) && 1 <= week && week <= weeks && weeks <= 30);
  const back = target === "@back" || target === "back";
  const original = current(view);
  let reading = week;
  let readingWeeks = weeks;
  async function read(request4, useTerm = true) {
    const reply4 = await ctx.call(scheduleWorkspace, { ...useTerm && view.term && { term: view.term }, ...request4 });
    if (reply4.op === "error") throw new ReadError(reply4.message);
    return reply4;
  }
  async function load(number, refresh = false, term = screen === "failure" ? void 0 : view.term) {
    reading = number;
    const reply4 = await read({ op: "week", week: number, ...term && { term }, ...refresh && { refresh } }, false);
    check5(reply4.op === "week");
    readingWeeks = reply4.data.weeks;
    return reply4;
  }
  async function list2() {
    const reply4 = await read({ op: "rules", week });
    check5(reply4.op === "rules");
    return reply4;
  }
  async function showChoices(offset, index) {
    const reply4 = await list2();
    if (reply4.version !== version) return rules(view, reply4, "规则已变化，请重新选择。");
    const choices = await read({ op: "catalog", week, offset });
    check5(choices.op === "catalog");
    if (choices.version !== version) return rules(view, reply4, "课程目录已变化，请重新选择。");
    if (index === void 0) return rules(view, reply4, "", choices);
    const name = choices.names[index];
    check5(name);
    return courseInfo(view, name, offset);
  }
  async function mutate(request4) {
    check5((await read(request4)).op === "saved");
  }
  try {
    if (target === "" || target === "@refresh" || target === "@tick" || target === "retry" || target === "first") {
      const reply4 = await load(target === "first" ? 1 : week, target === "@refresh" || target === "retry");
      if (target === "") {
        const selected = currentWeek(reply4.data.start, reply4.data.weeks);
        if (selected !== reply4.data.week) return weekly(await load(selected, false, reply4.data.terms && reply4.data.term));
      }
      return weekly(reply4);
    }
    if (screen === "week" && target === "week" && value !== "open") {
      check5(value === "next" ? week < weeks : value === "previous" && week > 1);
      return weekly(await load(week + (value === "next" ? 1 : -1)));
    }
    if (screen === "week" && target === "week" || screen === "calendar") {
      if (screen === "calendar" && back) return weekly(await load(week));
      if (screen === "calendar" && target === "calendar") {
        const number = Number(value);
        check5(Number.isInteger(number) && number >= 1 && number <= weeks);
        return weekly(await load(number));
      }
      const data = await read({ op: "calendar", week });
      check5(data.op === "calendar");
      if (screen === "week") return calendar(view, data);
      check5(target === "term" && value !== "" && data.terms);
      const term = data.terms[Number(value)];
      check5(term);
      if (term === data.term) return calendar(view, data);
      try {
        const selected = await read({ op: "calendar", week: 1, term });
        check5(selected.op === "calendar" && selected.term === term);
        return calendar(view, selected);
      } catch (error) {
        if (error instanceof ReadError || error instanceof ServiceError || error instanceof TypeError) {
          return calendar(view, data, error instanceof ReadError ? error.message : "暂时无法切换学期，请稍后重试。");
        }
        throw error;
      }
    }
    if (screen === "week" && target === "grid" || screen === "conflicts" && !back) {
      const [row, col] = screen === "conflicts" ? [view.row, view.col] : coordinates(value);
      let offset = 0;
      let selected;
      if (screen === "conflicts") {
        offset = view.offset;
        if (target === "previous_conflicts") offset -= conflictPageSize;
        else if (target === "next_conflicts") offset += conflictPageSize;
        else {
          check5(/^pick_\d+$/.test(target));
          selected = Number(target.slice(5));
          check5(selected >= offset && selected < offset + conflictPageSize);
        }
      }
      const reply4 = await load(week);
      if (reply4.version !== version) return weekly(reply4, "课表已变化，请重新选择。");
      return occupied(reply4, row, col, selected, offset) ?? add(view, col + 1, row + 1);
    }
    if (screen === "editor" && target === "save") {
      const fields5 = JSON.parse(value);
      const draft = submission(view, fields5);
      if (typeof draft === "string") return editor(view, fields5, draft);
      try {
        await mutate({ op: "save", week, version, rule: draft });
      } catch (error) {
        if (error instanceof ReadError) return editor(view, fields5, error.message);
        throw error;
      }
      if (view.id || view.targetName) return rules(view, await list2(), "规则已更新");
      return weekly(await load(week), "规则已保存");
    }
    if (screen === "rules" && /^enabled_\d+$/.test(target)) {
      const id2 = view.ruleIds[Number(target.slice(8))];
      check5(id2 && (value === "1" || value === "0"));
      await mutate({ op: "toggle", id: id2, week, version });
      return rules(view, await list2());
    }
    check5(value === "");
    if (back) {
      if (screen === "course") return await showChoices(view.offset);
      if (screen === "hideName") return courseInfo(view, view.name, view.offset);
      if (screen === "editor" && view.targetName) return courseInfo(view, view.targetName, view.offset ?? 0);
      if (screen === "hide" || screen === "hideAll") return detail({ ...view, screen: "detail" });
      if (screen === "delete") return ruleInfo({ ...view, screen: "rule" });
      if (screen === "editor" && view.id) {
        const reply4 = await list2();
        const rule = reply4.rules.find((item) => item.id === view.id);
        if (!rule || reply4.version !== version) return rules(view, reply4, "规则已变化，请重新选择。");
        return ruleInfo({ ...original, screen: "rule", rule, origin: view.origin });
      }
      if (screen === "editor" || screen === "rule") {
        const source = view.origin;
        if (source === "rules" || !source && screen === "rule") return rules(view, await list2());
        if (source) {
          const reply4 = await load(week);
          const lesson = reply4.data.courses.find((item) => item.id === source.lessonId);
          if (!lesson || reply4.version !== version) return weekly(reply4, "课表已变化，请重新选择。");
          const custom = Object.prototype.hasOwnProperty.call(reply4.custom, lesson.id) ? reply4.custom[lesson.id] : void 0;
          return detail({ ...original, screen: "detail", lesson, custom, conflict: source.conflict });
        }
      }
      if (screen === "detail" && view.conflict) {
        const reply4 = await load(week);
        if (reply4.version !== version) return weekly(reply4, "课表已变化，请重新选择。");
        return occupied(reply4, view.conflict.row, view.conflict.col, void 0, view.conflict.offset) ?? weekly(reply4);
      }
      return weekly(await load(week));
    }
    if (screen === "week" || screen === "failure") {
      if (target === "refresh") return weekly(await load(week, true));
      if (target === "rules") return rules(view, await list2());
    }
    if (screen === "detail") {
      const { lesson, custom } = view;
      if (target === "overlap") return add(view, lesson.day, lesson.first, lesson.last, origin(view));
      if (target === "manage_custom" && custom) {
        const reply4 = await list2();
        const rule = reply4.rules.find((item) => item.id === custom);
        if (!rule || version !== reply4.version) return rules(view, reply4, "规则已变化，请重新选择。");
        return ruleInfo({ ...original, screen: "rule", rule, origin: origin(view) });
      }
      check5(!custom);
      if (target === "edit" || target === "edit_all") return edit(view, target === "edit_all");
      if (target === "hide" || target === "hide_all") return hide(view, target === "hide_all");
    }
    if ((screen === "hide" || screen === "hideAll") && target === "confirm") {
      await mutate({ op: "save", week, version, rule: {
        kind: screen,
        target: view.lesson.id,
        weeks: screen === "hide" ? [week] : []
      } });
      return weekly(await load(week), "已隐藏，可在课表规则中恢复");
    }
    if (screen === "rules") {
      if (target === "add") return add(view, 1, 1, 1, "rules");
      if (target === "pick") return view.offset !== void 0 ? rules(view, await list2()) : await showChoices(0);
      if (view.offset !== void 0 && target === "more") return await showChoices(view.offset + 12);
      if (view.offset !== void 0 && target === "prev") return await showChoices(view.offset - 12);
      if (view.offset !== void 0 && /^course_\d+$/.test(target)) {
        return await showChoices(view.offset, Number(target.slice(7)));
      }
      check5(/^rule_\d+$/.test(target));
      const reply4 = await list2();
      const rule = reply4.rules[Number(target.slice(5))];
      if (!rule || reply4.version !== version) return rules(view, reply4, "规则已变化，请重新选择。");
      return ruleInfo({ ...original, screen: "rule", rule });
    }
    if (screen === "course") {
      if (target === "hide_all") return courseInfo(view, view.name, view.offset, true);
      if (target === "edit_all") {
        const reply4 = await list2();
        if (reply4.version !== version) return rules(view, reply4, "规则已变化，请重新选择。");
        const rule = reply4.rules.find((item) => item.target === view.name && item.kind === "editAll");
        return rule ? change({ ...original, screen: "rule", rule }) : editNamed(view, view.name, view.offset);
      }
    }
    if (screen === "hideName" && target === "confirm") {
      await mutate({ op: "save", week, version, rule: { kind: "hideAll", targetName: view.name, weeks: [] } });
      return rules(view, await list2(), "已隐藏，可在规则中恢复");
    }
    if (screen === "rule") {
      if (target === "change") return change(view);
      if (target === "delete") return ruleInfo({ ...view, screen: "delete" });
      if (target === "toggle") {
        await mutate({ op: "toggle", week, version, id: view.rule.id });
        return rules(view, await list2(), view.rule.enabled ? "规则已停用" : "规则已启用");
      }
    }
    if (screen === "delete" && target === "confirm") {
      await mutate({ op: "delete", week, version, id: view.rule.id });
      return rules(view, await list2(), "规则已删除");
    }
  } catch (error) {
    if (screen === "week" && target === "refresh" && (error instanceof ReadError || error instanceof ServiceError)) {
      try {
        const cached = await load(week);
        if (cached.cache && cached.version === version) return weekly(cached, "刷新失败，正在显示本地缓存");
      } catch (retry) {
        if (!(retry instanceof ReadError || retry instanceof ServiceError)) throw retry;
      }
    }
    if (error instanceof ReadError) return failure({ ...original, week: reading, weeks: readingWeeks }, error.message);
    if (error instanceof ServiceError || error instanceof SyntaxError || error instanceof TypeError && !(error instanceof NavigationError)) {
      return failure({ ...original, week: reading, weeks: readingWeeks }, "请在插件设置中检查课表服务和课程来源，试读成功后重试。");
    }
    throw error;
  }
  throw new TypeError("Invalid schedule navigation");
}
var invoke = definePage({
  overview,
  reminders,
  async trial(ctx, capability) {
    if (capability !== scheduleWorkspace.capability) throw new ServiceError("unsupported_service");
    const reply4 = await ctx.call(scheduleWorkspace, { op: "week", week: 1 });
    if (reply4.op !== "week" || reply4.cache) throw new TypeError("Expected a fresh schedule");
    const { term, week, courses } = reply4.data;
    const heading = `${term} · 第 ${week} 周`;
    if (!courses.length) return heading + " · 本周无课";
    const first = [...courses].sort(chronological)[0];
    return shorten(`${heading}共 ${courses.length} 次课，首课为${period(first)} · ${first.name}`, 120);
  },
  render
});
export {
  invoke
};
