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
  async function send(request3) {
    if (trial2 && (request3.capability !== trial2.capability || request3.op !== "sources" && request3.op !== "call")) {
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
      async read(request3) {
        const query = chaoxingRecords.request(request3);
        const text2 = await send({ op: "chaoxing", ...query, offset: String(query.offset) });
        return text2 === null ? null : decodeSnapshot(query, text2);
      }
    },
    call: (service, request3) => call(service, request3),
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
    async callSource(service, source, request3) {
      if (!isSource(source)) throw new ServiceError("invalid_source");
      return call(service, request3, source);
    }
  };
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
        const summary = await plugin.trial(context, trial2.capability);
        if (!trial2.called || !isLabel(summary, 120)) throw new ServiceError("invalid_trial");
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
  return target === "@tick" || target === "@refresh";
}
function readEvent(payload) {
  const event = JSON.parse(payload);
  only(event, ["state", "target", "value"]);
  checkState(event.state);
  check2(typeof event.target === "string" && typeof event.value === "string", "event");
  if (event.target === "") check2(event.state === "" && event.value === "", "initial event");
  else if (hostUpdate(event.target)) check2(event.value === "", "host event");
  else check2(id.test(event.target) && /^(?:[0-3])?$/.test(event.value), "event");
  return Object.freeze(event);
}
function label(value, max, optional = false) {
  check2(isLabel(value, max, optional), "label");
}
function list(items, max) {
  check2(Array.isArray(items) && items.length >= 1 && items.length <= max, "list size");
  return items;
}
function checkFrame(raw, requireRender) {
  check2(raw.length <= 16384 && utf8Size(raw) <= 16384, "frame size");
  const fields3 = ["id", "type", "label", "hint"];
  const interactive = [...fields3, "enabled"];
  const frame = JSON.parse(raw);
  checkState(frame.state);
  const ids = /* @__PURE__ */ new Set();
  let count2 = 0;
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
      case "text":
        return only(item, fields3);
      case "record":
        only(item, [...fields3, "detail", "badge", "tone"]);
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
        only(item, [...fields3, "value"]);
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
  if (frame.op === "render") {
    only(frame, ["op", "sections", "state"]);
    for (const section of list(frame.sections, 32)) {
      only(section, ["id", "title", "nodes"]);
      unique(section.id);
      label(section.title, 40, true);
      list(section.nodes, 16).forEach(node);
    }
  } else {
    check2(frame.op === "patch" && !requireRender, "patch");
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
      async run(context) {
        const event = readEvent(input.payload);
        const frame2 = JSON.stringify(await page.render(context, event));
        checkFrame(frame2, event.target === "" || hostUpdate(event.target));
        return frame2;
      }
    });
    if (input.kind === "call" || input.kind === "trial") return service({ ...input, kind: input.kind }, exchange);
    if (input.kind !== "page" || input.capability !== "") throw new ServiceError("unsupported_service");
    const frame = await service({ ...input, kind: "run" }, exchange);
    const ack = JSON.parse(exchange(frame));
    if (!ack || typeof ack !== "object" || !("ok" in ack)) throw new ServiceError("invalid_reply");
    if (ack.ok === false && "error" in ack && typeof ack.error === "string") throw new ServiceError(ack.error);
    if (ack.ok !== true || !("value" in ack) || ack.value !== null) throw new ServiceError("invalid_reply");
    return "rendered";
  };
}
function check3(ok) {
  if (!ok) throw new TypeError("Invalid weekly schedule");
}
function fields2(value, keys) {
  check3(value !== null && typeof value === "object" && !Array.isArray(value) && Object.keys(value).length === keys.length && keys.every((key) => Object.prototype.hasOwnProperty.call(value, key)));
}
function integer2(value, max) {
  check3(typeof value === "number" && Number.isInteger(value) && value >= 1 && value <= max);
  return value;
}
function request2(value) {
  fields2(value, ["week"]);
  return { week: integer2(value.week, 30) };
}
function course2(value) {
  fields2(value, ["id", "name", "teacher", "room", "day", "first", "last"]);
  const { id: id2, name, teacher, room } = value;
  check3(isLabel(id2, 48) && isLabel(name, 80) && isLabel(teacher, 48, true) && isLabel(room, 48, true));
  const first = integer2(value.first, 16);
  const last = integer2(value.last, 16);
  check3(first <= last);
  return { id: id2, name, teacher, room, day: integer2(value.day, 7), first, last };
}
function reply2(value, query) {
  fields2(value, ["term", "start", "weeks", "week", "courses"]);
  const { term, start } = value;
  check3(isLabel(term, 48));
  check3(typeof start === "string" && /^\d{4}-\d{2}-\d{2}$/.test(start) && !start.startsWith("0000"));
  const monday = /* @__PURE__ */ new Date(start + "T00:00:00Z");
  check3(monday.getUTCDay() === 1 && monday.toISOString().slice(0, 10) === start);
  const weeks = integer2(value.weeks, 30);
  const week = integer2(value.week, weeks);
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
function navigate({ state, target, value }) {
  const initial = { week: 1, weeks: 1 };
  const update = target === "@refresh" || target === "@tick";
  if (!state && (!target || update)) return initial;
  const { week, weeks } = JSON.parse(state);
  if (!value && Number.isInteger(week) && Number.isInteger(weeks) && 1 <= week && week <= weeks && weeks <= 30) {
    if (target === "next" && week < weeks) return { week: week + 1, weeks };
    if (target === "previous" && week > 1) return { week: week - 1, weeks };
    if (target === "first") return initial;
    if (update || target === "retry") return { week, weeks };
  }
  throw new TypeError("Invalid week navigation");
}
function render({ term, start, week, weeks, courses }) {
  const monday = Date.parse(start + "T00:00:00Z") + (week - 1) * 7 * 864e5;
  const date = (offset) => new Date(monday + offset * 864e5).toISOString().split("T")[0];
  const clashes = conflicts(courses);
  const sections = [
    { id: "overview", title: "", nodes: [
      {
        id: "totals",
        type: "metrics",
        label: "本周概览",
        labels: ["教学周", "上课次数", "冲突课次"],
        values: [`第 ${week} 周`, String(courses.length), String(clashes.size)]
      },
      { id: "term", type: "text", label: `${term} · 共 ${weeks} 周`, hint: `${date(0)} 至 ${date(6)}` }
    ] },
    { id: "navigation", title: "", nodes: [
      { id: "previous", type: "button", label: "上一周", enabled: week > 1 ? 1 : 0 },
      { id: "next", type: "button", label: "下一周", enabled: week < weeks ? 1 : 0 }
    ] }
  ];
  if (!courses.length) sections.push({ id: "empty", title: "", nodes: [
    { id: "message", type: "text", label: "本周无课" }
  ] });
  for (const [index, course3] of [...courses].sort(chronological).entries()) {
    const clash = clashes.has(course3.id);
    sections.push({ id: `card_${week}_${index}`, title: "", nodes: [{
      id: "course_" + index,
      type: "record",
      label: course3.name,
      hint: period(course3),
      detail: `${course3.room || "地点待定"} · ${course3.teacher || "教师待定"}`,
      badge: clash ? "时间冲突" : "",
      tone: clash ? "urgent" : "normal"
    }] });
  }
  return { op: "render", state: JSON.stringify({ week, weeks }), sections };
}
var invoke = definePage({
  trial: trial(scheduleService),
  async render(ctx, event) {
    const view = navigate(event);
    try {
      return render(await ctx.call(scheduleService, { week: view.week }));
    } catch (error) {
      if (!(error instanceof ServiceError || error instanceof TypeError || error instanceof SyntaxError)) throw error;
      return { op: "render", state: JSON.stringify(view), sections: [{ id: "notice", title: "", nodes: [
        {
          id: "message",
          type: "text",
          label: `无法读取第 ${view.week} 周课表`,
          hint: "请在插件设置中检查课表服务和课程来源，试读成功后重试。"
        },
        { id: "retry", type: "button", label: "重试" },
        { id: "first", type: "button", label: "返回第 1 周", enabled: view.week > 1 ? 1 : 0 }
      ] }] };
    }
  }
});
export {
  invoke
};
