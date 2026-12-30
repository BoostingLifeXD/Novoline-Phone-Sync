# Novoline Phone Sync

Android 12+（支持 HarmonyOS 4.2）应用，把 Novoline 客户端的 Radar、Notifications 和 HUD
（PotionEffect / UserInfo / ArmorHUD）通过 USB 实时镜像到手机上；手机连上后客户端会隐藏本地这些元素。

## 工作原理

```
PC 客户端 (Novoline)                   手机 (本 App)
  PhoneSync 模块                        SyncService (前台服务)
  ├─ adb forward tcp:18877 tcp:18877    └─ 监听 0.0.0.0:18877
  └─ 每 ~100ms POST /sync (JSON)  ──────>  解析 → MainActivity 显示
                                           返回 200 → 客户端隐藏本地元素
```

- 手机端 `SyncService` 在本机 18877 端口开一个 HTTP 服务；
- PC 端客户端执行 `adb forward tcp:18877 tcp:18877` 把 PC 的 18877 转发到手机 18877；
- 客户端 `PhoneSync` 模块启用后每 ~100ms 把快照 POST 到 `http://127.0.0.1:18877/sync`；
- 手机返回 200 → 客户端认为手机在线 → 隐藏本地 notifications / PotionHUD / UserInfo / ArmorHUD；
- 手机不在线（连接失败）→ 客户端照常本地显示。

## 手机安装

```
adb install app\build\outputs\apk\debug\app-debug.apk
```

或在手机上打开 APK 安装（**需要允许安装未知来源应用**）。

打开 App 后点 **Start** 启动前台服务（通知栏会出现常驻通知，保持 App 在前台或后台都行）。

## 电脑端要求

- 手机开启 **USB 调试**，并且电脑上有 `adb`（在 PATH 里，或在 Android SDK platform-tools 里）
- 客户端里 Misc 分类下启用 **Phone Sync** 模块
- 客户端会自己执行 `adb forward tcp:18877 tcp:18877`

如果 adb 不在 PATH 里，需要把 adb 所在目录加到 PATH（例如 `E:\SRC\android-tools\sdk\platform-tools`）。

## 客户端隐藏逻辑

当 `PhoneSync` 模块启用且手机返回 200 时，客户端自动隐藏：

- 所有 notification（`NotificationRenderer` 不再绘制）
- HUD 的 `ArmorHUD`、`PotionHUD`、`UserInfo`

注意：即使这些 HUD 元素本身在 HUD 设置里没被勾选（从未启用），也会照样发送数据到手机
（数据采集不依赖 `hudElements` 是否包含它们）。

## 构建

需要 Android SDK (platform 31)、Gradle 8.7、JDK 17。本机工具在 `E:\SRC\android-tools`。

```
cd E:\SRC\novoline-phone
gradle assembleDebug
```

## JSON 协议（/sync）

```json
{
  "ts": 1234567890,
  "hud": {
    "userinfo": "Build - 1.0 | UID - 1234",
    "armor": [{"slot": 3, "name": "Diamond Helmet", "damage": 300, "maxDamage": 363, "stackSize": 1}],
    "potions": [{"name": "Speed", "level": 2, "duration": 4567}]
  },
  "notifications": [{"title": "Novoline", "message": "Enabled Vision", "type": "SUCCESS", "delay": 2000}],
  "radar": {
    "active": true,
    "yaw": 90.0,
    "players": [{"name": "Steve", "dx": 1.2, "dy": 0.0, "dz": -0.3, "color": "target"}]
  }
}
```

`color` 取值：`target` / `friend` / `team` / `other`。
