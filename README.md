# SMS SENDER

[![Android Build](https://github.com/123zpc/SMS-SENDER/actions/workflows/android-build.yml/badge.svg)](https://github.com/123zpc/SMS-SENDER/actions)
[![Release](https://img.shields.io/github/v/release/123zpc/SMS-SENDER)](https://github.com/123zpc/SMS-SENDER/releases)
[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

Android 短信自动转发应用。收到短信后按配置的 HTTP API 转发出去，支持验证码提取和失败补偿重发。纯白极简界面，支持浅色 / 深色主题切换。

## 功能

- **短信转发**：收到短信后按配置的推送 API 地址转发，支持 Bark 等 HTTP 推送服务。
- **验证码提取**：自动从短信正文提取 4–8 位数字验证码，推送标题可直接显示验证码。
- **双轨监听**：系统短信广播（`SMS_RECEIVED`）+ 收件箱数据库监听（`ContentObserver`），一路收不到时另一路补上，减少漏发。
- **去重**：按（发件人 + 内容）哈希去重，30 秒内的重复短信只发一次。
- **失败重试**：转发失败时记录入库，网络恢复后由 WorkManager 自动重发。
- **低功耗保活**：只在发网络请求期间持有 WakeLock；前台服务用最低优先级通知（`IMPORTANCE_MIN`），不做高频轮询。
- **手动转发**：短信页可搜索、勾选多条短信手动转发。
- **触感反馈**：点按、长按、转发成功 / 失败各有不同的震动，可在关于页开关（默认开启）。
- **应用内更新**：配置页可检查更新，启动时可自动检查（默认开启，间隔 12 小时）。

## 安装与更新

从 [Releases](https://github.com/123zpc/SMS-SENDER/releases) 下载最新版 APK 安装，文件名带版本号（例如 `SMS-SENDER-v1.3.3.apk`）。最低支持 Android 8.0（API 26）。

- 应用内更新：打开配置页 →「版本与更新」→「检查更新」，有新版时会弹出下载提示。点「下载 APK」后应用内下载，完成后直接弹出安装；同签名升级会保留配置和数据，直接替换。
- 更新检查调用 GitHub Releases 接口；若提示请求频率受限，是 GitHub 对未登录请求的次数限制，稍后再试即可。v1.3.3 起更新检查首选 `releases/latest` 跳转（不占 API 次数），只有发现新版、需要更新日志时才调一次接口。

## 配置要点

首次打开应用，按首页提示完成两项配置：

1. **推送 API 地址**：填入接收端的 HTTP API 地址，支持占位符。以 Bark 为例：

   ```text
   https://api.day.app/你的Key/{title}/{body}
   ```

   | 占位符 | 说明 | 示例 |
   |---|---|---|
   | `{title}` | 推送标题。验证码短信为「验证码 123456」，普通短信为发件人号码 | 验证码 654321 |
   | `{sender}` | 发件人号码 | +86 10086 |
   | `{time}` | 接收时间（yyyy-MM-dd HH:mm:ss） | 2026-07-12 21:05:00 |
   | `{body}` | 短信正文 | 【中国移动】您的验证码是 654321，请于 5 分钟内输入。 |
   | `{code}` | 提取到的验证码，未匹配时为空 | 654321 |

2. **短信权限**：授予接收和读取短信权限，并按提示关闭电池优化，否则后台可能收不到短信。

配置页的「最近」列表可查看每条短信的转发状态：只显示成功 / 失败，再点一次可看具体原因。

## 权限说明

应用声明的权限：

- `RECEIVE_SMS`、`READ_SMS`：接收和读取短信，核心功能必需。
- `POST_NOTIFICATIONS`（Android 13+）：显示保活通知。
- `INTERNET`、`WAKE_LOCK`、`FOREGROUND_SERVICE`：联网转发和后台保活。

小米 / HyperOS 机型：系统会把部分短信归为「通知类短信」单独拦截，标准权限申请打不开这项。应用会检测 AppOps（`10018`）是否开启，未开启时弹出引导，点击「去开启」直达系统权限页，找到「短信」设为允许即可；点「暂不开启」后不再重复弹出。

## 开发与打包

### 本地构建

需要 JDK 17。项目根目录执行：

```bash
# Windows
.\gradlew.bat assembleDebug

# Linux / macOS
./gradlew assembleDebug
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`。

### CI 与发版

GitHub Actions（`.github/workflows/android-build.yml`）：

- 推送到 `main` / `develop` 分支：只构建，打包产物上传为 artifact，不发版。
- 推送 `v*` 标签：构建后自动创建正式 Release，附带按版本命名的 APK 与 SHA-256 校验文件。

版本号只从 tag 来（BlueLink 模式）：构建时取 tag 去掉 `v` 当 versionName（例如 `v1.3.4` → `1.3.4`），versionCode 由版本号算出；发版只打 tag，不改代码。tag 必须是 `vX.Y.Z` 格式，否则构建直接失败。

发版流程：先合入 `main`，再打标签并推送，例如：

```bash
git tag v1.3.4
git push origin v1.3.4
```

应用内更新读取的是 `releases/latest`，只有正式 Release 能被已安装用户收到。

### 技术栈

Kotlin、Room、WorkManager、OkHttp、Material 3。最低 SDK 26，目标 SDK 36。
