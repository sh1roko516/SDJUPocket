# 课业速览

「课业速览」把下一节课和待交作业放在同一卡片，也提供独立页面。可调整顺序、隐藏标题和开启备忘。组件使用 API 5，只读取已授权的两项本机摘要，不能联网。

## 安装和更新

打开「更多 → 个性化 → 扩展管理 → 官方组件」。

- **离线安装**　在「随应用提供」中点「课业速览」，核对预览并确认安装 0.1.1。应用不会自动安装或启用组件。
- **在线更新**　首次点「在线获取目录」，已有目录时点「检查更新」。核对官方签名和版本后再下载、确认。也可从[发行页](https://github.com/sh1roko516/SDJUPocket-Components/releases)下载同一次发布的 `index.json` 和组件包，按顺序导入。首个发行版上线前，应用仍可获取预览目录。
- **恢复内置版**　新版出现问题时可在「随应用提供」中恢复 0.1.1。恢复会停用组件并清除授权，保留新版目录和已知撤回记录。若内置版已被撤回或下架，请检查更新。

在详情页按需授权并启用，再将卡片添加到概览。升级、回滚和恢复内置版后需要重新授权。自己构建的文件可以通过「本地安装」试用。不同来源不能互相覆盖，请为独立开发的插件选用其他 ID。

## 源码和构建

[官方组件仓](https://github.com/sh1roko516/SDJUPocket-Components/tree/f5d998f1b9995a24c8c4f1a8af43c9aa847a0441)维护[课业速览源码](https://github.com/sh1roko516/SDJUPocket-Components/tree/f5d998f1b9995a24c8c4f1a8af43c9aa847a0441/components/study-day)、[内置版复现样本](https://github.com/sh1roko516/SDJUPocket-Components/tree/f5d998f1b9995a24c8c4f1a8af43c9aa847a0441/compat/study-day-0.1.1)、SDK 版本锁和发行工具。请在组件仓按其说明构建。主应用只携带[已签名目录和匹配的安装包](../../app/src/main/assets/official-components)，构建时不需要检出组件仓。

组件与社区插件使用相同的 [SDK](https://github.com/sh1roko516/SDJUPocket-SDK)、包格式和权限。官方身份来自目录签名，包名和来源名不会授予额外能力。已有接口支持的页面、卡片和设置可独立更新。增加宿主能力仍需升级应用。
