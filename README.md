# 极简模拟定位（Android 无需 Root）

基于 Android `ForegroundService`（前台服务）与 `LocationManager`（测试定位提供器）实现的极简单页面模拟定位应用。

## 核心原理

- **前台常驻保活（ForegroundService）**：启动时挂起 `foregroundServiceType="location"` 的常驻通知栏服务，切出本应用打开微信等软件时，系统不会挂起后台定位线程。
- **多通道高频注入（LocationManager）**：通过独立 `HandlerThread` 每 200ms（每秒 5 次）向 `gps`、`network`（以及 Android 12+ 的 `fused`）测试定位提供器写入带有最新 `time` 与 `elapsedRealtimeNanos` 时间戳的高精度虚拟坐标（`accuracy = 3m`），强力压制真实 GPS、Wi-Fi 与 5G 基站定位回拉。
- **GCJ-02 → WGS-84 纠偏**：国内地图（高德/腾讯/微信）拾取的坐标为火星坐标系（GCJ-02），而 Android 底层 GPS 使用 WGS-84。默认开启自动反算，避免在微信中产生 300~500 米偏移。
- **安全回收**：点击“停止模拟定位”（或在通知栏点“停止模拟定位”）后，立即卸载测试提供器，真实 GPS 立刻恢复正常。

## 项目结构

```text
app/src/main/
├── AndroidManifest.xml                                    # 定位、模拟定位、前台服务与通知权限声明
├── java/com/example/mocklocation/
│   ├── MainActivity.kt                                    # 单页面交互、权限申请、开发者选项快捷跳转
│   ├── MockLocationService.kt                             # 前台服务 + LocationManager 测试提供器循环注入
│   ├── MockLocationState.kt                               # Service 与 UI 之间的 StateFlow 状态同步
│   └── CoordinateConverter.kt                             # GCJ-02 与 WGS-84 迭代精确转换
└── res/
    ├── layout/activity_main.xml                           # 极简单页面布局（经纬度输入 + 开始/停止大按钮）
    └── values/                                            # 文案、配色与 Material 3 主题
```

## 手机端首次配置（无需 Root）

1. 打开手机 **设置 → 关于手机**，连续点击 **版本号** 7 次开启 **开发者选项**。
2. 进入 **设置 → 系统 / 更多设置 → 开发者选项**（也可直接点击本 App 页面底部的「前往开发者选项」）。
3. 找到 **选择模拟位置信息应用**，选中 **极简模拟定位**。
4. 回到本 App，输入目标纬度、经度，点击 **开始模拟定位**（首次启动需允许定位和通知权限）。
5. 看到状态栏出现常驻通知后，直接切到微信或地图 App 即可生效；用完后在 App 内或通知栏点击 **停止模拟定位**。

> 提示：如果手机系统对后台省电限制严格（如小米/华为/OPPO/vivo），建议在系统应用设置中将本应用的省电策略设为「无限制」并在后台任务栏加锁，体验更稳。

## 如何编译安装 APK

### 方式一：使用 Android Studio（本地）
1. 用 Android Studio（推荐 Ladybug / 2024.2 及以上，自带 JDK 17）直接打开本项目根目录。
2. 等待 Gradle 自动同步完成。
3. 连接手机（开启 USB 调试）点击 **Run**，或执行菜单 **Build → Build Bundle(s) / APK(s) → Build APK(s)** 生成 `app/build/outputs/apk/debug/app-debug.apk`。

### 方式二：使用 GitHub Actions（免装 Android Studio）
本项目已内置 `.github/workflows/build-apk.yml`。将代码推送到 GitHub 仓库后，进入 **Actions → Build Debug APK** 即可自动云端编译并在 Artifacts 中下载 `app-debug.apk`。
