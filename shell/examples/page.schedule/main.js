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
  async function call(service, request4, source) {
    const query = service.request(request4);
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
      async read(request4) {
        const query = chaoxingRecords.request(request4);
        const text2 = await send({ op: "chaoxing", ...query, offset: String(query.offset) });
        return text2 === null ? null : decodeSnapshot(query, text2);
      }
    },
    call: (service, request4) => call(service, request4),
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
    async callSource(service, source, request4) {
      if (!isSource(source)) throw new ServiceError("invalid_source");
      return call(service, request4, source);
    }
  };
}
function definePlugin(plugin) {
  return async function invoke2(input, exchange) {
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
    } else check2(/^(?:[0-3]|previous|next|open|(?:[0-9]|1[0-5]),[0-6])?$/.test(event.value), "event");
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
  const fields4 = ["id", "type", "label", "hint"];
  const interactive = [...fields4, "enabled"];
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
        only(item, ["id", "type", "label", "index", "count"]);
        return check2(integer2(item.count, 1, 30) && integer2(item.index, 1, item.count), "pager");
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
        only(item, ["id", "type", "label", "columns", "rows", "cells", "activeColumn", "empty"]);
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
          only(cell, ["row", "col", "span", "label", "hint", "tone", "enabled"]);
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
        return only(item, fields4);
      case "record":
        only(item, [...fields4, "detail", "badge", "tone"]);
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
        only(item, [...fields4, "value"]);
        return check2(Number.isInteger(item.value) && item.value >= 0 && item.value <= 100, "progress");
      case "toggle":
        only(item, [...interactive, "checked"]);
        return check2(item.checked === 0 || item.checked === 1, "checked");
      case "choice":
      case "tabs":
        only(item, [...interactive, "options", "selected"]);
        for (const option of list(item.options, 4)) label(option, 16);
        check2(item.options.length >= 2 && new Set(item.options).size === item.options.length, "options");
        return check2(
          Number.isInteger(item.selected) && item.selected >= 0 && item.selected < item.options.length,
          "selected option"
        );
      default:
        throw new TypeError("Unknown page node");
    }
  }
  if (frame2.op === "render") {
    only(frame2, ["op", "sections", "state", "back"]);
    if ("back" in frame2) check2(frame2.back === 1, "back");
    for (const section2 of list(frame2.sections, 32)) {
      only(section2, ["id", "title", "nodes"]);
      unique(section2.id);
      label(section2.title, 40, true);
      list(section2.nodes, 16).forEach(node);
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
      async run(context) {
        const event = readEvent(input.payload);
        const frame3 = JSON.stringify(await page.render(context, event));
        checkFrame(frame3, event.target === "" || hostUpdate(event.target));
        return frame3;
      }
    });
    if (input.kind === "call" || input.kind === "trial") return service({ ...input, kind: input.kind }, exchange);
    if (input.kind !== "page" || input.capability !== "") throw new ServiceError("unsupported_service");
    const frame2 = await service({ ...input, kind: "run" }, exchange);
    const ack = JSON.parse(exchange(frame2));
    if (!ack || typeof ack !== "object" || !("ok" in ack)) throw new ServiceError("invalid_reply");
    if (ack.ok === false && "error" in ack && typeof ack.error === "string") throw new ServiceError(ack.error);
    if (ack.ok !== true || !("value" in ack) || ack.value !== null) throw new ServiceError("invalid_reply");
    return "rendered";
  };
}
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
function check3(ok) {
  if (!ok) throw new TypeError("Invalid weekly schedule");
}
function fields2(value, keys) {
  check3(value !== null && typeof value === "object" && !Array.isArray(value) && Object.keys(value).length === keys.length && keys.every((key) => Object.prototype.hasOwnProperty.call(value, key)));
}
function integer3(value, max) {
  check3(typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= max);
  return value;
}
function request2(value) {
  fields2(value, ["week"]);
  return { week: integer3(value.week, 30) };
}
function course2(value) {
  fields2(value, ["id", "name", "teacher", "room", "day", "first", "last"]);
  const { id: id2, name, teacher, room } = value;
  check3(isLabel(id2, 48) && isLabel(name, 80) && isLabel(teacher, 48, true) && isLabel(room, 48, true));
  const first = integer3(value.first, 16);
  const last = integer3(value.last, 16);
  check3(first <= last);
  return { id: id2, name, teacher, room, day: integer3(value.day, 7), first, last };
}
function reply2(value, query) {
  fields2(value, ["term", "start", "weeks", "week", "courses"]);
  const { term, start } = value;
  check3(isLabel(term, 48));
  check3(typeof start === "string" && /^\d{4}-\d{2}-\d{2}$/.test(start) && !start.startsWith("0000"));
  const monday2 = /* @__PURE__ */ new Date(start + "T00:00:00Z");
  check3(monday2.getUTCDay() === 1 && monday2.toISOString().slice(0, 10) === start);
  const weeks = integer3(value.weeks, 30);
  const week = integer3(value.week, weeks);
  if (query) check3(week === query.week);
  check3(Array.isArray(value.courses) && value.courses.length <= 20);
  const courses = Array.from(value.courses, course2);
  check3(new Set(courses.map((item) => item.id)).size === courses.length);
  const result = { term, start, weeks, week, courses };
  check3(utf8Size(JSON.stringify(result)) <= 4096);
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
function fields3(value, names) {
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
  if (stored) keys.push("enabled", "day", "first", "last", "targetRoom", "targetTeacher");
  fields3(rule, keys);
  const { kind, weeks, id: id2, course: course3, target } = rule;
  check4(["add", "edit", "editAll", "hide", "hideAll"].includes(kind));
  const all = kind === "hideAll" || kind === "editAll";
  check4(Array.isArray(weeks) && (all ? weeks.length === 0 : weeks.length > 0) && weeks.length <= 30);
  for (const week of weeks) integer4(week, 30);
  check4(new Set(weeks).size === weeks.length);
  if (stored || id2 !== void 0) label2(id2, 32);
  if (kind === "add" || !stored && id2 !== void 0) check4(target === void 0);
  else label2(target, stored ? 80 : 48);
  if (stored) {
    check4("enabled" in rule && typeof rule.enabled === "boolean");
    if (kind !== "add" && !all) {
      slot(rule);
      label2(rule.targetRoom, 48, true);
      label2(rule.targetTeacher, 48, true);
    } else {
      check4(rule.day === void 0 && rule.first === void 0 && rule.last === void 0);
      check4(rule.targetRoom === void 0 && rule.targetTeacher === void 0);
    }
  }
  if (kind === "hide" || kind === "hideAll") check4(course3 === void 0);
  else {
    check4(course3);
    fields3(course3, ["name", "teacher", "room", "day", "first", "last"]);
    label2(course3.name, 80);
    label2(course3.teacher, 48, true);
    label2(course3.room, 48, true);
    slot(course3);
  }
}
function request3(value) {
  const query = value;
  const keys = ["op", "week"];
  if (query?.op === "week") {
    keys.push("refresh");
    check4(query.refresh === void 0 || typeof query.refresh === "boolean");
  } else if (query?.op === "save" || query?.op === "delete" || query?.op === "toggle") {
    keys.push("version", query.op === "save" ? "rule" : "id");
    label2(query.version, 64);
    if (query.op === "save") checkRule(query.rule, false);
    else label2(query.id, 32);
  } else check4(query?.op === "rules" || query?.op === "calendar");
  fields3(query, keys);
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
    fields3(data, ["op", "message"]);
    label2(data.message, 100);
  } else if (data?.op === "saved") {
    fields3(data, ["op"]);
    check4(!query || op === "save" || op === "toggle" || op === "delete");
  } else {
    check4(!query || data?.op === op);
    if (data?.op === "week") {
      fields3(data, ["op", "data", "version", "cache", "custom"]);
      const row = scheduleService.reply(data.data, query);
      label2(data.version, 64);
      check4(typeof data.cache === "boolean");
      fields3(data.custom, row.courses.map((c) => c.id));
      for (const key of Object.values(data.custom)) label2(key, 32);
    } else if (data?.op === "calendar") {
      fields3(data, ["op", "term", "start", "weeks", "counts"]);
      const { term, start, weeks, counts } = data;
      scheduleService.reply({ term, start, weeks, week: query?.week ?? 1, courses: [] });
      check4(Array.isArray(counts) && counts.length === weeks);
      for (const row of counts) {
        if (row === null) continue;
        check4(Array.isArray(row) && row.length === 7);
        for (const day of row) integer4(day, 20, 0);
        check4(row.reduce((x, y) => x + y, 0) <= 20);
      }
    } else {
      check4(data?.op === "rules");
      fields3(data, ["op", "version", "weeks", "rules"]);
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
function current({ week, weeks, version }) {
  return { week, weeks, version };
}
var NavigationError = class extends TypeError {
};
function check5(ok) {
  if (!ok) throw new NavigationError("Invalid schedule navigation");
}
function shorten(text2, limit = 64) {
  return text2.length <= limit ? text2 : text2.slice(0, limit - 1).replace(/[\uD800-\uDBFF]$/, "").trimEnd() + "…";
}
function section(id2, title, ...nodes) {
  return { id: id2, title, nodes };
}
function button(id2, label3, hint = "") {
  return { id: id2, type: "button", label: shorten(label3), hint: shorten(hint, 160) };
}
function frame(view, ...sections) {
  const nested = view.screen !== "week" && view.screen !== "failure";
  return { op: "render", state: JSON.stringify(view), sections, ...nested ? { back: 1 } : {} };
}
var days = Array.from("一二三四五六日", (day) => "周" + day);
var dayMs = 864e5;
var midnight = (date2) => Date.parse(date2 + "T00:00:00Z");
var monday = (start, week) => midnight(start) + (week - 1) * 7 * dayMs;
var date = (value) => new Date(value).toISOString().slice(0, 10);
function coordinates(value) {
  check5(/^(?:[0-9]|1[0-5]),[0-6]$/.test(value));
  return [Number(value.split(",")[0]), Number(value.slice(-1))];
}
function weekState({ data: { week, weeks }, version }) {
  return { week, weeks, version };
}
function today() {
  const now = /* @__PURE__ */ new Date();
  return Date.UTC(now.getFullYear(), now.getMonth(), now.getDate());
}
function at({ courses }, row, col) {
  return courses.filter((item) => item.day === col + 1 && item.first <= row + 1 && item.last >= row + 1).sort(chronological);
}
function cells(data, clashes) {
  const result = [];
  for (let col = 0; col < 7; col++) {
    const inDay = data.courses.filter((course3) => course3.day === col + 1);
    const bounds = [...new Set(inDay.flatMap((item) => [item.first - 1, item.last]))].sort((a, b) => a - b);
    for (let i = 0; i + 1 < bounds.length; i++) {
      const row = bounds[i];
      const items = at(data, row, col);
      if (!items.length) continue;
      const first = items[0];
      const overlap = items.length > 1;
      result.push({
        row,
        col,
        span: bounds[i + 1] - row,
        label: overlap ? `${items.length} 门课` : first.name,
        hint: overlap ? "时间冲突" : first.room,
        tone: clashes.has(first.id) ? "urgent" : "accent"
      });
    }
  }
  return result;
}
function weekly(reply4, notice = "") {
  const { data, cache } = reply4;
  const { term, start, week, weeks, courses } = data;
  const first = monday(start, week);
  const currentDay = (today() - first) / dayMs;
  const clashes = conflicts(courses);
  const nodes = [
    { id: "week", type: "pager", index: week, count: weeks, label: `第 ${week} 周` },
    button("rules", "课表规则", `${term} · 共 ${weeks} 周`)
  ];
  if (notice) nodes.push({ id: "notice", type: "text", label: shorten(notice) });
  if (!courses.length) nodes.push({ id: "message", type: "text", label: "本周无课", hint: "点按空格可添加自定义课程" });
  return frame(
    { ...weekState(reply4), screen: "week" },
    section("week_view", "", ...nodes),
    section("table", "", {
      id: "grid",
      type: "grid",
      label: "周课表",
      columns: days.map((day, col) => `${day} / ${new Date(first + col * dayMs).getUTCDate()}`),
      rows: Array.from({ length: 16 }, (_, i) => String(i + 1)),
      cells: cells(data, clashes),
      ...currentDay >= 0 && currentDay < 7 ? { activeColumn: currentDay } : {}
    }),
    section("overview", "", {
      id: "totals",
      type: "metrics",
      label: "本周概览",
      labels: ["教学周", "上课次数", "冲突课次"],
      values: [`第 ${week} 周`, String(courses.length), String(clashes.size)]
    }, button("refresh", "刷新本周", `${cache ? "已读取缓存" : "已读取来源"} · ${date(first)} 至 ${date(first + 6 * dayMs)}`))
  );
}
function occupied(reply4, row, col, selected) {
  const list2 = at(reply4.data, row, col);
  const state = weekState(reply4);
  if (selected === void 0 && list2.length > 1) {
    return frame(
      { ...state, screen: "conflicts", row, col },
      section(
        "conflict_view",
        "时间冲突",
        { id: "clashes", type: "text", label: `${days[col]}第 ${row + 1} 节 · 共 ${list2.length} 门课` },
        button("back", "返回周课表")
      ),
      ...list2.map((entry, i) => section(
        "option_" + i,
        "",
        button("pick_" + i, entry.name, [period(entry), entry.room, entry.teacher].filter(Boolean).join(" · "))
      ))
    );
  }
  if (selected !== void 0) check5(Number.isInteger(selected) && selected >= 0 && selected < list2.length);
  const lesson = list2[selected ?? 0];
  if (!lesson) return;
  const custom = Object.prototype.hasOwnProperty.call(reply4.custom, lesson.id) ? reply4.custom[lesson.id] : void 0;
  return detail({ ...state, screen: "detail", lesson, custom, conflict: selected === void 0 ? void 0 : { row, col } });
}
function detail(view) {
  const { lesson, custom, week } = view;
  const actions = custom ? [button("manage_custom", "管理这条自定义课程", "修改课程和周次，或停用、删除规则")] : [
    button("edit", "编辑本次课程"),
    button("edit_all", "编辑整门课程", "调整本学期该课程的名称、教师和地点"),
    button("hide", "隐藏本次课程"),
    button("hide_all", "隐藏整门课程")
  ];
  return frame(
    view,
    section("detail_view", "课程详情", {
      id: "lesson",
      type: "record",
      label: lesson.name,
      hint: `第 ${week} 周 · ${period(lesson)}`,
      detail: `${lesson.room || "地点待定"} · ${lesson.teacher || "教师待定"}`,
      badge: custom ? "自定义" : ""
    }),
    section("actions", "显示规则", ...actions, button("overlap", "在该时段添加课程")),
    section("detail_footer", "", button("back", view.conflict ? "返回冲突列表" : "返回周课表"))
  );
}
var monthIndex = (timestamp) => {
  const d = new Date(timestamp);
  return d.getUTCFullYear() * 12 + d.getUTCMonth();
};
function calendar(view, data, month) {
  const { term, start, weeks, counts } = data;
  const origin2 = midnight(start);
  const first = monthIndex(origin2);
  const last = monthIndex(origin2 + (weeks * 7 - 1) * dayMs);
  const shown = month ?? monthIndex(monday(start, view.week) + 3 * dayMs);
  check5(shown >= first && shown <= last);
  const rows = [];
  const cells2 = [];
  const currentDay = today();
  let firstWeek = 0;
  for (let week = 1; week <= weeks; week++) {
    const startOfWeek = monday(start, week);
    if (monthIndex(startOfWeek) > shown || monthIndex(startOfWeek + 6 * dayMs) < shown) continue;
    if (!firstWeek) firstWeek = week;
    const row = rows.length;
    rows.push(String(week));
    for (let col = 0; col < 7; col++) {
      const stamp = startOfWeek + col * dayMs;
      if (monthIndex(stamp) !== shown) continue;
      const count2 = counts[week - 1]?.[col];
      const label3 = currentDay === stamp ? "今天" : String(new Date(stamp).getUTCDate());
      const hint = count2 === void 0 ? "未读" : count2 ? count2 + "次" : "无课";
      cells2.push({ row, col, label: label3, hint, tone: count2 ? "accent" : "normal" });
    }
  }
  return frame(
    { ...current(view), screen: "calendar", month: shown, firstWeek },
    section(
      "calendar_view",
      "教学日历",
      {
        id: "month",
        type: "pager",
        label: `${Math.floor(shown / 12)} 年 ${shown % 12 + 1} 月`,
        index: shown - first + 1,
        count: last - first + 1
      },
      { id: "term", type: "text", label: term, hint: "左侧为教学周。点按日期打开该周课表，未读周将在打开后统计课次。" }
    ),
    section("dates", "", { id: "calendar", type: "grid", label: "选择教学周", rows, columns: days, cells: cells2, empty: 0 }),
    section("calendar_footer", "", button("back", `返回第 ${view.week} 周`))
  );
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
  return `${period({ day, first, last })} · ${scope(rule)}`;
}
function rules(view, reply4, notice = "") {
  const nodes = [button("add", "添加自定义课程", "显示规则只作用于当前学期，原课表保持不变")];
  if (notice) nodes.unshift({ id: "notice", type: "text", label: shorten(notice) });
  if (!reply4.rules.length) nodes.push({
    id: "empty",
    type: "text",
    label: "还没有规则",
    hint: "也可以点按课程隐藏或修改，点按空格添加。"
  });
  return frame(
    { week: view.week, weeks: reply4.weeks, version: reply4.version, screen: "rules" },
    section("rules_view", "课表规则", ...nodes),
    ...reply4.rules.map((item, index) => section(
      "entry_" + index,
      "",
      button("rule_" + index, (item.enabled ? "" : "已停用 · ") + description(item), `${titles[item.kind]} · ${when(item)}`)
    )),
    section("rules_footer", "", button("back", "返回周课表"))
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
  const fields4 = course3 ? values(course3) : [];
  if (kind === "add") fields4.push(String(day), String(first), String(last));
  if (kind !== "editAll") fields4.push(weeks.join(","));
  return editor({ ...current(view), screen: "editor", origin: view.origin, kind, id: id2, day, first, last }, fields4);
}
function schema({ kind }) {
  const fields4 = [];
  if (kind !== "hide") fields4.push(["课程名称", 80], ["上课地点", 48], ["任课教师", 48]);
  if (kind === "add") fields4.push(["星期（周一至周日填 1–7）", 1], ["开始节次", 2], ["结束节次", 2]);
  if (kind !== "editAll") fields4.push(["教学周", 96]);
  return fields4;
}
function editor(view, values2, error = "") {
  const fields4 = schema(view).map(([label3, max], i) => ({ label: label3, max, value: values2[i] }));
  const note = view.kind === "editAll" ? { id: "hint", type: "text", label: "应用到全学期", hint: "原课程名称相同的所有课次都会更新，时间保持不变。" } : {
    id: "hint",
    type: "text",
    label: `教学周可选 1–${view.weeks}`,
    hint: "可填本周、单周、双周、全学期，或输入周次，如 1,3,5-8。"
  };
  const form = { id: "save", type: "form", label: titles[view.kind], fields: fields4, submit: "保存规则" };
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
  const { id: id2, kind, target } = view;
  const weeks = kind === "editAll" ? [] : weeksFor(view, values2[values2.length - 1]);
  if (kind !== "editAll" && !weeks.length) return "请检查教学周，周次须在本学期范围内。";
  if (kind === "hide") return { id: id2, kind, weeks };
  const [name, room, teacher] = values2;
  if (!name) return "请填写课程名称。";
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
var ReadError = class extends Error {
};
function failure(view, reason) {
  return frame({ ...current(view), screen: "failure" }, section("failure_view", "", {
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
  async function read(request4) {
    const reply4 = await ctx.call(scheduleWorkspace, request4);
    if (reply4.op === "error") throw new ReadError(reply4.message);
    return reply4;
  }
  async function load(number, refresh = false) {
    reading = number;
    const reply4 = await read(refresh ? { op: "week", week: number, refresh } : { op: "week", week: number });
    check5(reply4.op === "week");
    return reply4;
  }
  async function list2() {
    const reply4 = await read({ op: "rules", week });
    check5(reply4.op === "rules");
    return reply4;
  }
  async function mutate(request4) {
    check5((await read(request4)).op === "saved");
  }
  try {
    if (target === "" || target === "@refresh" || target === "@tick" || target === "retry" || target === "first") {
      return weekly(await load(target === "first" ? 1 : week, target === "@refresh" || target === "retry"));
    }
    if (screen === "week" && target === "week" && value !== "open") {
      check5(value === "next" ? week < weeks : value === "previous" && week > 1);
      return weekly(await load(week + (value === "next" ? 1 : -1)));
    }
    if (screen === "week" && target === "week" || screen === "calendar") {
      if (screen === "calendar") {
        if (back || target === "month" && value === "open") return weekly(await load(week));
        if (target === "calendar") {
          const [row] = coordinates(value);
          const number = view.firstWeek + row;
          check5(number <= weeks);
          return weekly(await load(number));
        }
        check5(target === "month" && (value === "next" || value === "previous"));
      }
      const data = await read({ op: "calendar", week });
      check5(data.op === "calendar");
      return calendar(view, data, screen === "calendar" ? view.month + (value === "next" ? 1 : -1) : void 0);
    }
    if (screen === "week" && target === "grid" || screen === "conflicts" && !back) {
      const [row, col] = screen === "conflicts" ? [view.row, view.col] : coordinates(value);
      if (screen === "conflicts") check5(/^pick_\d+$/.test(target));
      const reply4 = await load(week);
      if (reply4.version !== version) return weekly(reply4, "课表已变化，请重新选择。");
      return occupied(reply4, row, col, screen === "conflicts" ? Number(target.slice(5)) : void 0) ?? add(view, col + 1, row + 1);
    }
    if (screen === "editor" && target === "save") {
      const fields4 = JSON.parse(value);
      const draft = submission(view, fields4);
      if (typeof draft === "string") return editor(view, fields4, draft);
      try {
        await mutate({ op: "save", week, version, rule: draft });
      } catch (error) {
        if (error instanceof ReadError) return editor(view, fields4, error.message);
        throw error;
      }
      if (view.id) return rules(view, await list2(), "规则已更新");
      return weekly(await load(week), "规则已保存");
    }
    check5(value === "");
    if (back) {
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
        return occupied(reply4, view.conflict.row, view.conflict.col) ?? weekly(reply4);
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
      check5(/^rule_\d+$/.test(target));
      const reply4 = await list2();
      const rule = reply4.rules[Number(target.slice(5))];
      if (!rule || reply4.version !== version) return rules(view, reply4, "规则已变化，请重新选择。");
      return ruleInfo({ ...original, screen: "rule", rule });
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
    if (error instanceof ReadError) return failure({ ...original, week: reading }, error.message);
    if (error instanceof ServiceError || error instanceof SyntaxError || error instanceof TypeError && !(error instanceof NavigationError)) {
      return failure({ ...original, week: reading }, "请在插件设置中检查课表服务和课程来源，试读成功后重试。");
    }
    throw error;
  }
  throw new TypeError("Invalid schedule navigation");
}
var invoke = definePage({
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
