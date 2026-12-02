# NotifyLink

![NotifyLink 应用图标](docs/app-icon.png)

NotifyLink 将已选择的 Android 应用的新通知通过 Wi‑Fi 转发到电脑。手机端支持局域网发现、手动 IPv4 连接、加密配对、断线自动重连、应用白名单和转发日志。

## 安装与连接

1. 将 [调试 APK](app/build/outputs/apk/debug/app-debug.apk) 安装到 Android 11 或更新版本的手机。包名为 `com.badshun.notifylink`。
2. 电脑接收端原型位于独立的同级目录 `../NotifyLinkDesktop/`。在电脑安装 Python 3.10+ 和 OpenSSL 3（确保 `openssl` 可在终端调用），然后在 Android 项目根目录运行下列命令。Linux 上已安装 `notify-send` 时也会显示桌面通知。Windows 和 macOS 可在终端查看接收内容。

   ```bash
   python3 ../NotifyLinkDesktop/notifylink.py
   ```

3. 将手机和电脑接入同一 Wi‑Fi 局域网。扫描桌面端生成的配对二维码，在扫码软件中打开识别到的 `notifylink://pair` 链接，NotifyLink 会自动尝试连接。
4. 也可以在手机上打开「连接设备」，选择发现的电脑，或填写电脑的 Wi‑Fi IPv4 和端口（默认 `8765`）。粘贴电脑端显示的整行配对码后，点击「建立连接」。配对码含证书指纹和配对密钥，请通过可信的方式复制到自己的手机。
5. 在首页点击「通知监听服务」，在系统设置里授予通知使用权。在「应用」中打开要转发的应用。连接后 NotifyLink 会用静默的前台服务通知维持后台转发，可从该通知暂停转发或断开连接。

扫描使用 UDP 8765，消息传输默认使用 TCP 8765。发现失败时可手动输入。在访客 Wi‑Fi、启用无线设备隔离或电脑防火墙拦截端口的环境中，可能无法建立连接。如果电脑的 IPv4 地址变化，请重新扫描或修改地址。电脑配对身份保存在用户目录下的 `.notifylink`。可通过 `--help` 查看自定义端口、监听地址和配置目录。

手机端仅保存日志的应用、时间、结果和原因。接收端会在终端显示通知标题和正文。Android 或来源应用隐藏的通知内容可能无法转发。在 OriginOS 上，系统可能冻结后台转发。可前往「设置 → 电池 → 后台耗电管理 → NotifyLink」，选择「允许后台高耗电」。返回应用时，NotifyLink 会立即检查连接，已记住的电脑可按自动重连设置恢复。

## 应用图标缓存

手机与电脑在现有的 TLS JSON 行协议中通过 `hello` 和 `ready` 的 `icon_cache: true` 协商图标支持。协商后，`notification` 可以携带 `icon_id`（64×64 PNG 的小写 SHA-256）。电脑命中本地缓存时直接回复 `ack`。缺失时先回复 `{"type":"icon_request","icon_id":"…"}`，手机再发送 `{"type":"app_icon","icon_id":"…","png":"…"}`，其中 `png` 是最多 20 KiB 的 PNG 经 Base64 编码后的内容。处理后电脑回复 `ack`。普通通知仍可在旧版接收端转发。

电脑将图标保存为 `~/.notifylink/icons/<icon_id>.png`，或保存在 `--config-dir` 指定目录的 `icons` 子目录。重启接收端后继续使用同一份缓存。Linux 桌面通知可显示缓存中的图标。

## 本地构建

需要 JDK 17 和 Android SDK 36。安装 SDK 后设置 `ANDROID_HOME`，或用 Android Studio 打开项目。

```bash
./gradlew :app:assembleDebug :app:lintDebug
```

本机已安装 Gradle 9.6.1 时，也可以直接运行 `gradle :app:assembleDebug :app:lintDebug`。

APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。使用 ADB 安装时运行 `adb install -r app/build/outputs/apk/debug/app-debug.apk`。
