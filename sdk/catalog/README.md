# 离线签名目录

每份目录由一个维护者身份发布。索引和插件包分别验签，社区用户首次导入时通过独立可信渠道核对来源和完整 SHA-256 公钥指纹。示例来源、作者名称和包内的 `source` 都不能代替指纹核对。

从「更多 → 个性化 → 扩展管理 → 社区插件」导入本页的演练目录。官方组件由宿主固定发布身份与 `pocket.components` 命名空间，见[官方组件预览](../components/README.md)。两个来源可同时使用，更新渠道、跳过版本和安全撤回分别保存。切换来源时不转移既有授权。

签名目录的条目名称必须与包中显示名称一致，最多 64 个 UTF-16 码元。省略清单中的 `name` 时使用插件 ID，若 ID 超过此长度，请在构建和签署前显式填写符合要求的 `name`。

## 离线演练

在 `sdk` 目录，用 SDK 所需的 Python 和 JDK 17 或更高版本执行以下命令。

```shell
python sdplugin build examples/exam-countdown --out-dir dist
python sdplugin inspect dist/exam-countdown.sdplugin
java catalog/SignCatalog.java catalog/example.properties dist dist/catalog.json --demo
```

工具先核对审核者在 [example.properties](example.properties) 中记录的原始包摘要，再签署逐包签名与索引。输出路径必须尚不存在。将 `dist/catalog.json` 和对应的 `.sdplugin` 文件分别交给测试用户。先选择索引，对照维护者提供的完整指纹并确认来源，再选择对应插件包，检查插件权限并确认安装。

`--demo` 每次运行都在内存创建新的测试身份，退出后无法再次签名。仅在一次性测试环境使用。重复执行此命令会产生新的来源指纹，无法更新已确认的目录。

## 发布受控目录

1. 在离线签名环境准备独立的 P-256 目录签名身份。不要使用 APK、CI 或其他服务的密钥。密钥库保存在仓库和分发目录之外，限制访问并单独备份。只向用户提供索引、包和经过独立核验的来源指纹。
2. 使用 `sdplugin check` 和 `sdplugin inspect` 核对包内容，检查插件用途、作者、权限、版本、兼容范围和变更。把审核通过的 SHA-256 和元数据填入 UTF-8 的独立 `.properties` 文件。示例工具只核对摘要和基本格式，宿主还要独立检查真实清单和兼容性。
3. 递增 `sequence` 后签名。维护者在交互终端输入专用密钥库口令。工具只读取显式指定的 `*.catalog.p12`，要求密钥库中仅有名为 `sdjupocket-catalog-v1` 的一项密钥，私钥与密钥库使用相同口令。命令行和元数据中均不填写口令。
4. 在隔离环境检查新目录的接收、安装与恢复。确认终端输出的指纹与记录一致后，再交付已审核的文件。

首次设置可以使用 JDK 的 `keytool`，以下路径均为示例。生成命令对每个新身份只运行一次。

```shell
keytool -genkeypair -storetype PKCS12 -keystore /offline/current.catalog.p12 -alias sdjupocket-catalog-v1 -keyalg EC -groupname secp256r1 -dname "CN=Extension Catalog" -validity 3650
java catalog/SignCatalog.java /reviewed/release.properties dist dist/catalog-2.json /offline/current.catalog.p12
```

### 版本与撤回

- `entries` 是条目数，按 `1.`、`2.` 顺序编号。一个 ID 每个渠道限一项，渠道为 `stable` 或 `preview`。同一 ID 的作者须一致，同 ID 同版本的包摘要须一致。更新不能回退版本、降低最低安全版本或移除历史条目。
- 所有包的清单 `source` 与目录一致。`file` 只填 `.sdplugin` 文件名。权限列表、撤回版本列表和已退役指纹列表用英文逗号分隔，空列表保留等号。更新时间 `updatedAtMillis` 为 13 位 Unix 毫秒时间戳。签发时间取签名机当前时间，`validDays` 为 1 至 31 的整数。
- 普通下架使用 `1.status=delisted` 并填写 `1.reason`，阻止安装，保留现有版本。安全撤回使用 `1.status=revoked` 并给出原因和恢复建议。保留原包供签名工具核对，无须把撤回的包交给用户。
- 发布修复版时将状态改回 `active`，用 `1.revokedVersions` 保留被撤回的精确版本，或提高 `1.minSafeVersion` 以封锁低于此值的所有版本。安全决定跨渠道生效。过期目录只能保留历史安全判断，不能发起新安装。

### 密钥轮换与应急处置

用一把新的专用密钥重新签署所有条目，将旧密钥库作为最后一个参数。工具把旧公钥指纹加入退役列表，并用新旧密钥对同一份正文签名。

```shell
java catalog/SignCatalog.java /reviewed/rotation.properties dist dist/catalog-3.json /offline/new.catalog.p12 /offline/current.catalog.p12
```

后续索引须在 `retiredKeys` 中完整保留工具打印的退役指纹，使用新密钥签名。尚未接受轮换的用户需先导入仍在有效期内的双签索引。已有信任记录与变更后的密钥不连续时，导入会失败。

一旦怀疑签名密钥泄露，停止使用该来源并通过独立可信渠道通知用户停用相关插件。单签名身份方案无法单靠旧密钥证明合法接替者。密钥丢失或失陷时需要独立核验并重建信任，当前工具不提供强制改绑，也无法向离线设备主动推送撤回。

## 索引格式 v1

签名算法固定为 JCA `SHA256withECDSA`，曲线为 P-256。公钥是 X.509 SubjectPublicKeyInfo 编码，指纹是其 SHA-256 的小写十六进制。签名使用 DER 编码。公钥、签名和正文均使用标准带填充 Base64。

外层 JSON 包含 `payload`、`signature` 和仅轮换时存在的 `rotation`。`payload` 是正文原始 UTF-8 字节经 Base64 编码后每 512 字符切成一段的数组。验证时先拼接解码，直接使用原始字节，不重新序列化 JSON。

| 签名位置 | UTF-8 前缀，末尾为一个换行符 | 紧随前缀的字节 | 签名身份 |
| --- | --- | --- | --- |
| 外层 `signature` | `SDJUPocket catalog v1\n` | 正文 | 当前密钥 |
| 外层 `rotation` | `SDJUPocket catalog rotation v1\n` | 同一正文 | 前一密钥 |
| 条目 `signature` | `SDJUPocket plugin v1\n` | 原始插件包 | 当前密钥 |

正文包括 `schema=1`、`publicKey`、轮换时的 `previousKey`、`retiredKeys`、`source`、`contact`、`review`、`sequence`、`issuedAtMillis`、`expiresAtMillis` 和 `entries`。条目使用示例中的字段，另含字节数 `size`、包签名 `signature` 和可选的 `reason`。所有毫秒值用十进制字符串，序号、API 边界和字节数用正整数。

单索引最多 256 KiB，最多 64 个条目和 64 个退役指纹。单个包最多 4 MiB。每条最多 32 个精确撤回版本和 16 个权限标识。字段不允许重复或使用未知名称，实际安装仍受宿主声明式插件 API 的全部限制。
