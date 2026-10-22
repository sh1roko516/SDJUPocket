#!/usr/bin/env bash
# 电费 LSPosed 链路自检（只读设备状态，不点击屏幕）
set -u
echo '== 1) LSPosed 模块加载 =='
adb logcat -d -s LSPosedFramework 2>/dev/null | grep -i SdjuModule | tail -5
echo
echo '== 2) 模块捕获 code/token =='
adb logcat -d 2>/dev/null | grep -E 'captured (code|token)' | tail -5
echo
echo '== 3) App 侧 ELEC 日志 =='
adb shell run-as com.sh1roko.sdjupocket cat files/session_debug.log 2>/dev/null | grep ELEC | tail -10
echo
echo '== 4) 电费 token 状态 =='
adb shell run-as com.sh1roko.sdjupocket cat shared_prefs/sdjupocket_elec.xml 2>/dev/null | head -8
echo
echo '== 5) 423/403 检查（应为空）=='
adb logcat -d 2>/dev/null | grep -E 'ELEC HTTP (403|401)' | tail -5
