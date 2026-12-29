# 课业速览

[课业速览](study-day/manifest.json) 将下一节课和待交作业放在一张卡片上，也提供独立页面。可以调整顺序、隐藏分区标题和开启备忘。它使用 API 5，仅读取用户授权的两项本机摘要，没有联网能力。

## 三种安装入口

打开「更多 → 个性化 → 扩展管理」，各入口使用相同的安装包。切换来源前请移除相同 ID 的旧安装。

| 来源 | 操作 |
| --- | --- |
| 官方组件 | 点击「在线获取目录」，验证官方签名并确认索引，在稳定版中下载课业速览并预览。已有索引时进入目录，点击「检查更新」。也支持离线选择文件 |
| 社区插件 | 用自己的来源与包名开发，按[目录指南](https://github.com/sh1roko516/SDJUPocket-SDK/blob/08db5f3ec6431eb9b50725dce1278c4a28f3129b/sdk/catalog/README.md)发布免签或自签索引。用户可输入 HTTPS 索引地址或从文件导入 |
| 本地安装 | 在下方命令生成的文件中选择 `study-day.sdplugin`，无需任何目录。应用将它标为本地安装 |

安装后，分别允许读取下一节课和待交作业摘要，再启用组件。可以从详情页添加到概览，也可在「更多」打开扩展页面。升级和回滚都需重新授权。

## 复现安装包

将 [SDJUPocket-SDK](https://github.com/sh1roko516/SDJUPocket-SDK) 与应用仓库放在同一父目录，使用支持组件 API 5 的 SDK。在应用仓库根目录执行以下命令。目录中的版本化文件名只用于分发，重命名不改变包内容。

```shell
python ../SDJUPocket-SDK/sdk/sdplugin check sdk/components/study-day
python ../SDJUPocket-SDK/sdk/sdplugin build sdk/components/study-day --out-dir build/official-components
python ../SDJUPocket-SDK/sdk/sdplugin inspect build/official-components/study-day.sdplugin
```

- `pocket.components.studyday` 与 `pocket.components` 是沿用首版的包标识和来源名称，不会授予官方身份或额外能力。自行开发时请选用不与其他插件冲突的 ID。
- [分发仓预览分支](https://github.com/sh1roko516/SDJUPocket-Components/tree/preview-v1) 保存签名索引和版本化制品。官方身份由独立目录发布密钥签发，应用校验公钥 SubjectPublicKeyInfo 编码的 SHA-256 指纹。应用签名和 CI 签名各自独立。
- 可在现有契约内单独更新页面、卡片与设置。新增宿主 API、权限或原生能力仍需更新应用。
