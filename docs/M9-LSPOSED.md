# M9 · LSPosed API 102 模块（i电机 电费自动接入）

> 本文说明「口袋电机」如何以内嵌 LSPosed 模块的方式，从微信小程序「电机一卡通」自动获取电费 JWT，
> 以及在未激活 / 非 root 环境下的降级行为。
>
> **2026-10-22 真机验证通过**：模块捕获「电机一卡通」（appid `wxb6d22f922f37b35a`）的令牌后，
> App 电费页显示剩余电量 **136.3 度**、昨日用电 **12.8 度**、按 7 天用量还能用 **21.1 天**，
> 用电趋势柱状图与当月热力图均来自真实接口（截图 `docs/screenshots/30-elec-real-data.png`）。

## 1. 为什么需要模块

宿舍电控数据在 `https://xncard.sdju.edu.cn/openservice/miniprogram/*`，入口是微信小程序
**「电机一卡通」→ 卡务中心 → 电费缴纳**（appid `wxb6d22f922f37b35a`）。
鉴权头 `sw-authorization: Bearer <JWT>` 的 JWT **只能由该小程序的微信登录态换取**，有效期约 2 小时。
第三方 App 无法自行获取/续期（实测：空 code → `must not be blank`；CAS ticket → `请求微信平台失败`；CAS 会话 → 403）。

因此：

| 环境 | 电费页行为 |
| --- | --- |
| 无 LSPosed / 模块未启用 / 非 root | 显示「实时用电需要 LSPosed 模块」+ 「在微信中查看」跳转 |
| 模块启用且已激活 | 自动获取 code → 换 JWT → 显示剩余电量与每日用电（≈136 度） |
| 模块启用但 token 过期（2h） | 提示「令牌已过期，点此打开 i电机 刷新」 |

## 2. 模块结构（内嵌在同 APK）

```
app/src/main/resources/META-INF/xposed/
├─ java_init.list      # com.sh1roko.sdjupocket.xposed.SdjuModule
├─ scope.list          # com.tencent.mm
└─ module.prop         # minApiVersion=101 / targetApiVersion=102
app/src/main/java/com/sh1roko/sdjupocket/xposed/SdjuModule.java
```

依赖：`compileOnly("io.github.libxposed:api:102.0.0")`（运行时由 LSPosed 注入真实类，不打包进 APK）。

### Hook 目标（微信 8.0.76 实测）

| 类 | 用途 |
| --- | --- |
| `com.tencent.mm.plugin.appbrand.jsapi.auth.p2` / `JsApiLogin$LoginTask` | `wx.login`：字段 `p`=appid、`q`=code（可用来区分是哪个小程序登录） |
| `com.tencent.mm.plugin.appbrand.jsapi.storage.v` / `k0` | `getStorageSync` / `setStorageSync`：**实测从这里直接拿到 308 字符的 JWT**（`getStorageSync("token")` 的返回值） |
| `com.tencent.mm.plugin.appbrand.agent_runtime.jsapi.t0` | `createRequestTask`（wx.request，参数里可能带 `sw-authorization`，兜底） |

模块会在 `com.tencent.mm` 及其所有进程（`appbrand0/1`、`push` 等）加载；
JS API 映射通过反编译 `agent_runtime.jsapi.j3` 的 `<clinit>` 注册表确认。

## 3. 模块 → App 的投递协议

两条通道（同一条 payload/ts，App 侧对相同 `(ts,sig)` 幂等忽略）：

1. **显式广播**（App 活着时最快）
   - `com.sh1roko.sdjupocket.ACTION_ELEC_CREDENTIAL`：`payload` + `sig`
   - `com.sh1roko.sdjupocket.ACTION_ELEC_MODULE_READY`：模块心跳（App 据此显示「模块已激活」，5 分钟窗口）
2. **ContentProvider**（App 被系统回收时也能拉起）
   - `content://com.sh1roko.sdjupocket.elec`，method `push`，参数同上，返回 `accepted`

payload：`{"code":"<wx.login code>","token":"<JWT>","ts":<毫秒>}`（二选一非空）

签名：`sig = hex(HMAC-SHA256(key="SDJU_POCKET_ELEC_V1", "code=<code>&token=<token>&ts=<ts>"))`

App 侧校验：HMAC 常量时间比较 + `|now-ts| ≤ 10min` + 同 action `ts` 严格递增（防重放）。

## 4. 启用步骤（用户操作）

1. 安装带模块的 APK：`adb install -r app/build/outputs/apk/debug/app-debug.apk`（或直接安装构建产物）
2. 打开 LSPosed 管理器 → 模块 → 找到「口袋电机」→ 启用模块 → 作用域勾选「微信」
3. 强制停止微信后重新打开（让模块重新注入）：微信 → 我 → 设置 → 退出并关闭（或系统设置里强行停止）
4. 打开一次「电机一卡通」小程序（首页 → 卡务中心 → 电费缴纳，停留几秒即可）
5. 回到「口袋电机」→ 更多 → 宿舍用电：应显示剩余电量（约 136 度）与每日用电

> 说明：模块只在**新的微信进程**里生效；更新 APK 后需要重新强制停止微信。

## 5. 自检脚本

```bash
# 安装后先看 LSPosed 是否加载模块
adb logcat -d -s LSPosedFramework | grep -i SdjuModule | tail
# 看是否拿到 code/token（应出现 "captured code" / "captured token"）
adb logcat -d | grep -E 'captured (code|token)' | tail
# 看 App 侧是否收到并换到 token
adb shell run-as com.sh1roko.sdjupocket cat files/session_debug.log | grep ELEC | tail
# 看 App 是否成功请求电费接口（应无 403）
adb logcat -d | grep -i 'ElecWx\|307' | tail
```

## 6. 已知限制

- 模块按类名 hook，**微信升级后类名可能变化**（本文基于 8.0.76）；失效时电费页会显示「令牌无效或已过期」，不影响其它功能。
- JWT 2 小时过期，需要偶尔打开一次 i电机 刷新（App 会在过期时提示并给跳转按钮）。
- 非 root / 未启用 LSPosed 的设备无法使用实时电费，走「微信查看」兜底。
