package com.sh1roko.sdjupocket.xposed;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.util.Log;

import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * 口袋电机 LSPosed 模块（API 102）。
 *
 * 作用：在微信 appbrand 进程中 hook 小程序 wx.login / storage 相关实现，
 * 捕获 i电机 的登录 code 或 sw-authorization token，通过显式广播交给口袋电机 App。
 * 电费接口本身仍由 App 直接请求（见 docs/API-NOTES-elec.md）。
 */
public class SdjuModule extends XposedModule {

    private static final String TAG = "SdjuModule";
    private static final String VERSION = "1";
    private static final String WECHAT = "com.tencent.mm";
    private static final String APP_PKG = "com.sh1roko.sdjupocket";
    private static final String RECEIVER_CLS = APP_PKG + ".data.remote.elec.ElecCredentialReceiver";
    private static final String ACTION = "com.sh1roko.sdjupocket.ACTION_ELEC_CREDENTIAL";
    private static final String ACTION_READY = "com.sh1roko.sdjupocket.ACTION_ELEC_MODULE_READY";
    private static final String HMAC_KEY = "SDJU_POCKET_ELEC_V1";
    private static long sLastTs = 0L;

    /** 已知的登录/存储实现类（微信 8.0.76 实测；外层混淆类另做兜底）。 */
    private static final String[] TARGET_CLASSES = new String[] {
        // wx.login 实现（JS API 注册表：login -> auth.p2；异步任务类兜底）
        "com.tencent.mm.plugin.appbrand.jsapi.auth.p2",
        "com.tencent.mm.plugin.appbrand.jsapi.auth.JsApiLogin$LoginTask",
        // 同步存储：getStorageSync -> storage.v，setStorageSync -> storage.k0
        "com.tencent.mm.plugin.appbrand.jsapi.storage.v",
        "com.tencent.mm.plugin.appbrand.jsapi.storage.k0",
        // 异步存储兜底
        "com.tencent.mm.plugin.appbrand.jsapi.storage.JsApiSetStorageTask",
        "com.tencent.mm.plugin.appbrand.jsapi.storage.JsApiGetStorageTask",
        // wx.request：createRequestTask -> agent_runtime.jsapi.t0（args 里有 url/header）
        "com.tencent.mm.plugin.appbrand.agent_runtime.jsapi.t0"
    };

    private final Set<String> sent = new HashSet<>();
    private final Set<String> hits = new HashSet<>();
    private volatile ClassLoader appbrandCl;

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        try {
            if (!WECHAT.equals(param.getPackageName())) return;
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
            appbrandCl = param.getDefaultClassLoader();
            log(Log.INFO, TAG, "onPackageLoaded v" + VERSION + " cl=" + appbrandCl);
            int hooked = 0;
            for (String name : TARGET_CLASSES) {
                hooked += hookClass(name);
            }
            log(Log.INFO, TAG, "hooks installed: " + hooked);
            sendModuleReady();
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "onPackageLoaded failed", t);
        }
    }

    private int hookClass(String className) {
        try {
            Class<?> clazz = Class.forName(className, false, appbrandCl);
            int n = 0;
            for (Method m : clazz.getDeclaredMethods()) {
                if (m.isSynthetic() && m.getName().startsWith("lambda$")) continue;
                try {
                    hook((Executable) m).setPriority(XposedInterface.PRIORITY_DEFAULT)
                        .intercept(new FieldSniffer(className, m.getName()));
                    n++;
                } catch (Throwable ignored) {
                }
            }
            log(Log.INFO, TAG, "hooked " + className + " methods=" + n);
            return n;
        } catch (Throwable t) {
            log(Log.WARN, TAG, "class not found: " + className + " (" + t.getClass().getSimpleName() + ")");
            return 0;
        }
    }

    /** 目标小程序「电机一卡通」的 appid（电控缴费在其卡务中心）；LoginTask 里 p=appid、q=code。 */
    private static final String TARGET_APPID = "wxb6d22f922f37b35a";

    private static java.util.regex.Pattern APPID_PATTERN =
        java.util.regex.Pattern.compile("^wx[0-9a-f]{16}$");

    private static boolean isAppId(String v) {
        return APPID_PATTERN.matcher(v).matches();
    }

    /** 调用完成后扫描 this 对象的 String 字段，识别 code / JWT 并广播。 */
    private final class FieldSniffer implements XposedInterface.Hooker {
        private final String cls;
        private final String method;

        FieldSniffer(String cls, String method) {
            this.cls = cls;
            this.method = method;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            String hitKey = cls + "#" + method;
            if (hits.add(hitKey)) log(Log.INFO, TAG, "hit " + hitKey);
            Object result = chain.proceed();
            try {
                Object self = chain.getThisObject();
                if (self != null) scan(self);
            } catch (Throwable ignored) {
            }
            try {
                scanArgs(chain);
            } catch (Throwable ignored) {
            }
            try {
                // getStorageSync("token") 之类直接在返回值里给 token
                if (result instanceof String) {
                    checkText((String) result, "result");
                }
            } catch (Throwable ignored) {
            }
            return result;
        }

        /** 参数里经常直接带 JSON（wx.request 的 url/header、storage 的 key/value）。 */
        private void scanArgs(XposedInterface.Chain chain) {
            int n = 0;
            try {
                n = chain.getArgs().size();
            } catch (Throwable ignored) {
            }
            for (int i = 0; i < n; i++) {
                Object arg;
                try {
                    arg = chain.getArg(i);
                } catch (Throwable t) {
                    continue;
                }
                if (arg == null) continue;
                if (arg instanceof String) {
                    checkText((String) arg, "arg" + i);
                } else {
                    String text = null;
                    try {
                        text = arg.toString();
                    } catch (Throwable ignored) {
                    }
                    if (text != null && text.length() < 200000) checkText(text, "arg" + i + ":" + arg.getClass().getSimpleName());
                }
            }
        }

        /** 从任意文本里找 token / sw-authorization / code。 */
        private void checkText(String text, String where) {
            if (text == null || text.isEmpty()) return;
            int idx = text.indexOf("sw-authorization");
            if (idx < 0) idx = text.indexOf("sw-Authorization");
            String jwt = findJwt(text);
            if (jwt != null) {
                emit("token", jwt, where + " jwt");
                return;
            }
            if (text.contains("Bearer ")) {
                int b = text.indexOf("Bearer ");
                String tail = text.substring(b + 7).trim();
                int end = 0;
                while (end < tail.length() && isB64Url(tail.charAt(end))) end++;
                if (end > 40) emit("token", tail.substring(0, end), where + " bearer");
                return;
            }
            if (idx >= 0) {
                // header 名存在但值未解析出，整体记录便于排查
                log(Log.INFO, TAG, "sw-authorization text: " + shorten(text));
            }
            java.util.regex.Matcher m = CODE_IN_JSON.matcher(text);
            while (m.find()) {
                String v = m.group(1);
                if (isLoginCode(v)) emit("code", v, where + " json");
            }
        }

        private void scan(Object self) {
            java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
            for (Field f : self.getClass().getDeclaredFields()) {
                if (f.getType() != String.class) continue;
                try {
                    f.setAccessible(true);
                    String v = (String) f.get(self);
                    if (v != null) values.put(f.getName(), v);
                } catch (Throwable ignored) {
                }
            }
            String appId = null;
            String code = null;
            for (java.util.Map.Entry<String, String> e : values.entrySet()) {
                String v = e.getValue();
                if (isAppId(v)) {
                    appId = v;
                } else if (isJwt(v)) {
                    emit("token", v, "field=" + e.getKey());
                } else if (isLoginCode(v) && v.length() >= 24) {
                    code = v;
                }
            }
            if (code != null) {
                // 记录所有小程序的 login（便于确认「电机一卡通」用的是哪个 appid）
                log(Log.INFO, TAG, "wx.login appid=" + appId + " code=" + shorten(code));
                emit("code", code, "field appid=" + appId);
            }
        }
    }

    private static final java.util.regex.Pattern CODE_IN_JSON =
        java.util.regex.Pattern.compile("\"(?:code|loginCode)\"\s*:\s*\"([A-Za-z0-9_-]{16,128})\"");

    private static boolean isJwt(String v) {
        return v.length() > 40 && v.startsWith("eyJ") && v.indexOf('.') > 0;
    }

    private static boolean isB64Url(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
            || c == '-' || c == '_' || c == '.';
    }

    /** 文本里第一个形如 JWT 的片段（eyJ... 且包含两个点）。 */
    private static String findJwt(String text) {
        int i = text.indexOf("eyJ");
        while (i >= 0) {
            int end = i;
            int dots = 0;
            while (end < text.length()) {
                char c = text.charAt(end);
                if (!isB64Url(c)) break;
                if (c == '.') dots++;
                end++;
            }
            if (dots >= 2 && end - i > 40) return text.substring(i, end);
            i = text.indexOf("eyJ", i + 3);
        }
        return null;
    }

    /** wx.login code：常见为 32~64 位字母数字（无空白、无冒号斜杠）。 */
    private static boolean isLoginCode(String v) {
        int len = v.length();
        if (len < 16 || len > 128) return false;
        for (int i = 0; i < len; i++) {
            char c = v.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                || c == '-' || c == '_';
            if (!ok) return false;
        }
        return true;
    }

    private static String shorten(String v) {
        return v.length() <= 32 ? v : v.substring(0, 32) + "...(" + v.length() + ")";
    }

    private void emit(String kind, String value, String note) {
        String key = kind + ":" + value;
        // 凭据不明文进 logcat：token 只记长度，code 只记前 6 位（便于对日志用）
        String shown = "token".equals(kind) ? "<redacted>" : shorten(value);
        log(Log.INFO, TAG, "emit " + kind + " len=" + value.length() + " value=" + shown + " via " + note);
        synchronized (sent) {
            if (!sent.add(key)) return;
        }
        log(Log.INFO, TAG, "captured " + kind + " (" + note + ") " + shorten(value));
        try {
            sendCredential(kind, value);
        } catch (Throwable t) {
            log(Log.ERROR, TAG, "broadcast failed", t);
        }
    }

    private void sendModuleReady() {
        // onPackageLoaded 阶段 Application 可能还没创建，异步等一小会儿
        new Thread(() -> {
            try {
                for (int i = 0; i < 40; i++) {
                    if (appContext() != null) break;
                    Thread.sleep(250);
                }
                sendModuleReadyOnce();
            } catch (Throwable ignored) {
            }
        }, "SdjuModule-ready").start();
    }

    private void sendModuleReadyOnce() {
        try {
            Context ctx = appContext();
            if (ctx == null) return;
            long ts = nextTs();
            String code = "";
            String token = "";
            Intent i = new Intent(ACTION_READY);
            i.setPackage(APP_PKG);
            i.setComponent(new android.content.ComponentName(APP_PKG, RECEIVER_CLS));
            String payload = jsonPayload(code, token, ts);
            String sig = hmac(canonical(code, token, ts));
            i.putExtra("payload", payload);
            i.putExtra("sig", sig);
            ctx.sendBroadcast(i);
            pushViaProvider(ctx, payload, sig);
            log(Log.INFO, TAG, "module_ready broadcast sent");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "module_ready failed: " + t);
        }
    }

    private void sendCredential(String kind, String value) throws Exception {
        Context ctx = appContext();
        if (ctx == null) {
            log(Log.WARN, TAG, "no context, skip broadcast");
            return;
        }
        long ts = nextTs();
        String code = "code".equals(kind) ? value : "";
        String token = "token".equals(kind) ? value : "";
        Intent i = new Intent(ACTION);
        i.setPackage(APP_PKG);
        i.setComponent(new android.content.ComponentName(APP_PKG, RECEIVER_CLS));
        String payload = jsonPayload(code, token, ts);
        String sig = hmac(canonical(code, token, ts));
        i.putExtra("payload", payload);
        i.putExtra("sig", sig);
        ctx.sendBroadcast(i);
        pushViaProvider(ctx, payload, sig);
    }

    /**
     * 广播在 App 进程被回收时不可靠（Android 14 cached-app deferral），
     * 再走一次 ContentProvider 确保消息可靠投递（会被拉起 App 进程）。
     */
    private void pushViaProvider(Context ctx, String payload, String sig) {
        try {
            Bundle req = new Bundle();
            req.putString("payload", payload);
            req.putString("sig", sig);
            Bundle resp = ctx.getContentResolver().call(
                Uri.parse("content://com.sh1roko.sdjupocket.elec"), "push", null, req);
            if (resp == null) {
                log(Log.WARN, TAG, "provider push returned null");
            }
        } catch (Throwable t) {
            log(Log.WARN, TAG, "provider push failed: " + t.getClass().getSimpleName() + " " + t.getMessage());
        }
    }

    /** App 侧约定：canonical = "code=<code>&token=<token>&ts=<ms>"，HMAC-SHA256 小写 hex。 */
    private static String canonical(String code, String token, long ts) {
        return "code=" + code + "&token=" + token + "&ts=" + ts;
    }

    private static String jsonPayload(String code, String token, long ts) {
        return "{\"code\":\"" + code + "\",\"token\":\"" + token + "\",\"ts\":" + ts + "}";
    }

    /** 保证 ts 严格递增（App 侧用它防重放）。 */
    private static synchronized long nextTs() {
        long now = System.currentTimeMillis();
        long ts = now > sLastTs ? now : sLastTs + 1;
        sLastTs = ts;
        return ts;
    }

    private static String hmac(String payload) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HMAC_KEY.getBytes("UTF-8"), "HmacSHA256"));
        byte[] out = mac.doFinal(payload.getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (byte b : out) sb.append(String.format("%02x", b & 0xff));
        return sb.toString();
    }

    private static Context appContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method cur = at.getDeclaredMethod("currentApplication");
            cur.setAccessible(true);
            return (Context) cur.invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }
}
