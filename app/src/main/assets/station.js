// This function runs only in one of the three authorized top-level documents.
// Return a small set of visible fields, never HTML, cookies or API responses.
(function (path, waybill, phase) {
    "use strict";
    const alternateSearch = path.endsWith("/school-search-ssr") && location.pathname === path.slice(0, -4);
    if (window !== top || (location.pathname !== path && !alternateSearch) ||
        !["https://pages-fast.m.taobao.com", "https://pages.m.taobao.com"].includes(location.origin)) return null;
    const one = (root, selector) => root && root.querySelector(selector);
    const visible = n => !!(n && n.getClientRects().length && getComputedStyle(n).visibility !== "hidden");
    const text = node => (node && node.innerText || "").trim().replace(/\s+/g, " ").slice(0, 160);
    const field = (root, name) => text(one(root, '[class^="' + name + '--"],[class*=" ' + name + '--"]'));
    // Inspect only our own same-origin pending page, never an authentication frame.
    let doc = document;
    if (path.endsWith("/home")) {
        const frame = document.getElementById("pickup-pending");
        if (frame) {
            // The host page records a completed cross-origin frame load (login page).
            if (document.documentElement?.dataset?.pickupFrame === "cross-origin") return {kind:"login"};
            doc = frame.contentDocument;
            if (!doc || doc.location.origin !== location.origin || doc.location.pathname !== path) return null;
        }
    }
    for (const frame of doc.querySelectorAll("iframe[src]")) {
        if (!visible(frame)) continue;
        const bounds = frame.getBoundingClientRect();
        if (bounds.width < 40 || bounds.height < 40 || bounds.right <= 0 || bounds.bottom <= 0 ||
            bounds.top >= innerHeight || bounds.left >= innerWidth) continue;
        const host = new URL(frame.src, location.href).hostname;
        if (["login.m.taobao.com", "login.taobao.com", "passport.taobao.com", "login.tmall.com"].includes(host)) {
            return {kind:"login"};
        }
    }
    const labels = doc.body && doc.body.innerText || "";
    if (/请先登录淘宝|请登录后查看|登录淘宝后|您需要登录才能继续访问/.test(labels)) return {kind:"login"};

    if (path.endsWith("/identity-code")) {
        const img = one(document, 'img[class*="width-origin--"], img[class*="width-rotate--"]');
        if (!visible(img) || !img.complete || !img.naturalWidth) {
            if (phase === "refresh") {
                const control = one(document, '[class*="identity--"] [class*="refresh--"] button');
                if (visible(control) && text(control) === "刷新" && !control.disabled) control.click();
            }
            return null;
        }
        const src = img.getAttribute("src") || "";
        if (!src.startsWith("data:image/png;base64,") || src.length > 350000) return {kind:"unsupported"};
        return {kind:"barcode", image:src.slice(22)};
    }

    // A tab counter can be painted before the final package cards arrive. Only a
    // matching exact count (or the 100-row display cap) can confirm a partial list.
    function pendingRows(rows, counter, truncated = false) {
        const label = String(counter ?? "").replace(/\s/g, "");
        const match = label.match(/^[（(]?([0-9]{1,8})(\+?)[）)]?$/);
        if (match) {
            const count = Number(match[1]);
            if (match[2]) {
                if (rows.length < 100 && !truncated) return null;
                truncated = true;
            } else if (truncated) {
                if (count <= rows.length) return null;
            } else if (count !== rows.length) {
                if (rows.length !== 100 || count < 100) return null;
                truncated = true;
            }
        }
        return truncated ? {kind:"parcels", rows, limited:true} : {kind:"parcels", rows};
    }

    function pendingPackages(body) {
        const components = body?.componentList;
        if (!Array.isArray(components)) return null;
        const part = code => components.find(c => c.componentCode === code)?.data;
        const tab = part("tabInfo")?.find(t => t.tabKey === "PENDING_PICKUP");
        const groups = part("stationPkgGroup")?.stationGroupList;
        if (!tab?.active || !Array.isArray(groups)) return null;
        const rows = [];
        let empty = false;
        const line = fields => Array.isArray(fields) ?
            fields.map(f => typeof f.text === "string" ? f.text.trim() : "").filter(Boolean).join(" ").slice(0, 160) : "";
        for (const group of groups) {
            if (!Array.isArray(group.stationGroup)) return null;
            let station = "";
            for (const {componentCode, data} of group.stationGroup) {
                if (componentCode === "noPackage") empty = true;
                if (componentCode === "packageTitle") station = (data.stationName || "").slice(0, 160);
                if (!["packageList", "groupList", "smartPackageList", "cabinetOpen"].includes(componentCode)) continue;
                const lists = componentCode === "groupList" ? data.groupList : [data];
                for (const list of lists) {
                    for (const item of list.packageList) {
                        // Only the two lines intended for display. Never forward the
                        // recipient, internal IDs, or a separate hidden pickup code.
                        const title = line(item.firstLine);
                        const detail = line(item.thirdLine);
                        if (!title && !detail) return null;
                        if (rows.length >= 100) return pendingRows(rows, tab.count, true);
                        rows.push({station, title, detail});
                    }
                }
            }
        }
        if (!rows.length && !(empty && (tab.count === 0 || tab.count === "0"))) return null;
        return pendingRows(rows, tab.count);
    }

    if (path.endsWith("/home")) {
        // The school home sometimes stops after rendering the menu. Make at most
        // one read through its own signed-in client if the list has not appeared.
        const lookup = window.pickupLookup;
        if (lookup?.result) return lookup.result;
        if (!lookup && phase === "lookup" && doc.defaultView?.lib?.mtop?.request) {
            const state = window.pickupLookup = {};
            try {
                const client = doc.defaultView.lib.mtop;
                client.request({
                    api: "mtop.cainiao.pickup.plus.queryMultiStaPackages4Xy",
                    v: "1.0", data: {stationType:"XY", bizVersion:"5.2"},
                    H5Request: true, valueType: "original", LoginRequest: false
                }).then(response => {
                    if (response?.ret?.[0]?.split("::")[0] !== "SUCCESS") return;
                    const body = response.data?.result || response.data?.data;
                    state.result = pendingPackages(body);
                }).catch(() => { /* The rendered list can still complete. */ });
            } catch (_) { /* A WebView can navigate during startup. */ }
        }
        const tabs = Array.from(doc.querySelectorAll('[class*="tabItem--"]')).filter(visible);
        const tab = tabs.find(n => text(n).startsWith("待取件"));
        if (!tab) return null;
        if (!tab.className.includes("tabItemActive--")) {
            if (phase === "start") {
                tab.click();
                return {kind:"selecting"};
            }
            return null;
        }
        const counter = text(tab).slice("待取件".length);
        const rows = [];
        let station = "";
        const nodes = doc.querySelectorAll(
            '[data-role="package-title"], [data-role="station"], [data-role="group-package-title"], [data-role="package-item"], [id^="package-"]'
        );
        for (const item of nodes) {
            if (!visible(item)) continue;
            const legacy = item.dataset.role === "package-item";
            if (!legacy && !item.id?.startsWith("package-")) {
                station = field(item, "name") || text(one(item, "strong")) || field(item, "title");
                continue;
            }
            // Current station and locker cards use three lines. Skip the recipient line,
            // and never export the waybill stored in the DOM id.
            const content = legacy ? one(item, '[class*="item--"]') || item : item;
            const title = legacy ? field(content, "title") || field(content, "cbTitle") : field(content, "mainLine");
            const detail = field(content, legacy ? "desc" : "bottomLine");
            if (!title && !detail) return {kind:"unsupported"};
            if (rows.length >= 100) return pendingRows(rows, counter, true);
            rows.push({station, title, detail});
        }
        if (rows.length) return pendingRows(rows, counter);
        // A missing card or a stale empty panel while switching tabs is not proof of zero.
        if (/[1-9]/.test(text(tab))) return null;
        const emptyPanels = doc.querySelectorAll('[data-role="empty"], [class^="empty--"], [class*=" empty--"]');
        for (const panel of emptyPanels) {
            if (!visible(panel)) continue;
            const title = one(panel, '[class^="title--"], [class*=" title--"]');
            if (title && !visible(title)) continue;
            const message = text(title || panel).replace(/\s/g, "");
            if (message === "暂无待取包裹" ||
                /^未查到[+0-9*＊•·…xX()-]{3,32}的包裹$/.test(message) ||
                /^您的\d+个手机号都未查到包裹$/.test(message)) {
                return {kind:"parcels", rows:[]};
            }
        }
        return null;
    }

    if (!path.endsWith("/school-search-ssr") || !/^[a-zA-Z0-9][a-zA-Z0-9_-]{5,49}$/.test(waybill)) return null;
    const root = one(document, '[class*="school-search--"]');
    if (!root) return phase === "filled" ? {kind:"waitingForSubmit"} : null;
    if (phase === "start") {
        const input = one(root, 'input#J-search, #J-search input, input[placeholder*="输入运单号"]');
        if (!visible(input) || input.disabled) return null;
        Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value").set.call(input, waybill);
        input.dispatchEvent(new Event("input", {bubbles:true}));
        return {kind:"filled"};
    }
    if (phase === "filled") {
        const submit = one(root, '[class*="loading--"]');
        if (!visible(submit) || !text(submit).includes("搜索并添加") ||
            field(submit, "loading-light") !== waybill) return {kind:"waitingForSubmit"};
        if (!submit.dataset.pickupRequested) {
            submit.dataset.pickupRequested = "true";
            submit.click();
        }
        return {kind:"submitted"};
    }

    // Never choose a recipient or confirm an ownership/verification challenge automatically.
    if (/确认信息后展示取件码|请确认是否为本人号码|请输入包裹收件人真实手机号|验证手机号|这是您的包裹吗|请确认输入是否正确|是否要查询这个单号/.test(labels)) {
        return {kind:"verify"};
    }
    const result = one(root, '[class^="package--"],[class*=" package--"]');
    if (visible(result) && field(result, "package-title")) {
        return {kind:"result", title:field(result, "package-title"),
            station:field(result, "package-desc"), detail:field(result, "package-info")};
    }
    if (labels.includes("已添加到包裹列表")) return {kind:"result",title:"已添加到包裹列表"};
    if (labels.includes("到站后自动添加至首页") || labels.includes("包裹追踪已开启"))
        return {kind:"result",title:"包裹未到站",detail:"已开启追踪，到站后自动添加"};
    if (/未查询到该包裹|请确认包裹是否已到驿站|添加包裹失败/.test(labels)) return {kind:"notFound"};
    return null;
})
