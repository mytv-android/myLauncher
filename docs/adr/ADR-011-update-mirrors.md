# ADR-011：应用内更新使用多镜像源、测速与手动选择

- 状态：接受（2026-12-05，用户在本次任务中明确指定，参考 myMusic 的实现）
- 日期：2026-12-05
- 影响：`core:update` 的版本文件读取与 APK 下载、`app` 的更新页；不改变 `acceptance/CONTRACT.md` §9 的版本文件格式。

## 背景

1. 设计稿 §16 只规定「读取一个版本文件」，默认地址是 GitHub Releases。国内网络下 GitHub 经常超时，用户需要可用的镜像与回退路径。
2. myMusic 已有成熟做法：内置镜像清单（离线兜底）与 gitee `my-mirror` 在线清单合并；并发测速选最快线路；用户可手动指定线路；下载逐线路回退，并有速度门槛。
3. 本次任务要求 myLauncher 的应用内更新采用同一套做法。

## 方案

1. **线路清单**（`UpdateMirrors`）
   - 内置线路编译进 APK：GitHub 直连、6 个加速前缀、1 个慢速兜底、3 个只服务 raw 的线路。远端不可用时这就是离线兜底。
   - 运行时从 `https://gitee.com/mytv-android/my-mirror/raw/master/mirrors.json` 拉取最新清单，缓存 6 小时；同 id 覆盖内置项，新 id 追加。`direct` 永远保留且启用。
   - 远端项只接受 https、443、无用户信息/查询/片段、非本机或内网主机；最多 40 条。
2. **适用范围**
   - 只改写 GitHub 主机（`github.com`、`www.github.com`、`api.github.com`、`raw.githubusercontent.com`）的地址。
   - `update_url` 指向其他主机（验收的 MockServer、局域网自建源）时原样使用，不测速、不套前缀。D511 因此不受影响。
3. **测速与选择**（`MirrorSelector`）
   - 自动（默认）：并发 HEAD 探测所有适用线路，3 秒超时，按耗时升序；不可达线路保留在末尾兜底。结果缓存 5 分钟，检查与下载分别按目标地址缓存。
   - 手动：用户选中的线路排第一，其余线路仍测速排序作为回退。
4. **下载**（`UpdateDownloader`）
   - 按线路顺序逐个尝试；每条线路每分钟速度低于约 205 KB（前 5 秒不足 1 MiB，文件更小时要求 5 秒内下完）即放弃并换下一条。
   - 每条线路独立校验大小与 SHA-256；全部失败才报 `network`。包名、签名、versionCode、minSdk 的现有校验不变。
5. **设置**
   - `launcher_settings` 新增 `update_mirror`：`auto` 或线路 id，默认 `auto`。
   - 更新页新增一行（标签「下载」，值「自动」或线路名），展开后可选择线路；选择立即重新检查更新。
   - 状态接口的 `update` 对象不增加字段，CONTRACT §9 不变。

## 影响

- 新增界面文字只有「下载」与「自动」，两者都在 `ui_copy.json` 的 exact 白名单内，S11 与默认路径的 D199 不受影响。
- 展开后的线路列表显示清单里的主机名（如 `gh-proxy.org`）。这些是运行期数据，未写入 `strings.xml`，但如果验收或用户展开该列表，D199 会把它们判为白名单外文字。建议下次重新冻结工具包时在 `ui_copy.json` 增加主机名 pattern，例如 `^[a-z0-9][a-z0-9.-]*\\.[a-z]{2,}$`。默认折叠、默认自动，现有检查不会展开该列表。
- 不新增第三方依赖、权限或清单项；release 中同样生效。

## 验证

- `gradlew :core:update:testDebugUnitTest :app:assembleStandardDebug`。
- `UpdateMirrorTest` 覆盖前缀与 raw 地址拼接、仅 GitHub 目标套镜像、远端覆盖与直连保留、手动钉选顺序、测速排序与不可达兜底。
- D511 使用非 GitHub 的 MockServer，线路解析直接返回原地址。
