# NotifyLink

![NotifyLink 应用图标](docs/app-icon.png)

NotifyLink 将已选择的 Android 应用的新通知通过 Wi‑Fi 转发到电脑。手机端支持扫码配对、局域网发现、手动 IPv4 连接、TLS 加密传输、蓝牙直连、断线自动重连、应用白名单和转发日志。

## 安装与连接

1. 下载正式版 APK 并安装到 Android 11 或更新版本的手机。包名为 `com.badshun.notifylink`。[NotifyLink 发布页](https://github.com/BadShun/NotifyLink/releases)
2. 在电脑上运行 NotifyLink Desktop，并将手机和电脑接入同一 Wi‑Fi 局域网。[NotifyLink Desktop 项目](https://github.com/BadShun/NotifyLinkDesktop)
3. 在桌面端生成配对码，用手机扫描配对二维码。在扫码软件中打开识别到的 `notifylink://pair` 链接，NotifyLink 会自动尝试连接。
4. 也可以在手机上打开「连接设备」，选择发现的电脑，或填写电脑的 Wi‑Fi IPv4 和端口（默认 `8765`）。粘贴电脑端显示的整行配对码后，点击「建立连接」。配对码含证书指纹和配对密钥，请通过可信的方式复制到自己的手机。
5. 在首页点击「通知监听服务」，在系统设置里授予通知使用权。在「应用」中打开要转发的应用。连接后 NotifyLink 会用静默的前台服务通知维持后台转发，可从该通知暂停转发或断开连接。

局域网发现使用 UDP 8765，消息传输默认使用 TCP 8765。发现失败时可手动输入。在访客 Wi‑Fi、启用无线设备隔离或电脑防火墙拦截端口的环境中，可能无法建立连接。如果电脑的 IPv4 地址变化，请重新发现设备或修改地址。桌面端的配对身份保存在用户目录下的 `.notifylink`。运行 NotifyLink Desktop 时可通过 `--help` 查看自定义端口、监听地址和配置目录的选项。

手机端仅保存日志的应用、时间、结果和原因。NotifyLink Desktop 可通过系统通知显示收到的标题和正文。Android 或来源应用隐藏的通知内容可能无法转发。在 OriginOS 上，系统可能冻结后台转发。可前往「设置 → 电池 → 后台耗电管理 → NotifyLink」，选择「允许后台高耗电」。返回应用时，NotifyLink 会立即检查连接，已记住的电脑可按自动重连设置恢复。

## 蓝牙直连（1.1.0 起）

除局域网外，也可以用蓝牙把通知转发到电脑。手机作为 GATT 外设广播，电脑作为中心设备连接，因此不需要同一 Wi‑Fi，也不占用路由器端口。

1. 在电脑端「配对手机」页把配对码生成好，页面下半部分是「蓝牙直连」。
2. 用扫码软件扫描蓝牙二维码（`notifylink://ble?code=…`），链接会直接打开 NotifyLink 并开始等待；也可以在电脑上点「通过蓝牙连接」，让电脑主动搜索手机。
3. 手机首次使用会请求「附近的设备」权限（Android 12 及以上）。
4. 在「设置 → 连接方式」可以在「自动 / Wi‑Fi / 蓝牙」之间切换，首页会显示当前走的是哪条通道。

蓝牙通道使用自定义 GATT 服务（`6e6f7469-6c69-6e6b-0001-…`），消息按 MTU 分片传输，握手用配对码证明身份，之后整条通道用 AES‑256‑GCM 加密，密钥由配对码经 HKDF‑SHA256 派生。电脑端不保存配对码原文，只用它的 SHA‑256。

## 应用图标缓存

手机与电脑在现有的 TLS JSON 行协议中通过 `hello` 和 `ready` 的 `icon_cache: true` 协商图标支持。协商后，`notification` 可以携带 `icon_id`（64×64 PNG 的小写 SHA-256）。电脑命中本地缓存时直接回复 `ack`。缺失时先回复 `{"type":"icon_request","icon_id":"…"}`，手机再发送 `{"type":"app_icon","icon_id":"…","png":"…"}`，其中 `png` 是最多 20 KiB 的 PNG 经 Base64 编码后的内容。处理后电脑回复 `ack`。普通通知仍可在旧版接收端转发。

电脑将图标保存为 `~/.notifylink/icons/<icon_id>.png`，或保存在 `--config-dir` 指定目录的 `icons` 子目录。重启接收端后继续使用同一份缓存。Linux 桌面通知可显示缓存中的图标。

## Shizuku 可选增强

安装并启动 Shizuku（ADB 或 root 模式均可）后，可在「设置 → Shizuku 增强」把 Shizuku 授权给 NotifyLink，然后一键完成：

- 授予通知使用权（`cmd notification allow_listener`）
- 授予 Android 13 及以上的通知权限
- 加入电池优化白名单，并把待机分组设为 `active`

不安装 Shizuku 时功能不受影响，仍可从系统设置手动授权。实现只执行固定的几条命令，并对结果做回读校验；不会把任意文本拼接进 shell。

## 本地构建

需要 JDK 17 和 Android SDK 36。安装 SDK 后设置 `ANDROID_HOME`，或用 Android Studio 打开项目。

```bash
./gradlew :app:assembleRelease :app:lintRelease
```

本机已安装 Gradle 9.6.1 时，也可以直接运行 `gradle :app:assembleRelease :app:lintRelease`。

构建产物位于 `app/build/outputs/apk/release/app-release-unsigned.apk`，签名后即可安装或发布。

## QQ 群交流

<img src="docs/qq-group.png" alt="NotifyLink QQ 群 1134203623 入群二维码" width="280">

遇到 Bug 或有希望添加的功能，欢迎加入 NotifyLink QQ 群交流。可搜索群号 **1134203623**，也可用 QQ 扫描上方二维码加群。
