# M12 · WeAppDev 运行时提取方案（电控 JWT 无 LSPosed 获取）

> 目标（需求原文）：**不外挂 APP，但也不重分发；由用户提供 WeAppDev 安装包，程序内动态提取它的运行时，存储在本地数据目录并调用。**
>
> 适用场景：宿舍电控 JWT（`sw-authorization`）目前只能靠内嵌 LSPosed 模块 hook 微信获取（M9），
> 非 root 设备无法使用。WeAppDev v1.1.0 的「纯协议平面」能不装微信、不 root 直接换出
> `wx.login` code（M12 前置调研：外部 API 模式可行但要求常驻安装 WeAppDev，被否）。
> 本文档评估"提取式"路线的可行性，供后续开发直接执行。
>
> 状态：**静态分析已完成（证据充分）；可行性最终判定取决于 3 个运行时探针（见 §7）**。
> 结论先行：完整运行时提取不可行；**"协议核心直载"路线成立概率较高**，建议按 §7 顺序执行探针，
> 每一步都有明确的 kill criteria。

---

## 1. 分析对象

| 项 | 值 |
| --- | --- |
| 文件 | `WeAppDev-V1.1.0测试版.apk`（用户提供；GitHub Releases 仅公开 v1.0.0/1.0.1，**v1.1.0 beta 走群/公众号分发**） |
| 包名 | `github.ryf5584.weappdev`，versionCode **110**，versionName `1.1.0(beta)` |
| SHA-256 | `4ac762d7a158303a9bb679cac04f82aa70424f9f434953d0545b0185caf9a520` |
| 签名 | v1+v2+v3，单签名者，CN=`wmpfclone`（签名文件名 `CLONE.SF/RSA`——CLONE 工具合并产物） |
| SDK | minSdk 21 / targetSdk 29 / compileSdk 32；仅 `arm64-v8a` |
| 体积 | 压缩 175 MB；解压 370 MB（lib 268 MB / dex 62 MB / assets 37 MB） |
| 结构 | 腾讯 WMPF SDK 2.2.0 IoT（车机版，Application=`com.tencent.wmpf.WMPFProductionServiceApplication`，BUILD_LUGGAGE_VERSION=`2.2.0.86552af0-IoT`，构建于 2023-12-26）+ 作者 Flutter module（`libflutter.so`/`libapp.so`，`flutterEmbedding=2`）+ 作者 Kotlin/Rust 胶水层 |

**与我们相关的只有"纯协议平面"**（mmtls/ilink 直发微信 CGI，见 weappdev.top/guide/pure-protocol）。
小程序容器/渲染（WMPFContainerActivity、:container 进程族、xweb）我们完全不需要。

## 2. 关键证据（静态分析结论）

以下均为本机静态分析观察，未运行目标。分析工件见 §11。

### 2.1 dex 布局：双变体合并

| dex | 内容 | 说明 |
| --- | --- | --- |
| classes.dex | `com.tencent.wad.NativeHook`（定义）+ 对 RustCore 的**引用** | CLONE 底壳；NativeHook 是 WMPF→Rust 的桥 |
| classes2.dex | WMPF SDK 主体（`WMPFProductionServiceApplication` 等） | 腾讯侧 |
| classes3.dex | WMPF/Tencent 其余 | 腾讯侧 |
| classes4.dex | **作者全部活代码**：`github.ryf5584.wxruntime.*`（EntryActivity/Studio/网关/RustCore/WadGate/StringVault/NetHook…约 140 类） | `gateway` 类 `studio.o0o000Oo0oOo00O` 仅在此 dex |
| classes5.dex | 其它 | — |

> 网关调用的 RustCore native **全部是混淆名**（`oOl01lOi0O1li0Oo1l0iO1O0` 等 ~60 个），
> 唯一可读名 `wad_gw_transform` 是旧版遗留（调用处被 `catch(Throwable)` 静默兜底，实际未生效）。

### 2.2 Rust 核心与 vault（提取的核心对象）

- `RustCore` 的静态块：先 `System.loadLibrary("wmpf_core")`（**发行包 lib/ 里没有这个 so**，开发构建才有）→ 失败走 `vaultLoad()`：
  - 读 assets `wxadpkg/wx7c8d593b2c3a7703/core-100.log`（10.2 MB，即 `libwmpf_core.so` 密文）与 `guard-100.log`（365 KB，即 `libwad_guard.so` 密文）；
  - 调 `WadGate.gS(密文字节, guard字节, filesDir/xxx, 100)` → 返回 JSON `{ok, message, guard, core}`（两个解密后 so 的绝对路径）；
  - `System.load(guard)` → `System.load(core)` → `gScrub(两个路径)`（擦密钥痕迹）→ 删除磁盘文件。
- `libwad_gate.so`（675 KB，**未 strip 的 Rust**，在 lib/ 明文可分析）：
  - 导出标准 JNI 符号 `Java_github_ryf5584_wxruntime_core_WadGate_{gD,gI,gS,gScrub}` **外加 9 个未在 dex 声明的 `gate*` 导出**（gateBoot/gateVerify/gateInit/gateLock/gateSoKeys/gateState/gateDepState/gateConfig/gateFk）；
  - **`gate*` 在 dex 与 Dart AOT（libapp.so）中均零引用**（已分别 grep 验证）→ 发行包内无人调用；
    结合 RustCore 直接调 `gS` 的生产路径，**`gS` 大概率自包含**（密钥 baked 在 libwad_gate 内部或派生自 guard 密文），
    `gate*`/`gateVerify` 属预留或内部 API；宿主校验风险从"高"降为"待证实"；
  - `DT_NEEDED = libdl.so + libc.so`（Rust 静态链接，**不依赖 libc++_shared**）；
  - 字符串含：`/base.apk`+`sig_sha256`+`pt_sha`+`dep_sha256`（哈希上报/校验形态，输出 JSON 键样式）、
    `assets/wad_integrity.bin`（12 KB 防篡改清单，ed25519/aes-gcm/sha2 crate 痕迹）、frida/TracerPid 反调试、
    `api.weappdev.top` 联网能力（`E_NET`、chunked GET）；
  - vault 容器格式：两个 `.log` 均以明文魔数 **`WADSOV1`** 开头（第 8 字节 core=`0x7e`、guard=`0x6a`，疑为子类型/密钥 ID），
    其后熵 7.997 bits/byte（加密/压缩）——探针 1 可先校验魔数再喂给 `gS`。

### 2.3 纯协议平面 = 一个 native 信封入口（最重要的发现）

`js-login` 的 Java 实现（`studio/o0o000Oo0oOo00O.java`，字符串已全部解码还原）：

```
信封 = {appid, api_name:"qbase_commapi",
        data:{ qbase_api_name:"tcbapi_js_login",
               qbase_req:{appid, force:false},
               qbase_meta:{session_id, sdk_version:"wx-miniprogram-sdk/3.6.6", filter_user_info:false},
               cli_req_id },
        operate_directly:false}
result = RustCore.oOl01lOi0O1li0Oo1l0iO1O0(信封JSON)   // 唯一调用
       → {ok, data_json:{baseresponse.errcode, ...}, data_parsed, text, message/error, ret}
```

**mmtls/ilink 连接、会话密码学、CGI 编解码全部在这个 Rust 核心内。** 云函数/云网关/`app_info` 等
其它纯协议端点同走这一个入口，只是 `qbase_api_name` 不同。

### 2.4 账号/会话：目录驱动，自包含

- `RustCore.o0Oloo0ii01o111100O0OOoO(filesDir 绝对路径)` → 返回 `{current, accounts:[…]}`；
  账号注册表、会话存储全部由核心在该目录下自理（无 MMKV/SQLite 外部依赖可见）。
- 扫码登录链（`ooO0000oOoOoooOo0.oooOO000oo0ooOOOOO00O0o00Oo0O0Ooo00` 管理器）：
  - `oOoO0lioi0o0ioiOOl1l00il(dir, req)` → login/start（返回二维码等，字段 status/remaining/…）
  - `oioio0ool10ol0O00ii0i1Ol(session)` → login/poll → `{status, remaining, expires_in, code, login_id, openid, nick_name, avatar, state}`
  - `oOOo00O00oooOo0O000Oo0O0O(context)` → login/finish；另有 logout/remove/switch/health 各对应一个 native。
- 核心模拟微信客户端版本 8.0.80（`ll1oOo1o0olOo1ool01lii0l()` 返回 `{wechatVersion, wechatClientVer, sdkVersion}`）。

### 2.5 对"换宿主"有利/不利的静态事实

**有利**：
1. 作者代码**无硬编码包名字面量**（全部 `context.getPackageName()` 相对化），providers/authorities 均为运行时拼接；
2. 作者 Java 层**无签名自检**（无 GET_SIGNATURES/getPackageInfo(…,GET_SIGNATURES)）；完整性校验疑似在 gate*（FFI）层；
3. WadGate 走标准 JNI 符号导出（非 RegisterNatives 动态绑定）→ 同 FQCN 孪生类即可绑定；
4. 核心是**目录驱动**的，用自己的 filesDir 即可，无需碰 WeAppDev 的私有数据；
5. 电控侧只需 6 个 native（见 §5），不需要小程序容器。

**不利 / 未知（→ §7 探针）**：
1. `gS` 是否校验宿主 APK（wad_integrity.bin / base.apk sha256）——**头号 kill 风险**；
2. `libwmpf_core.so` 解密后的依赖闭包未知（是否 dlopen libilink*/libwechatxlog 等、是否 FindClass 回 Java）；
3. gate* 反调试（frida/TracerPid）行为不明——**探针不要用 frida**，用普通 logcat + 我们自己的进程；
4. `api.weappdev.top` 联网能力不明（远端配置/密钥下发 = kill；仅遥测 = 隐私问题，需在探针中观察并可在探针 APK 里断网测试）；
5. 混淆名逐版本漂移 → 只能按版本 pin（§6.4）。

## 3. 路线对比

| 路线 | 做法 | 判定 |
| --- | --- | --- |
| **A. 协议核心直载** | 提取 libwad_gate.so + 两个 vault 密文 → 自家进程解密加载 → 孪生类/原 dex 驱动 6 个 native → 自建 filesDir 会话 | **推荐**。§7 三个探针全部通过即可投产；失败点明确 |
| B. dex 胶水整载 | DexClassLoader 载入用户 dex，反射驱动其网关类 | 备选。省去 native 逆向，但胶水与 TdiRelay/NativeHook/WMPF 纠缠深、混淆漂移面更大；仅当 A 的"孪生类绑 native"遇到 JNI 细节问题时再评估 |
| C. 完整运行时进程内运行 | 连容器一起载入 | **不可行**：容器需要 manifest 组件与 `:container`/`:xweb_sandboxed` 进程族、provider authorities 全局唯一，非安装态宿主无法满足；且我们不需要容器 |
| D. 虚拟化（VirtualApp 式） | 把用户 APK 装进虚拟引擎 | **排除**：等于再分发一个虚拟化引擎；WMPF 多进程 + xweb 沙箱是最坏场景；加固层大概率对抗 |
| E. 外部 API（安装态 WeAppDev，调 :9400） | 前期已论证可行的"外挂"模式 | 用户已否（不外挂）；保留为 A 失败后的首选降级 |

## 4. 路线 A 总体设计

```
SDJUPocket 进程
├─ WeAppDevApkSource      SAF 选取用户提供的 APK → sha256 校验（pin §6.4）→ 解包 4 个文件到 filesDir/wxdev/
├─ VaultGate              System.load(libwad_gate.so) → 孪生 WadGate.gS(…) → 解密出 libwad_guard.so + libwmpf_core.so
│                         → 暂存副本（供 Stage-1 静态分析/版本适配）→ System.load(guard) → System.load(core)
├─ WxCoreHandle           两种绑定方式（§5.1），暴露 6 个语义化方法
├─ WxDevSessionManager    init(dir)→账号表 / login start→QR→poll→authorized / js-login(code)
└─ ElecBridgeSource       code → ElecWxClient.exchangeCode()（现有）→ ElecTokenStore（现有）
                          → ElecApiDataSource（现有）→ 电费页（现有，零改动）
```

与 M9 的关系：LSPosed 推送路径**原样保留**。新增来源与 LSPosed 共用 `ElecTokenStore`，
`ElectricityRepository.load()` 在 `tokenStatus != VALID` 时按「WeAppDev 提取 → LSPosed 等待 → epay 回落」顺序尝试。

## 5. 需要逆向/绑定的完整清单

### 5.1 绑定方式（二选一，探针阶段确定）

- **方式 a（孪生类，推荐先试）**：在我们的源码里声明 `github.ryf5584.wxruntime.core.RustCore`
  与 `WadGate`（**完全相同的 FQCN 与 native 签名**，混淆名来自 §11 的 `rustcore_methods.txt`），
  类里**不写 loadLibrary**（先由我们自己 `System.load(绝对路径)` 加载 guard/core，同 classloader 下 native 方法即绑定成功）。
- **方式 b（原 dex 整载）**：`DexClassLoader(classes4.dex, …, librarySearchPath=我们的 lib 目录)`，
  librarySearchPath 里预放改名后的 `libwmpf_core.so`/`libwad_gate.so`/`libc++_shared.so` →
  其 RustCore `<clinit>` 的 `System.loadLibrary("wmpf_core")` 自然命中，vault 兜底路径因我们 assets 无密文而不可达（行为确定）。

### 5.2 native 清单（v1.1.0-beta，versionCode 110）

| # | 名称（混淆） | 签名 | 语义（来自胶水代码还原） |
| --- | --- | --- | --- |
| 1 | `WadGate.gS` | `(byte[], byte[], String, int) -> String` | vault 解密 → `{ok, message, guard, core}` |
| 2 | `WadGate.gScrub` | `(String) -> void` | 擦除解密产物中的密钥痕迹 |
| 3 | `o0Oloo0ii01o111100O0OOoO` | `(String dir) -> String` | 账号表 `{current, accounts[]}` |
| 4 | `oOoO0lioi0o0ioiOOl1l00il` | `(String dir, String req) -> String` | login/start（二维码） |
| 5 | `oioio0ool10ol0O00ii0i1Ol` | `(String session) -> String` | login/poll |
| 6 | `oOl01lOi0O1li0Oo1l0iO1O0` | `(String envelope) -> String` | **纯协议统一入口**（js-login 等） |
| 7 | `i0oo0i11ilO1o0O1il10i0iO` | `(String dir) -> String` | accounts/health（会话健康检查） |
| 8 | `ll1oOo1o0olOo1ool01lii0l` | `() -> String` | 核心版本信息（自检用） |

辅助（可选）：账号 remove/switch/finish、`o1i0lOllioi0lO1looO10001(dir, account, 1, 60)`（最近使用缓存）。
`wad_gw_transform` 与 cloud decode/extract/transform 系列与我们无关，不绑。

## 6. 关键工程决策

### 6.1 不提取的东西

小程序容器/WMPF 组件/Flutter UI/xweb 全部不提取（不需要、也带不走）。`assets/wxa_library` 等运行时 JS 与本方案无关。

### 6.2 需要提取的文件（自 APK，arm64）

```
lib/arm64-v8a/libwad_gate.so                     # 明文，675 KB；DT_NEEDED 仅 libdl/libc，自足
assets/wxadpkg/wx7c8d593b2c3a7703/core-100.log   # libwmpf_core.so 密文，10.2 MB（WADSOV1 容器）
assets/wxadpkg/wx7c8d593b2c3a7703/guard-100.log  # libwad_guard.so 密文，365 KB（WADSOV1 容器）
assets/wad_integrity.bin                         # Stage-1 分析用（不透明二进制：128B 头 + 密文块）
（libc++_shared.so 无需随 wad_gate 提取；core 解密后按其 DT_NEEDED/dlopen 清单补充——探针 1 产出）
```

### 6.3 存储与备份

一切落 `filesDir/wxdev/`（apk 副本、解包产物、解密 so 暂存、会话目录）。
`AndroidManifest` 的 `allowBackup` 当前为 true——**必须改为 false**（同时保护 M9 的凭据）；
或至少用 `fullBackupContent` 排除 `wxdev/`。UI 提供"清除提取的运行时与账号"入口。

### 6.4 版本 pin 与漂移策略

- 提取入口强校验：`versionCode == 110` 且 APK SHA-256 等于 §1 值；不匹配 → 拒绝并提示"请提供 v1.1.0(beta) 安装包"。
- 混淆名逐版本必变。升级适配 = 重跑 §11 工具链（半小时级）+ 换孪生类 + 更新 pin 值；不支持多版本并存。
- 每次 `js-login` 前先调 #8 自检 native，快速失败。

### 6.5 与服务端的交互面

探针阶段必须弄清 `api.weappdev.top` 的角色（远端密钥 = kill；仅版本检查/遥测 = 探针 APK 断网复测）。
无论如何：SDJUPocket 集成版要在 UI 与隐私说明里写明"提取的运行时可能访问 api.weappdev.top"。

## 7. 探针计划（go/no-go，按成本升序）

> 原则：**不用 frida**（gate 有反调试迹象）；探针 APK 是独立一次性 app，不复用 SDJUPocket 代码；
> 全程真机 + 自己的微信账号；任何一步触发 kill criteria 即终止该路线并记录原因。

| # | 探针 | 步骤 | 通过标准 | 成本 |
| --- | --- | --- | --- | --- |
| 0 | **静态 RE libwad_gate.so**（不执行） | Ghidra/IDA 打开 675 KB Rust 库：只看 `gS`（0x410e8）是否引用 `/base.apk`/`wad_integrity.bin`/网络路径；确认 AES-GCM 密钥是 baked 还是派生 | gS 自包含（无宿主校验前置）→ 直接进探针 1；密钥远端/宿主绑定 → kill | 0.5–1 天。注：**gate\* 导出在 dex 与 Dart 中均零调用、RustCore 生产路径直接调 gS**，宿主校验前置的概率已被调低；本机 objdump 无 aarch64 支持，需外部 Ghidra/IDA |
| 1 | **gS 异进程解密** | 探针 APK：SAF 选 APK → 解包 4 文件 → `System.load(wad_gate)` → `gS(core, guard, dir, 100)` | 返回 `{ok:true, guard, core}`；暂存解密产物 | 0.5 天 |
| 2 | **核心异宿主初始化** | `System.load(guard)`→`System.load(core)`→孪生类调 #3/#8 | `{"accounts":[]}` 且版本 JSON 正常，无崩溃/自杀 | 0.5 天 |
| 3 | **扫码→js-login→电费端到端** | #4→QR→#5 轮询→authorized→#6（js-login 信封）→code→`ElecWxClient.exchangeCode`→`queryroominfo` | retcode=0 且 JWT.sub==学号（核对 M9 假设①） | 1 天 |
| 4 | **会话寿命** | 24/48/72h 后调 #7 health + js-login | 自动续期实际时长（决定用户体验话术） | 挂机 3 天 |

Kill criteria（任一命中 → 路线 A 终止）：
- gS 需要宿主 APK 指纹/远端密钥（探针 0/1）；
- 核心初始化即 FindClass 回 `com.tencent.*`/WMPF（探针 2 静态 + 动态双重确认）；
- 服务端拒绝来自非 WeAppDev 宿主的会话（探针 3 连续失败且 `-12030/-12028` 风控语义）；
- 触发账号风控（立即停止，等 24h 观察，改走 E 路线评估）。

## 8. 风险与合规（写代码前必须读完）

1. **账号风险**：会话属于用户自己的微信账号；风控（`-12030` 账号级 / `-12028` 小程序级）可能影响用户的
   正常微信使用体验。默认关闭该数据源，用户显式开启；文案写明风险。
2. **闭源 beta 生态**：v1.1.0 不是公开 Release，作者可随时更换保护策略；pin 策略（§6.4）保证失效时干净降级。
3. **三方 native 在我进程内执行**：SDJUPocket 权限面小（无联系人/存储/位置），风险可控；但解密 so 含联网能力
   （api.weappdev.top），在隐私说明中披露。
4. **电控小程序风控**：与外部 API 模式相同（同一 appid 大量 `js-login` 可能触发 `-12028` 波及所有用户）——
   仅按需调用（开页/下拉刷新），禁止后台轮询；`js-login` 一次 code 只用一次。

## 9. 降级矩阵（集成后的电费页文案）

| 环境 | 行为 |
| --- | --- |
| 用户提供了匹配 APK 且探针链路健康 | 自动提取→扫码→自动换 JWT→实时数据（新增数据源标识"电机一卡通（WeAppDev）"） |
| 提供了 APK 但版本不匹配 | 提示"需要 v1.1.0(beta)（versionCode 110）" |
| 未提供 APK | 现有文案：实时数据需要 LSPosed 模块（或微信查看） |
| WeAppDev 会话过期（探针 4 结论） | 提示"重新扫码"（App 内直接出示二维码，无需打开 WeAppDev） |
| 提取链路任一步失败 | 静默回落 LSPosed/epay/本地缓存（现有逻辑），DebugTrace 记录原因 |

## 10. 里程碑建议

| 阶段 | 内容 | 工作量 |
| --- | --- | --- |
| S0 | 探针 0–2（静态 RE + 解密 + 初始化） | 2–3 天 |
| S1 | 探针 3–4（端到端 + 寿命）；产出 native 契约文档与依赖清单 | 1 天 + 挂机 3 天 |
| S2 | SDJUPocket 集成：ApkSource/VaultGate/WxCoreHandle/SessionManager/设置 UI/降级接线 | 3–5 天 |
| S3 | 加固：错误分类、限频退避、清理入口、allowBackup、文档与 README、真机回归 | 2 天 |
| 持续 | WeAppDev 新版本适配（重跑工具链 + 换 pin） | 半小时/版本 |

S0 结束时给 go/no-go 结论；S1 结束时给集成/放弃结论。

## 11. 分析工件（复现与升级适配用）

```
_recon/weappdev_apk/WeAppDev-v1.1.0-beta.apk          # 用户 APK 副本（sha256 见 §1）
_recon/weappdev_x/dex/classes*.dex                    # 解包 dex
_recon/weappdev_x/lib/lib/arm64-v8a/*.so              # libwad_gate/libc++_shared/libilink* 等
_recon/weappdev_jadx/                                 # jadx 全量反编译（sources/）
_recon/weappdev_tools/zip_inventory.py                # APK 成员清单
_recon/weappdev_tools/stringvault_decode.py           # StringVault.d(hex,seed) 批量解码（--unique 汇总）
_recon/weappdev_tools/stringvault_inline.py           # 就地把源码里的 StringVault 调用替换为明文 → decoded/
_recon/weappdev_tools/dex_types.py                    # 各 dex 的 type_ids 查询
_recon/weappdev_tools/dex_class_methods.py            # 指定类的完整方法表（RustCore native 名单来源）
_recon/weappdev_tools/vault_strings.txt               # 作者层 3,849 个解码字符串
_recon/weappdev_tools/decoded/                        # 关键类可读版（网关/Studio/登录管理器/NativeHook/RustCore…）
_recon/weappdev_tools/rustcore_methods.txt            # classes4 RustCore 完整方法表（孪生类签名来源）
_recon/weappdev_tools/{badging,manifest_tree,apksigner}.txt
```

新版本适配流程：用户 APK 放入 `weappdev_apk/`（ASCII 文件名）→ 依次跑上述脚本 →
对照 `decoded/` 更新 §5.2 契约与孪生类 → 更新 §1 pin 值。

## 12. 未决问题（接手者按序解决）

1. 探针 0：`gS` 的 AES-GCM 密钥来源（baked / 派生自 `WADSOV1` guard 容器 / 远端）。
   已排除：dex 与 Dart 层均无 `gate*` 调用，宿主校验不太可能是 gS 的前置。
2. 解密后 core 的依赖闭包：`DT_NEEDED`/dlopen 清单、JNI FindClass 目标、是否有包名断言。
3. `api.weappdev.top` 的确切角色（抓探针 APK 的流量即可，无需解密；gate 内有 chunked GET 能力）。
4. `WadGate.gI`/`gD` 的语义（可能是设备指纹/调试开关，非必需）。
5. 探针 4：会话自动续期真实时长（决定 UI 文案与刷新策略）。
6. 若方式 a（孪生类）绑不上 native（符号未导出而走 RegisterNatives），切换方式 b 并验证。
   （WadGate 已证实是标准 JNI 符号导出；RustCore 大概率同风格，但需实测。）
7. 双通道降级的优先级参数（提取源 vs LSPosed 的尝试顺序/超时）写进 SettingsStore 前先跑真实数据。
8. `hellDelList-wmpf.json`（CLONE 工具的 smali 补丁清单，目前仅 WifiManager.startScan 重定向一条）
   与 `assets/meta-manifest.dat` 的作用——若后续发现 WMPF 基座还有其它补丁，评估是否影响方式 b。

---

*分析完成于 2026-12-01，针对 WeAppDev v1.1.0(beta)/versionCode 110。
所有静态结论可由 §11 工具链复现；§7 探针通过前，本文档不构成集成承诺。*
