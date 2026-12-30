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
async function serve(service, request2, handler) {
  if (service.capability !== request2.capability) throw new ServiceError("unsupported_service");
  const query = service.request(JSON.parse(request2.payload));
  return encode(service.reply(await handler(query), query));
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
var names = { courses: "课程", assignments: "待交作业", exams: "考试" };
var sections = ["courses", "assignments", "exams"];
function clip(text2, max) {
  if (text2.length <= max) return text2;
  return text2.slice(0, max - 1).replace(/[\uD800-\uDBFF]$/, "").trimEnd() + "…";
}
function summary(snapshot) {
  return {
    op: "render",
    state: "",
    sections: [
      { id: "snapshot", title: "学习通", nodes: [{
        id: "synced",
        type: "text",
        label: `同步于 ${clock(snapshot.fetchedAt)}`,
        hint: "待交作业已排除到期项。时间均为北京时间，可在顶栏或账号页同步。"
      }] },
      { id: "preview", title: "记录预览", nodes: sections.map((section) => ({
        id: section,
        type: "button",
        label: names[section],
        hint: status(snapshot[section]),
        enabled: snapshot[section].status === "ok" ? 1 : 0
      })) }
    ]
  };
}
function navigate({ target, state }) {
  if (!target || target === "back" || target === "@refresh" || target === "@tick" && !state) {
    return { query: { section: "summary", offset: 0 }, trail: "" };
  }
  if (target === "courses" || target === "assignments" || target === "exams") {
    return { query: { section: target, offset: 0 }, trail: "" };
  }
  const cursor = JSON.parse(state);
  if (!sections.includes(cursor.section)) throw new TypeError("Invalid chaoxing section");
  const trail = target === "@tick" ? cursor.trail : turnPage(target, cursor.trail, cursor.step);
  return { query: { section: cursor.section, offset: offsetOf(trail) }, trail, count: cursor.count };
}
function records(page) {
  const row = (index, title, hint) => ({
    type: "text",
    id: "row_" + (page.offset + index),
    label: clip(title, 64),
    hint: clip(hint, 160)
  });
  switch (page.section) {
    case "courses":
      return page.items.map((item, index) => row(index, item.name, ""));
    case "assignments":
      return page.items.map((item, index) => {
        const deadline = (item.approximateDeadline ? "预计截止 " : "截止 ") + clock(item.deadline);
        return row(index, item.title, [deadline, item.course].filter(Boolean).join(" · "));
      });
    case "exams":
      return page.items.map((item, index) => row(index, item.title, [item.time, item.status, item.course].filter(Boolean).join(" · ")));
  }
}
function preview(page, trail) {
  const rows = records(page);
  const header = names[page.section];
  const groups = [];
  if (!rows.length) {
    const empty = page.offset ? "记录已更新，请返回概览重新查看" : `暂无${header}记录`;
    groups.push({ id: "empty", title: header, nodes: [{
      id: "message",
      type: "text",
      label: page.status === "ok" ? empty : status(page)
    }] });
  }
  for (let i = 0; i < rows.length; i += 16) {
    const title = `${header} · ${page.offset + 1}–${page.offset + rows.length} / ${page.count}`;
    groups.push({ id: "group_" + i, title: i === 0 ? title : "", nodes: rows.slice(i, i + 16) });
  }
  const actions = paging(trail, page.next);
  actions.push({ id: "back", type: "button", label: "返回概览" });
  const step = page.next === null ? null : page.next - page.offset;
  const state = JSON.stringify({ section: page.section, trail, step, count: page.count });
  return { op: "render", state, sections: [...groups, { id: "actions", title: "", nodes: actions }] };
}
var invoke = definePage({
  async render(ctx, event) {
    const { query, trail, count: count2 } = navigate(event);
    let snapshot = await ctx.chaoxing.read(query);
    if (snapshot?.section === "assignments" && trail && snapshot.count !== count2) {
      snapshot = await ctx.chaoxing.read({ section: "assignments", offset: 0 });
    }
    if (snapshot === null) return {
      op: "render",
      state: "",
      sections: [{ id: "account", title: "学习通", nodes: [{
        type: "text",
        id: "setup",
        label: "尚无可用的学习记录",
        hint: "请在插件详情确认学习通已登录并授权。可在顶栏或账号页同步记录。"
      }] }]
    };
    return snapshot.section === "summary" ? summary(snapshot) : preview(snapshot, snapshot.offset ? trail : "");
  },
  call(ctx, input) {
    return serve(chaoxingRecords, input, async (query) => {
      const snapshot = await ctx.chaoxing.read(query);
      if (snapshot === null) throw new ServiceError("missing_reply");
      return snapshot;
    });
  }
});
export {
  invoke
};
