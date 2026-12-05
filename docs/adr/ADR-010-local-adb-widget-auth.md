# ADR-010：本机授权，经 127.0.0.1:5555 执行 grantbind（v4 §05）

- 状态：接受（2026-12-05，用户批准 `tv-launcher-design-v4.html`）
- 日期：2026-12-05
- 影响：新模块 `opt:localadb`、`feature:widgets`（授权面板与本机授权页）、`app`（桌面设置「小组件授权」行、状态接口）

## 背景

矩阵里没有一台模拟器有 `ACTION_APPWIDGET_BIND` 的处理者，GTV16_Ref 也没有。现在添加第三方小组件，只能用电脑执行 `adb shell appwidget grantbind`。

2026-11-06 在 api34g 上实测过另一条路：一个全新密钥的旧式 ADB 客户端连接设备自己的 127.0.0.1:5555，系统会弹出「允许 USB 调试吗？」，用户按「允许」后得到 uid 2000 的 shell，足够执行 `appwidget grantbind`。

## 方案

### 1. 最小 ADB 客户端（`opt:localadb`，自写，不引入第三方库）

- 消息头 24 字节，小端；协议版本 `0x01000001`。
- 只实现旧式 RSA 认证与 `shell:` 服务：CNXN、AUTH、OPEN、OKAY、WRTE、CLSE。
- 目标地址写死为 `127.0.0.1`，一次性会话，用完即关。

### 2. 密钥

- AndroidKeyStore 里的 RSA-2048，私钥不可导出。API 23 起可用。
- 签名用 `NONEwithRSA` 加 PKCS#1 填充，签的是 SHA-1 DigestInfo 前缀加 20 字节令牌。
- 公钥按 mincrypt 格式编码，Base64 后接 ` mylauncher@tv`。
- 指纹是公钥 Base64 解码后的 MD5，与系统对话框里显示的一致。

### 3. 流程

页面 `local_auth`，依次是：

- ① 开发者选项，读 `DEVELOPMENT_SETTINGS_ENABLED`；
- ② USB 调试，读 `ADB_ENABLED`；
- ③ 允许调试：先用 300ms 超时探测端口，通了再连接，然后等待系统对话框；
- ④ 授权：执行 `appwidget grantbind`，需要时再执行 `pm grant … READ_TV_LISTINGS`；
- ⑤ 收尾：恢复 USB 调试的原值，删除密钥。

①② 用 ContentObserver 监听，条件满足后页面自动前进。

出错的情况：

- 端口不通：显示「无法连接本机调试端口」，给出「重试」和「其他方式」；
- 用户取消，或 60 秒没有响应：回到第 ③ 步。

### 4. 入口

- 小组件选择器的授权面板：「在本机授权」（默认焦点）、「其他方式」。「其他方式」里是现有的「用电脑授权」。
- 桌面设置新增一行「小组件授权」。
- 首次启动引导（M5）的「启用第三方小组件」一步，改为进入本机授权。

### 5. 安全边界

- 不扫描，也不连接其他地址。
- 没有后台服务。
- 不自动点击系统对话框，不使用无障碍服务。
- 授权成功后销毁密钥。

## 影响到的检查（需要用户决定是否改工具包）

| 检查 | 现判据 | v4 |
|---|---|---|
| D316 | 授权页 → 用电脑授权 → grantbind → 添加成功 | 授权页 → 在本机授权 → 系统对话框「允许」→ 添加成功。电脑路径移到「其他方式」后另测 |

建议新增 N3：从「开发者选项 关」开始，经系统对话框「允许」后：

- grantbind 生效，小组件添加成功；
- 结束后 `adb_enabled` 恢复原值；
- Keystore 里不再有授权密钥。

## 文案

新增下列文字，需要用户加入 `ui_copy.json` 并重新冻结：

- 在本机授权
- 其他方式
- 开发者选项
- USB 调试
- 允许调试
- 添加第三方小组件
- 读取频道与节目
- 完成后关闭 USB 调试
- 无法连接本机调试端口
- `^密钥指纹 [0-9A-F:]+$`
- 连按 7 次「版本号」

## CONTRACT 增量

- 标签：`picker:auth:local`、`picker:auth:other`。
- 页面 `local_auth`，以及其中的标签：
  - `local_auth:dev`
  - `local_auth:adb`
  - `local_auth:allow`
  - `local_auth:restore`
  - `local_auth:retry`
  - `local_auth:other`
  - `local_auth:done`
- 状态接口 `localAuth`：`{"state", "adbWasEnabled", "keyPresent"}`。

## 只能在真机确认

- 各品牌电视打开「USB 调试」后是否监听 5555；
- 系统对话框能否用遥控器操作；
- `settings put global adb_enabled 0` 是否被固件拦截；
- Android 17 本地网络权限是否限制回环地址。
