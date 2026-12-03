# tools/recon/atrust — SDJU 校外访问链路逆向（CAS / aTrust / jwgl 课表）

> 结论先行：**App 的课表功能不需要 aTrust**。教务是金智 EAMS（`jwgl.sdju.edu.cn`），
> 校外可直连，用统一认证 CAS 换 `idToken` 后即可调用课表 API。
> aTrust（`atrust.sdju.edu.cn`）用于网关后的站点（card / ehall / cwcx / 数据库等）。
> **aTrust 已完全打通（2026-10-21 晚，纯 requests）**：所谓「二次认证」是误判，
> 补 `reportEnv` + `authCheck` 两步即可，无短信/人脸/设备绑定。
> 校园卡余额/流水与宿舍电费都在 `card.sdju.edu.cn/epay`（见 `atrust_client.py` / `card_epay.py`）。

完整协议笔记见 [docs/API-NOTES-atrust.md](../../../docs/API-NOTES-atrust.md)。

## 快速开始

凭据只放环境变量（脚本不读文件、不落盘）：

```bash
export SDJU_USER=学号
export SDJU_PASS=密码
cd tools/recon/atrust
python jwgl_schedule.py          # CAS -> idToken -> 课表 -> 归一化 JSON
python atrust_client.py          # aTrust 登录（CAS + reportEnv + authCheck），打印在线信息
python card_epay.py              # aTrust -> epay：余额 + 交易流水（可带房间号查电费）
```

输出（均不入库，见 .gitignore）：
- `raw/jwgl/schedule_raw.json`：接口原始返回（整学年按天）
- `raw/jwgl/schedule_normalized.json`：规整后的学期课表
- `samples/jwgl_schedule_sample.json`：本机生成的前两个教学周样本，保留在忽略目录。提交测试时使用合成数据。

## 文件

| 文件 | 作用 |
| --- | --- |
| `cas_login.py` | 统一认证 CAS 登录：`login(acc,pwd,service) -> {tgt,ticket,session}`，`exchange(ticket,service)` |
| `rsa_jsbn.py` | CAS 非标 RSA（jsbn 16bit 小端分块 textbook RSA，chunk=126，无 PKCS#1 padding） |
| `jwgl_uniapp.py` | jwgl 金智 EAMS uniapp：`get_id_token()` / `api_get()` / `get_month_schedule()` |
| `jwgl_schedule.py` | **主脚本**：端到端抓课表 + 归一化（教学周起始日、节次时间、课程列表） |
| `jwgl_api_probe.py` | 探测 user-info / 课表 / 其它接口的最小样例 |
| `jwgl_cas_probe.py` | 打印 CAS -> eams-door -> idToken 的完整重定向链（排障用） |
| `atrust_client.py` | **aTrust 完整登录**（CAS -> reportEnv -> authCheck）+ `webvpn()` 透明代理；无二次认证 |
| `card_epay.py` | **校园卡/电费**：余额、交易流水、单笔明细、宿舍电费查询（epay Spring CAS） |
| `probe_secondary.py` | 打印 CAS 回调 data、authCheck 返回的 nextService/onlineInfo，验证「无二次认证」 |
| `cdp_capture.mjs` | 无头 Edge + CDP 抓门户真实请求（排障用，node 运行） |
| `probe_atrust_session.py` | 用 CAS ticket 登录 aTrust，打印 login/reportEnv/authCheck 结果（已改用新流程） |
| `probe_atrust_chain.py` | 带 aTrust 会话访问 card.sdju.edu.cn，打印完整 verify -> sdpAppCode 链路 |
| `probe_hosts.sh` | 批量判断站点是直连/CAS 还是 aTrust 网关 |
| `captcha_lib.py` | 纯标准库算术验证码（100x25 PNG，如 `2+7=`）解析工具，CAS 失败计数触发验证码时备用 |
| `captcha_collect.py` / `captcha_montage.py` | 采集验证码样本 / 生成拼图（PIL，需 bundled python） |

## 依赖

- `requests`（系统 python3 已装）
- `captcha_*` 需要 Pillow/numpy：用 DSH bundled python
  `C:\\Users\\<you>\\.dsh\\dsh-runtimes\\dsh-primary-runtime\\dependencies\\python\\python.exe`

## 已验证的课表结论（2026-10-21，学号 0000000000）

- 教学周起始日：**2026-09-14**（第 1 教学周周一），秋季学期共 18 个教学周
- 每天 5 个时段：08:10-09:40 / 10:00-11:30 / 12:30-14:00 / 14:20-15:50 / 17:30-19:05
- 秋季学期 13 门课、182 条课表记录（同一接口一次返回整学年 365 天数据）
- 记录字段：`context`(课程) `place`(地点) `startTime`/`endTime` `weekIndex` `weekIndex2Dates`(周区间) `whatDay` `teachingWeek` `type`
