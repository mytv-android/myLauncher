# ADR-012：应用内 myHarness 与三端受控 Agent

- 状态：接受（2026-12-22，用户审阅 `docs/myHarness-design.html` 后明确指示“可以，实现”；版本号随后更正为 1.0；同日用户补充要求提供读取 logcat 与应用日志的工具，已更新第 5 条与设计稿工具表）
- 日期：2026-12-22
- 影响：`core:harness`、`data:harness`、`feature:harness`、`:app`、`feature:phone-organizer`、桌面设置、内容历史与播放事件；不修改系列应用、冻结设计稿、PLAN 或验收工具包

## 背景

用户需要在应用内自行配置 LLM，用自然语言调整设置、诊断本地播放、分析桌面浏览记录和查找视频。入口在电视顶栏「主页 / 应用 / 小组件 / 我的」中的「我的」，手机与电脑沿用「我的」并允许其他网页通过浮动按钮呼出。模型既可由用户选择，也可自动路由；工具调用、主流流式端点、推理级别与统一 UA 都必须有真实实现，不能用演示数据冒充执行结果。

## 方案

1. **模块**
   - `core:harness`：Agent、Skill、工具描述、权限、运行事件、协议模型与可独立测试的流式分帧／聚合。
   - `data:harness`：OkHttp 传输、OpenAI Chat／Responses、Azure、Anthropic、Gemini、Ollama 方言，Keystore 密钥包裹，端点与会话持久化，运行状态机。
   - `feature:harness`：电视「我的」、对话、Agent 选择、工具确认、接口与模型设置。
   - `:app` 连接真实 Repository 和系统能力；`feature:phone-organizer` 复用已有配对会话与 Host 校验暴露远程 API 和网页。
2. **不新增厂商 SDK。** 复用 ADR-003 已批准的 OkHttp 4.12.0、现有 Room、DataStore 与 Compose。所有 Provider 请求（包括测试与重试）使用 `User-Agent: myHarness/{versionName}({applicationName})`；1.0 对应 `myHarness/1.0(myLauncher)`。拒绝跨主机重定向复制凭据。
3. **协议与推理级别。** SSE／NDJSON 统一为追加式事件；工具参数只有在完整、JSON 与 Schema 合法且未被截断时才可执行。推理级别按方言和用户明确选择的能力映射，不静默猜测字段。仅对环回、链路本地与 RFC1918 主机允许 HTTP（用于本机／局域网 Ollama 等），公网明文由 `RequestPolicy` 拒绝；release 清单开启 `usesCleartextTraffic` 以让系统层放行这些私有 HTTP 地址，公网限制仍由应用代码执行。
4. **安全与权限。** API Key 由 Android Keystore 包裹密钥加密，保存在 noBackup 应用私有目录，响应与日志不回显。工具分为普通只读、私有只读、界面动作、写入／主动外发；写入逐项展示差异并确认。模型无 shell、ADB、SQL、任意 Intent、任意 HTTP、安装、卸载、PIN 或权限授予能力。
5. **真实数据与日志诊断。** 新增桌面行为 HistoryRepository、本地播放事件记录与桌面自身的脱敏环形日志 `filesDir/diag/app.log`；不把 Watch Next 当完整历史，不读取其他应用私有历史。诊断 Agent 提供 `logs.app`（读取桌面应用日志）与 `logs.logcat`（默认只读桌面进程 logcat；`scope=system` 仅在用户明确要求且系统已授予 READ_LOGS 时可用，否则返回 `LOG_ACCESS_DENIED`）；日志按级别、时间、标签与关键词过滤，凭据脱敏，结果标记为不可信数据。设置写入经过 Registry、版本检查与回读；内容打开沿用包名安全校验。
6. **电视与远程 UI。** 「我的」是独立顶栏页面，不在主页增加内容板块，电视不使用悬浮按钮。远程端只经电视的局域网配对服务访问 Harness，不直接携带密钥请求 Provider；事件流支持序号恢复。

## 与验收工具包的关系

- 本次新增的「我的」、myHarness、Agent、接口配置等界面文字来自用户已批准的方案，未修改 `acceptance/` 下的任何文件；本次不宣称正式里程碑验收通过。
- 新页面不擅自增加 CONTRACT 之外的测试标签或调试状态字段，不针对现有设备检查改变行为。
- 实施门禁为本功能单元测试、协议 golden chunk 测试、`gradlew test` 与构建／界面验证。

## 验证重点

- 每种方言在任意字节边界切分后得到相同事件；覆盖 UTF-8、CRLF、多行 data、并行工具、非法参数与截断。
- 工具确认前零副作用，写工具串行，陈旧版本不得覆盖新值。
- Keystore 落盘不含明文 secret；所有请求 UA 精确，跨源不转发凭据。
- 电视焦点闭环、离开与返回恢复；远程 API 未配对不可访问，密钥永不出现在响应中。
