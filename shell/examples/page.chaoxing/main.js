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
  const { status: status2 } = value;
  if (status2 === "ok") return { status: status2, count: integer(value.count) };
  check((status2 === "changed" || status2 === "unavailable") && value.count === null);
  return { status: status2, count: null };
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
  const remaining2 = Math.max(0, (total.count ?? 0) - offset);
  check(remaining2 === 0 ? items.length === 0 : items.length > 0 && items.length <= remaining2);
  const next = items.length < remaining2 ? offset + items.length : null;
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
function connect(settings, exchange) {
  async function send(request2) {
    const result = JSON.parse(exchange(encode(request2)));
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
      }
    },
    chaoxing: {
      async read(request2) {
        const query = chaoxingRecords.request(request2);
        const text2 = await send({ op: "chaoxing", ...query, offset: String(query.offset) });
        return text2 === null ? null : decodeSnapshot(query, text2);
      }
    },
    async call(service, request2) {
      const query = service.request(request2);
      const payload = encode(query);
      const text2 = await send({ op: "call", capability: service.capability, payload });
      if (text2 === null) throw new ServiceError("missing_reply");
      return service.reply(JSON.parse(text2), query);
    }
  };
}
function definePlugin(plugin) {
  return async function invoke2(input, exchange) {
    const context = connect(input.settings, exchange);
    try {
      await plugin.activate?.(context);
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
var hidden = /[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u;
function utf8Size(value) {
  let bytes = 0;
  for (const char of value) {
    const code = char.codePointAt(0);
    bytes += code < 128 ? 1 : code < 2048 ? 2 : code < 65536 ? 3 : 4;
  }
  return bytes;
}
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
  check2(typeof value === "string" && (optional || value.length > 0) && value.length <= max && value.trim() === value && !hidden.test(value), "label");
}
function list(items, max) {
  check2(Array.isArray(items) && items.length >= 1 && items.length <= max, "list size");
  return items;
}
function checkFrame(raw, requireRender) {
  check2(raw.length <= 16384 && utf8Size(raw) <= 16384, "frame size");
  const fields2 = ["id", "type", "label", "hint"];
  const interactive = [...fields2, "enabled"];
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
        return only(item, fields2);
      case "record":
        only(item, [...fields2, "detail", "badge", "tone"]);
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
        only(item, [...fields2, "value"]);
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
      async run(context) {
        const event = readEvent(input.payload);
        const frame2 = JSON.stringify(await page.render(context, event));
        checkFrame(frame2, event.target === "" || hostUpdate(event.target));
        return frame2;
      }
    });
    if (input.kind === "call") return service({ ...input, kind: "call" }, exchange);
    if (input.kind !== "page" || input.capability !== "") throw new ServiceError("unsupported_service");
    const frame = await service({ ...input, kind: "run" }, exchange);
    const ack = JSON.parse(exchange(frame));
    if (!ack || typeof ack !== "object" || !("ok" in ack)) throw new ServiceError("invalid_reply");
    if (ack.ok === false && "error" in ack && typeof ack.error === "string") throw new ServiceError(ack.error);
    if (ack.ok !== true || !("value" in ack) || ack.value !== null) throw new ServiceError("invalid_reply");
    return "rendered";
  };
}
function status(item) {
  if (item.status === "ok") return `共 ${item.count} 条`;
  return item.status === "changed" ? "来源格式已变化" : "暂时无法读取";
}
function clock(ms) {
  const date = new Date(ms + 8 * 36e5);
  if (!Number.isFinite(date.getTime())) return "时间未知";
  const pair = (value) => String(value).padStart(2, "0");
  return `${date.getUTCFullYear()}-${pair(date.getUTCMonth() + 1)}-${pair(date.getUTCDate())} ${pair(date.getUTCHours())}:${pair(date.getUTCMinutes())}`;
}
function offsetOf(trail) {
  if (typeof trail !== "string" || !/^[1-9a-k]{0,999}$/.test(trail)) throw new TypeError("Invalid page trail");
  const offset = Array.from(trail).reduce((sum, digit) => sum + parseInt(digit, 36), 0);
  if (offset >= 1e3) throw new TypeError("Invalid page offset");
  return offset;
}
function turnPage(target, trail, step) {
  if (target === "previous" && trail) return trail.slice(0, -1);
  if (target === "next" && step !== null && Number.isInteger(step) && step >= 1 && step <= 20) {
    return trail + step.toString(36);
  }
  throw new TypeError("Invalid page action");
}
function paging(trail, next) {
  const actions = [];
  if (trail) actions.push({ id: "previous", type: "button", label: "上一页" });
  if (next !== null) actions.push({ id: "next", type: "button", label: "下一页" });
  return actions;
}
function navigate({ target, value, state }) {
  if (!state && (!target || target === "@refresh" || target === "@tick")) {
    return { tab: "assignments", order: "deadline", filter: "all", trail: "" };
  }
  const { tab, order, filter, trail, step, total, count: count2 } = JSON.parse(state);
  if (!["assignments", "exams"].includes(tab) || !["deadline", "course"].includes(order) || !["all", "urgent"].includes(filter)) throw new TypeError("Invalid chaoxing view");
  const first = { tab, order, filter, trail: "" };
  if (value === "0" || value === "1") {
    if (target === "tab") return { ...first, tab: value === "1" ? "exams" : "assignments" };
    if (tab === "assignments" && target === "order") return { ...first, order: value === "1" ? "course" : "deadline" };
    if (tab === "assignments" && target === "urgent") return { ...first, filter: value === "1" ? "urgent" : "all" };
  } else if (value === "") {
    if (target === "@refresh") return first;
    return { ...first, total, count: count2, trail: target === "@tick" ? trail : turnPage(target, trail, step) };
  }
  throw new TypeError("Invalid chaoxing action");
}
function tabs(view) {
  return { id: "navigation", title: "", nodes: [{
    id: "tab",
    type: "tabs",
    label: "学习",
    options: ["作业", "考试"],
    selected: view.tab === "assignments" ? 0 : 1
  }] };
}
function overview(view, summary) {
  const sync = { id: "synced", type: "text", label: `更新于 ${clock(summary.fetchedAt)}` };
  if (view.tab === "exams") return [{ id: "snapshot", title: "", nodes: [sync] }];
  const nodes = [{
    id: "totals",
    type: "metrics",
    label: "作业概览",
    labels: ["待交作业", "课程总数"],
    values: [String(summary.assignments.count ?? "—"), String(summary.courses.count ?? "—")]
  }, sync];
  if (summary.courses.status !== "ok") {
    nodes.push({ id: "course_notice", type: "text", label: "课程" + status(summary.courses) });
  }
  return [
    { id: "snapshot", title: "", nodes },
    { id: "filters", title: "", nodes: [
      { id: "order", type: "tabs", label: "作业排序", options: ["按紧急度", "按课程"], selected: view.order === "course" ? 1 : 0 },
      { id: "urgent", type: "toggle", label: "只看紧急作业", hint: "距截止不足 24 小时", checked: view.filter === "urgent" ? 1 : 0 }
    ] }
  ];
}
function remaining(ms) {
  if (ms <= 0) return "已截止";
  const minutes = Math.floor(ms / 6e4);
  const hours = Math.floor(minutes / 60);
  if (hours >= 24) return `剩余 ${Math.floor(hours / 24)} 天 ${hours % 24} 小时`;
  if (hours > 0) return `剩余 ${hours} 小时 ${minutes % 60} 分钟`;
  return minutes > 0 ? `剩余 ${minutes} 分钟` : "不足 1 分钟";
}
function rows(page, now) {
  if (page.section === "assignments") return page.items.map((item, index) => {
    const ms = item.deadline - now;
    return {
      id: "row_" + (page.offset + index),
      type: "record",
      label: item.title,
      hint: item.course || "课程未标注",
      detail: (item.approximateDeadline ? "预计截止 " : "截止 ") + clock(item.deadline),
      badge: remaining(ms),
      tone: ms > 0 && ms < 864e5 ? "urgent" : "normal"
    };
  });
  if (page.section === "exams") return page.items.map((item, index) => ({
    id: "row_" + (page.offset + index),
    type: "record",
    label: item.title,
    hint: item.course || "课程未标注",
    detail: item.time || "考试时间未标注",
    badge: item.status || "状态未标注"
  }));
  throw new TypeError("Unexpected record type");
}
function cardId(item, seen) {
  const key = JSON.stringify(item);
  let hash = 0;
  for (let i = 0; i < key.length; i++) hash = hash * 31 + key.charCodeAt(i) | 0;
  const occurrence = seen.get(hash) ?? 0;
  seen.set(hash, occurrence + 1);
  return `card_${(hash >>> 0).toString(36)}_${occurrence}`;
}
async function readPage(ctx, view) {
  const offset = offsetOf(view.trail);
  const result = await ctx.call(chaoxingRecords, view.tab === "assignments" ? { section: view.tab, offset, order: view.order, filter: view.filter } : { section: view.tab, offset });
  if (result.section !== view.tab) throw new TypeError("Unexpected section");
  return result;
}
function render(view, sections, step = null) {
  return { op: "render", state: JSON.stringify({ ...view, step }), sections: [tabs(view), ...sections] };
}
async function load(ctx, view) {
  const summary = await ctx.call(chaoxingRecords, { section: "summary", offset: 0 });
  if (summary.section !== "summary") throw new TypeError("Expected summary");
  const sections = overview(view, summary);
  const pageName = view.tab === "exams" ? "考试" : view.filter === "urgent" ? "紧急作业" : "待交作业";
  const total = summary[view.tab].count;
  if (view.trail && view.total !== total) view = { ...view, trail: "" };
  let page = total !== null ? await readPage(ctx, view) : null;
  if (page && page.offset && page.count && (view.count !== page.count || !page.items.length)) {
    view = { ...view, trail: "" };
    page = await readPage(ctx, view);
  }
  if (!page || !page.items.length) {
    const label2 = page?.status === "ok" ? "暂无" + pageName : pageName + status(page ?? summary[view.tab]);
    sections.push({ id: "notice", title: "", nodes: [{ type: "text", id: "message", label: label2 }] });
    return render({ ...view, trail: "", total: void 0, count: void 0 }, sections);
  }
  const title = `${pageName} · ${page.offset + 1}–${page.offset + page.items.length} / ${page.count}`;
  const seen = /* @__PURE__ */ new Map();
  for (const [index, row] of rows(page, Date.now()).entries()) {
    sections.push({ id: cardId(page.items[index], seen), title: index === 0 ? title : "", nodes: [row] });
  }
  const actions = paging(view.trail, page.next);
  if (actions.length) sections.push({ id: "actions", title: "", nodes: actions });
  return render(
    { ...view, total: total ?? void 0, count: page.count ?? void 0 },
    sections,
    page.next === null ? null : page.next - page.offset
  );
}
var invoke = definePage({
  async render(ctx, event) {
    const view = navigate(event);
    try {
      return await load(ctx, view);
    } catch (error) {
      if (!(error instanceof ServiceError)) throw error;
      const missing = error.code === "missing_reply";
      return render({ ...view, trail: "" }, [{ id: "account", title: "", nodes: [{
        id: "setup",
        type: "text",
        label: missing ? "暂无学习通缓存" : "暂时无法读取学习记录",
        hint: missing ? "请在顶栏同步后重试。" : "请确认已选择学习通适配器、登录并授权，再同步重试。"
      }] }]);
    }
  }
});
export {
  invoke
};
