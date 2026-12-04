# 课隙 · MuMu 全链路真机实测 —— 阶段1：环境准备 + 权限 + 灌数据 + 首屏取证
# 用法： powershell -NoProfile -ExecutionPolicy Bypass -File "D:\kexi\qc\device_fullchain.ps1"
# 说明：本机 shell 可用后也可由 CodeArts 直接调用；输出落在 D:\kexi\_diag\fullchain\
$ErrorActionPreference = "Continue"
[Console]::OutputEncoding = [Text.Encoding]::UTF8
chcp 65001 > $null

$ADB = "D:\MuMuPlayer\nx_main\adb.exe"
$DEV = "emulator-5554"
$OUT = "D:\kexi\_diag\fullchain"
New-Item -ItemType Directory -Force -Path $OUT | Out-Null

# 0. 设备确认
$devices = (& $ADB devices) 2>&1 | Out-String
if ($devices -notmatch "emulator-5554") { & $ADB connect 127.0.0.1:16384 2>&1 | Out-Null }
"== devices ==" | Out-File "$OUT\00_env.txt" -Encoding utf8
(& $ADB devices -l) 2>&1 | Out-File "$OUT\00_env.txt" -Append -Encoding utf8
"== wm size ==" | Out-File "$OUT\00_env.txt" -Append -Encoding utf8
(& $ADB -s $DEV shell wm size) 2>&1 | Out-File "$OUT\00_env.txt" -Append -Encoding utf8
"== pkg version ==" | Out-File "$OUT\00_env.txt" -Append -Encoding utf8
(& $ADB -s $DEV shell dumpsys package com.kexi.timetable) 2>&1 | Select-String "versionName|versionCode" | Out-File "$OUT\00_env.txt" -Append -Encoding utf8

# 1. 权限授予
$p = "$OUT\01_perms.txt"
"== grant POST_NOTIFICATIONS ==" | Out-File $p -Encoding utf8
(& $ADB -s $DEV shell pm grant com.kexi.timetable android.permission.POST_NOTIFICATIONS) 2>&1 | Out-File $p -Append -Encoding utf8
"== appops SCHEDULE_EXACT_ALARM allow ==" | Out-File $p -Append -Encoding utf8
(& $ADB -s $DEV shell cmd appops set com.kexi.timetable SCHEDULE_EXACT_ALARM allow) 2>&1 | Out-File $p -Append -Encoding utf8
"== 权限现状 ==" | Out-File $p -Append -Encoding utf8
(& $ADB -s $DEV shell dumpsys package com.kexi.timetable) 2>&1 | Select-String "POST_NOTIFICATIONS|SCHEDULE_EXACT_ALARM|granted=" | Out-File $p -Append -Encoding utf8

# 2. 灌真实课表数据：先 reset 再 import 一份样本（仅 debug 包有该 receiver）
$l = "$OUT\02_import.txt"
(& $ADB -s $DEV logcat -c) 2>&1 | Out-Null
"== reset ==" | Out-File $l -Encoding utf8
(& $ADB -s $DEV shell am broadcast -a com.kexi.timetable.DEBUG_IMPORT -n com.kexi.timetable/.debug.DebugImportReceiver --es action reset) 2>&1 | Out-File $l -Append -Encoding utf8
Start-Sleep -Seconds 2
"== import fixtures/05_csv_wakeup.csv ==" | Out-File $l -Append -Encoding utf8
(& $ADB -s $DEV shell am broadcast -a com.kexi.timetable.DEBUG_IMPORT -n com.kexi.timetable/.debug.DebugImportReceiver --es action import --es asset fixtures/05_csv_wakeup.csv) 2>&1 | Out-File $l -Append -Encoding utf8
Start-Sleep -Seconds 12
"== dump ==" | Out-File $l -Append -Encoding utf8
(& $ADB -s $DEV shell am broadcast -a com.kexi.timetable.DEBUG_IMPORT -n com.kexi.timetable/.debug.DebugImportReceiver --es action dump) 2>&1 | Out-File $l -Append -Encoding utf8
Start-Sleep -Seconds 4
"== KEXI_IMPORT logcat ==" | Out-File $l -Append -Encoding utf8
(& $ADB -s $DEV logcat -d -s KEXI_IMPORT) 2>&1 | Out-File $l -Append -Encoding utf8

# 3. 启动 + 首屏取证（uiautomator 文本树 + 截图）
$h = "$OUT\03_launch.txt"
"== am start ==" | Out-File $h -Encoding utf8
(& $ADB -s $DEV shell am start -n com.kexi.timetable/.MainActivity) 2>&1 | Out-File $h -Append -Encoding utf8
Start-Sleep -Seconds 6
(& $ADB -s $DEV shell uiautomator dump /sdcard/ui_home.xml) 2>&1 | Out-File $h -Append -Encoding utf8
(& $ADB -s $DEV pull /sdcard/ui_home.xml "$OUT\03_home.xml") 2>&1 | Out-File $h -Append -Encoding utf8
(& $ADB -s $DEV shell screencap -p /sdcard/home.png) 2>&1 | Out-Null
(& $ADB -s $DEV pull /sdcard/home.png "$OUT\03_home.png") 2>&1 | Out-File $h -Append -Encoding utf8
"== focus ==" | Out-File $h -Append -Encoding utf8
(& $ADB -s $DEV shell dumpsys window) 2>&1 | Select-String "mCurrentFocus|mFocusedApp" | Out-File $h -Append -Encoding utf8

# 4. 组件 / 提醒 / 通知 / Provider 证据
(& $ADB -s $DEV shell dumpsys appwidget) 2>&1 | Out-File "$OUT\04_appwidget.txt" -Encoding utf8
(& $ADB -s $DEV shell dumpsys alarm) 2>&1 | Select-String "com.kexi" | Out-File "$OUT\05_alarm.txt" -Encoding utf8
(& $ADB -s $DEV shell dumpsys notification --noredact) 2>&1 | Out-File "$OUT\06_notification.txt" -Encoding utf8
(& $ADB -s $DEV shell dumpsys package com.kexi.timetable) 2>&1 | Select-String "fileprovider|ScheduleContentProvider|READ_SCHEDULE|versionName" | Out-File "$OUT\07_provider.txt" -Encoding utf8

Write-Host "DONE. 输出目录: $OUT"
Get-ChildItem $OUT | Select-Object Name,Length | Format-Table -AutoSize
