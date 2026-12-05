# ADR-009：频道读取权限、默认上屏规则与系列直连按包启用（v4 §04）

- 状态：接受（2026-12-05，用户批准 `tv-launcher-design-v4.html`）
- 日期：2026-12-05
- 影响：`app`（权限申请、管理频道页入口）、`data:channels`、`feature:home`（管理频道页）

## 背景

真机上首页看不到任何推送的频道，原因有三条：

1. 清单里声明了 `READ_TV_LISTINGS`，但运行时从未申请。验收用 `adb install -g` 安装，把这个问题遮住了。
2. 第三方应用的频道默认是「待处理」，主页不显示。
3. 系列直连只在 API 23–25 或没有 TvProvider 时启用。真实的 myBV 不发布频道，所以它的行在 API 26+ 上永远出不来。

## 方案

1. **读取权限。** 只在 API 26+ 且存在 `android.media.tv` authority 时处理。
   - 首次启动时申请一次 `READ_TV_LISTINGS`。首次启动引导属于 M5，现在还没有，等引导页实现后改为其中一步「显示应用推送的频道」。
   - 管理频道页顶部显示「频道与节目：已授予 / 未授予」，未授予时带「允许」（`channels:perm`）。系统还会弹窗时再申请一次；拒绝过且 `shouldShowRequestPermissionRationale` 为 false 时，打开本应用的应用信息页。
   - 授予后立即刷新频道仓库与 Watch Next，不需要重启。
2. **初始状态只算一次。** 频道第一次被看到时算出初始状态，写入审批表；之后只有用户操作能改它。
   - 系列应用（证书匹配）：`approved`，`reason = series`。
   - `browsable = 1`：`approved`，`reason = system`。
   - 收到过该应用的第一个 `CHANNEL_BROWSABLE_REQUESTED`：`approved`，`reason = first_request`。
   - 该应用 `_id` 最小的 `TYPE_PREVIEW` 频道：`approved`，`reason = default`。
   - 其余：`pending`。
3. **`onBrowsableRequested`。** 该包的第一次请求批准，之后的请求进入待处理。已经有状态的频道不改。
4. **系列直连按包启用。** 启用条件从「API 23–25 或没有 TvProvider」改为「TvProvider 里没有该系列应用的任何行」，按包判断。同一节目两路都有时仍以 TvProvider 为准。
5. **管理频道页。**
   - 按应用分组，系列应用在前。
   - 每行是频道名、可能的「待处理」标记，以及「显示 / 不显示」切换。
   - 右侧预览焦点频道的前三个节目。
6. **主页频道行。** 不设上限。系列应用在前，其他应用在后，组内按批准时间排序。

## 影响到的检查（需要用户决定是否改工具包）

| 检查 | 现判据 | v4 |
|---|---|---|
| 准备阶段 | 桌面用 `install -g` 安装 | 桌面不带 `-g`，需要权限的检查先走 N1 |
| D301 | 非系列应用的请求进入待处理，主页不显示 | 第一次请求 → 显示；同一应用之后的请求 → 待处理 |
| D314 | 不在信任名单的直连 Provider：不调用，频道待处理 | 仍不调用；它经 TvProvider 发布的频道按第三方规则处理 |
| D315 | API 23–25 从直连读取 | TvProvider 里没有该系列应用的行时读直连（任何 API） |

建议新增的检查：

- N1：读取权限的申请、拒绝与再次授予；
- N2：默认上屏规则；
- N5：系列直连按包启用。

## 文案

新增「频道与节目：已授予」与「频道与节目：未授予」。首次启动引导实现后，还要加「显示应用推送的频道」。这几条不在冻结的白名单里，需要用户加入白名单并重新冻结。

## CONTRACT 增量

- 标签：`channels:perm`、`onboarding:channels`。
- 状态接口：
  - `permissions.tvListings`，布尔；
  - `approvals[].reason`，取 `series | system | first_request | default | user`。
