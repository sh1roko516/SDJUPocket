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
      async query(session2, operation, params) {
        const text2 = await send({ op: "query", session: session2, operation, params: encode(params) });
        if (text2 === null) throw new ServiceError("missing_reply");
        return text2;
      },
      async propose(session2, operation, params) {
        const ack = await send({ op: "propose", session: session2, operation, params: encode(params) });
        if (ack !== null) throw new ServiceError("invalid_reply");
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
var session = "sdju.jwgl.session@1";
function label2(value, max = 48) {
  return typeof value === "string" && value.length > 0 && value.length <= max && value.trim() === value && !/[\p{Cc}\p{Cf}\p{Cs}\p{Zl}\p{Zp}]/u.test(value);
}
function decode(text2) {
  const data = JSON.parse(text2);
  if (!data || !label2(data.term, 32) || !Number.isSafeInteger(data.limit) || data.limit <= 0 || !Array.isArray(data.courses) || data.courses.length > 12) throw new TypeError("Invalid selection");
  const ids = /* @__PURE__ */ new Set();
  for (const course2 of data.courses) {
    if (!course2 || typeof course2.id !== "string" || !/^[A-Z][A-Z0-9]{0,23}$/.test(course2.id) || ids.has(course2.id) || !label2(course2.name) || !label2(course2.teacher) || !label2(course2.time) || !Number.isSafeInteger(course2.credits) || course2.credits <= 0 || !Number.isSafeInteger(course2.remaining) || course2.remaining < 0 || typeof course2.selected !== "boolean" || typeof course2.conflict !== "boolean") {
      throw new TypeError("Invalid course");
    }
    ids.add(course2.id);
  }
  return data;
}
function tab({ target, state, value }) {
  if (!state && (!target || target === "@refresh" || target === "@tick")) return "0";
  if (state === "0" || state === "1") {
    if (target === "tab" && (value === "0" || value === "1")) return value;
    if (target !== "tab" && !value) return state;
  }
  throw new TypeError("Invalid selection event");
}
function render(state, body) {
  return { op: "render", state, sections: [
    { id: "navigation", title: "", nodes: [
      { id: "tab", type: "tabs", label: "模拟选课", options: ["选课", "已选"], selected: Number(state) }
    ] },
    ...body,
    { id: "actions", title: "", nodes: [{ id: "refresh", type: "button", label: "重新查询" }] }
  ] };
}
function notice(label3, hint) {
  return { id: "notice", title: "", nodes: [{ id: "message", type: "text", label: label3, hint }] };
}
function status(course2, available) {
  if (course2.selected) return "已选";
  if (!course2.remaining) return "已满";
  if (course2.conflict) return "时间冲突";
  if (course2.credits > available) return "超出学分上限";
  return "";
}
var invoke = definePage({
  async render(ctx, event) {
    const state = tab(event);
    let data;
    try {
      data = decode(await ctx.session.query(session, "demo.selection.read", {}));
    } catch (error) {
      if (error instanceof ServiceError) {
        return render(state, [notice("暂时无法查询模拟课程", "请检查模拟会话和查询授权后重试。")]);
      }
      if (!(error instanceof SyntaxError || error instanceof TypeError)) throw error;
      return render(state, [notice("模拟课程数据异常", "请重新查询后再选课。")]);
    }
    const selected = data.courses.filter((course2) => course2.selected);
    const credits = selected.reduce((sum, course2) => sum + course2.credits, 0);
    const body = [{ id: "overview", title: "", nodes: [
      {
        id: "totals",
        type: "metrics",
        label: "选课概览",
        labels: ["已选门数", "已选学分", "学分上限"],
        values: [String(selected.length), String(credits), String(data.limit)]
      },
      { id: "term", type: "text", label: `${data.term} · 无截止时间 · 不影响真实选课` }
    ] }];
    const enrolled = state === "1";
    const courses = enrolled ? selected : data.courses;
    if (!courses.length) body.push(enrolled ? notice("还没有已选课程", "切换到「选课」挑选一门课程。") : notice("本学期暂无课程", "可稍后重新查询。"));
    for (const course2 of courses) {
      const key = course2.id.toLowerCase();
      const badge = status(course2, data.limit - credits);
      const nodes = [{
        id: "course_" + key,
        type: "record",
        label: course2.name,
        hint: `${course2.id} · ${course2.teacher} · ${course2.credits} 学分`,
        detail: course2.time,
        badge: badge || `余 ${course2.remaining} 名`
      }];
      if (enrolled || !badge) {
        const id2 = (enrolled ? "drop_" : "add_") + key;
        nodes.push({ id: id2, type: "button", label: (enrolled ? "退课 · " : "选课 · ") + course2.name });
        if (event.target === id2) {
          await ctx.session.propose(session, enrolled ? "demo.selection.drop" : "demo.selection.add", { id: course2.id });
        }
      }
      body.push({ id: "card_" + key, title: "", nodes });
    }
    return render(state, body);
  }
});
export {
  invoke
};
