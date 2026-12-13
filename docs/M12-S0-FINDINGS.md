# M12 S0 验证记录

## 样本身份

- 样本为用户提供的 WeAppDev 1.1.0(beta) APK，包名 `github.ryf5584.weappdev`，versionCode 110，原生 ABI 为 arm64-v8a。包名、版本与 ABI 取自既有 aapt badging 记录。
- 本轮重新计算 APK SHA-256 为 `4ac762d7a158303a9bb679cac04f82aa70424f9f434953d0545b0185caf9a520`，与原调研一致。
- 既有 apksigner 记录显示一个签名者、v1/v2/v3 验签通过，证书 SHA-256 为 `03cf72f3de34a727c05aaa1f49cc8f243f1e9ab52bcc7832c32cd57dedc24549`。本轮没有重新执行验签。

## 静态观察

- 既有 JADX 输出中的 `RustCore.vaultLoad` 读取 core、guard 两个 assets，将字节、应用私有目录和 profile 100 传给 `WadGate.gS`，再加载返回路径中的两个库。该调用关系不能证明 gS 不检查宿主或不联网。
- 对样本的 gate 库检查发现 JNI 导出 `gS`，直接动态依赖为 `libdl.so` 和 `libc.so`。静态符号表没有内部符号，无法据此排除运行时加载其他库。库 SHA-256 为 `97fd7d70c83e898339952ade14df8efbb07f54b68ef6499c463ef002a682cfd8`。
- 原调研把“没有外部引用 gate 导出”推断为 gS 自包含。调用内部函数或动态解析仍可能发生，密钥来源、宿主校验和网络依赖保持未知。

## 登录契约修正

以下内容来自原应用反编译 Java 胶水，仅代表静态调用，尚未在异宿主验证。原调研 `M12-WXRUNTIME-EXTRACT.md` 的 §2.4、§5.2 和探针 3 中相关方法映射需要以下修正。

| 行为 | 原生方法及参数 | 静态观察 |
| --- | --- | --- |
| 开始扫码 | `ii01i0iOloili01OoO0oi1OO()` | 返回值包含 `session_id`、`qr_url`、`expires_in`、`qr_b64`。 |
| 查询扫码状态 | `oioio0ool10ol0O00ii0i1Ol(session_id)` | `authorized` 或 `confirmed` 后进入完成步骤。返回中的 `code` 属于扫码过程，不能当成小程序登录 code。 |
| 完成登录 | `i0oo0i11ilO1o0O1il10i0iO(filesDir)` | 随后用账号表核对结果。原调研误标为 health。 |
| 账号表 | `o0Oloo0ii01o111100O0OOoO(filesDir)` | 返回账号和当前账号信息。 |
| 账号健康检查 | `oOoO0lioi0o0ioiOOl1l00il(dir, id)` | 原调研误标为扫码开始。 |
| 小程序登录 | `o1iOl0i1OlO0l1iOoi10Ool1(requestJson)` | 原应用专用入口接受包含 `appid` 的 JSON。成功分支从响应顶层取非空 `code`；遇特定错误时原应用还有恢复处理。 |

原调研的通用信封示例中 `qbase_req` 在 Java 胶水中序列化为 JSON 字符串。该路径返回的 code 位置尚未确认，不能假定与专用入口相同。证据位于工作区外层 `_recon/weappdev_tools/decoded/` 中的登录管理器和 `github/ryf5584/wxruntime/studio/o0o000Oo0oOo00O.java`。

## 环境与未决事项

REA doctor 显示当前 Codex 未注册 REA MCP，且没有配置 Ghidra、IDA 或 Hopper。已有分析使用反编译工件与常规二进制工具。REA 配置预览会修改用户 Codex 配置并需重启，且不提供原生分析引擎，因此本轮继续使用独立运行时探针。

## 异宿主离线探针

2026-12-02 使用独立探针 `com.sh1roko.m12probe`、上面的指定样本以及 Android 15 模拟器 `emulator-5554`。模拟器以 x86_64 为主架构，使用 `libnb.so` 转译 arm64；探针通过临时打包样本中的 gate 库并以 `--abi arm64-v8a` 安装，包管理器报告 `primaryCpuAbi=arm64-v8a`，进程报告 `aarch64`。模拟器未安装 WeAppDev，探针没有 INTERNET 权限。临时打包的 gate 只用于使包管理器选择 arm64 ABI，运行时由用户选择的 APK 重新读取并加载同一库。

离线构建成功。通过系统选择器选择样本后，日志依次报告 `APK digest verified`、`gate loaded`，接着 `gS` 返回“解密失败：程序身份与发布签名不符”。进程未崩溃。该返回与原调研的宿主签名检查终止条件一致，S0 未通过，因而没有进入 core 加载、账号登录或电费查询。

这次结果表明此模拟器、此探针包身份和此 APK 的组合遭到拒绝。它不能单独证明真机或其他版本会有相同结果，也不能证明检查细节或所有可能的外部依赖。继续推进需要具备可在本项目宿主使用的协议组件、接口或其他可验证途径；不能把当前失败当作核心已经初始化。

## 进程上下文实验

后续实验使用独立的 `tools/m12-gate-context-probe`，仍使用上述摘要的 APK。设备为 Android 15 x86_64 模拟器，arm64 使用 `libnb.so` 转译。探针将用户选择的 APK 校验后复制至私有目录，以只读方式映射一个名为 `base.apk` 的副本，并验证它在 `/proc/self/maps` 中先于其他 `base.apk`。以下均为观察结果，不能推广到未经验证的系统或版本。

| 进程名 | 原 APK 作为首个 base.apk 映射 | 观察 |
| --- | --- | --- |
| 探针包的默认进程名 | 否 | 先前基线 gS 返回身份与签名不符。 |
| 探针包的默认进程名 | 是 | gS 返回身份与签名不符。 |
| `github.ryf5584.weappdev` | 否 | gS 返回身份与签名不符。 |
| `github.ryf5584.weappdev` | 是 | gS 返回成功，guard 和 core 加载，版本方法返回非空，账号表为零。 |

最后一项使用应用包名 `com.sh1roko.m12context`，由 Activity 的 `android:process` 指定进程名，进程属于探针 UID。终止进程后再次启动，摘要、进程名、映射顺序和核心初始化均再次通过。此前曾用临时同名 debug 探针验证两条件组合；正式候选以不同应用包名的实验为准。

补充调用 `loi11Ooool00oolli1lOiOlO(filesDir)` 和 `ilO1l1olOioO10l1iOl1ilOl()` 后，添加网络权限的探针于 2026-12-02 取得 `login/start` 的成功响应，含会话标识、二维码和有效期字段。此前未调用初始化时相同入口返回失败。随后用户主动扫码确认，探针完成登录并调用目标小程序的专用 js-login 入口，返回 `ret=0` 且登录码非空。未将登录码写入日志，也尚未交换电费令牌。会话恢复、账号对应关系及电费查询仍待验证。

同日追加 S1 尝试：用户授权后，强制停止并重启探针，原会话可重新获得 `ret=0` 和非空小程序登录码。使用 `wxb6d22f922f37b35a` 获取的 code 一次性交给 `/openservice/wechatauth/token`，两次均返回 `retcode=1`，无 `data` 对象，错误文本归类为微信平台错误。将请求 appid 改为 `wxc32a5fd3f25dafaa` 后，两次均换得非空电费令牌；起初 `/openservice/miniprogram/accountinfo` 返回 HTTP 403。

进一步诊断表明换票返回的 token 已包含 `Bearer ` 前缀；探针重复添加此前缀导致请求头格式错误。修正后，由用户本人输入学号和房间号并确认，探针复用登录会话，成功换票，账户接口返回的学号与用户输入匹配，`queryroominfo` 返回有效的剩余电量。用户确认页面查到电量。探针未记录登录码、令牌、账号、房间、电量或上游响应原文；本次未与微信页面同时间对照读数，也未查询历史用电。

历史材料对两个小程序名称与 appid 的对应关系存在矛盾。本次只确认上述两个 appid 的换票实测结果，不能仅凭名称或这次成功判断真实微信页面的运行时身份。

固定映射地址、`/proc/self/maps` 排序、其他应用同名进程、动态库后续依赖和真实 arm64 设备兼容性均未验证。进程名不改变应用 UID、签名或权限，额外进程不构成权限沙箱。若进入主应用，需将映射保持到运行时不再需要为止，并使用可靠的跨进程接口传递状态。

## 身份核对的后续验证

现有 `ElecWxClient` 已实现 code 换电费令牌和电量查询，但项目尚未核对令牌所属校园账号。现有 JWT 中 `sub` 是学号仅来自单一样本，本地未验签的字段不能作为可信证明。历史材料中的 `/openservice/miniprogram/accountinfo` 及 `data.stuempno` 是候选服务端核对方式，不过样本代码属于另一个小程序，目标小程序令牌是否能调用尚未验证。现有客户端可能将上游响应片段写入调试日志或异常，实际验证前需要避免泄露敏感响应。
