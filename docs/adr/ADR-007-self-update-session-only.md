# ADR-007：自更新只使用 PackageInstaller 会话，不保留 FileProvider 回退

- 状态：接受（2026-12-05，用户在本次任务中明确指定）
- 日期：2026-12-05
- 影响：`core:update`、`core:install`、`app` 的更新页与安装结果接收器；偏离设计稿 §16「会话失败时回退 ACTION_VIEW + FileProvider」以及 S09 对 FileProvider 的静态要求。第三方推送安装仍按 ADR-006 保持 `USER_ACTION_REQUIRED`。

## 背景

1. 本次任务明确要求自更新主路径必须是 `PackageInstaller` session，APK 字节直接写入私有会话；不得继续使用 `ACTION_INSTALL_PACKAGE` / `ACTION_VIEW` 打开 APK。
2. 设计稿 v3.4 §16 保留了会话失败后的 `ACTION_VIEW + FileProvider` 回退，冻结验收包 S09 也因此要求 release Manifest 声明 FileProvider。
3. 自更新包已经在安装前完成包名、versionCode、签名、minSdk、大小与 SHA-256 校验；会话失败时更需要保留明确错误与权限恢复路径，而不是切换到另一个安装入口。
4. `USER_ACTION_NOT_REQUIRED` 只是请求。installer of record 不匹配、首次自更新或 OEM 策略仍会返回 `STATUS_PENDING_USER_ACTION`，必须由显式结果接收器拉起系统确认，失败时显示可操作状态。

## 方案

1. `core:update` 负责版本文件、启动/每 3 小时检查、失败退避、私有目录下载、完整性校验、APK 身份校验与更新状态。
2. `core:install.SelfUpdateInstaller` 负责创建会话、写入 `base.apk`、API 31+ 请求 `USER_ACTION_NOT_REQUIRED`、API 33+ 设置下载文件来源，并使用显式 mutable `PendingIntent` 回调。
3. `InstallStatusReceiver` 持久化安装结果并处理三种路径：直接成功、`STATUS_PENDING_USER_ACTION` 拉起确认、其他状态映射为明确失败。后台无法拉起 Activity 时使用通知兜底。
4. API 26+ 在安装前检查 `canRequestPackageInstalls()`；未允许时打开系统设置，返回前台后仅在实际打开过设置页时续装。API 23–25 使用全局安全设置。
5. `MY_PACKAGE_REPLACED` 清理更新临时文件与会话跟踪；当前工程没有需要手动重建的前台服务或闹钟，WorkManager 持久任务由系统恢复，正常启动会重新创建 LauncherModel。
6. 不声明 FileProvider，不实现 `ACTION_VIEW` / `ACTION_INSTALL_PACKAGE` 回退。

## 影响

- S09 的「缺少 FileProvider」是与本次明确需求冲突的旧门禁；在用户决定修改设计稿或验收工具包前，完整 M5 静态验收不会因本 ADR 变成通过。
- D511 的包名与 versionCode 拒绝路径不依赖 FileProvider。
- 第三方 APK 推送安装不受本 ADR 影响，仍使用 `feature:phone-organizer` 的强制确认会话。

## 验证

- `gradlew test :app:assembleStandardDebug` 通过。
- api28 `Television_720p` 上 `D511` 与 `D199` 通过。
