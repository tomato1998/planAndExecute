# Lobster 与行业 Agent 框架竞品对比

## 1. 竞品全景图

截至 2026 年，AI Agent 编排框架按**编排范式**可分为五大类：

| 范式 | 代表产品 | 核心特征 |
|------|---------|----------|
| 声明式流水线编排 | **Lobster**, Dify, n8n | 预定义/LLM生成 流水线 JSON，引擎确定性执行 |
| LLM ReAct 循环 | **OpenAI Codex**, Claude Code, Cline | LLM 逐步推理-执行-观察循环，每步回调 LLM |
| Gateway + Skills 网关 | **OpenClaw (龙虾)**, QClaw | 自托管网关 + 模块化 Skills，LLM 选择调用 |
| 预置多 Agent 系统级 | **腾讯 Marvis**, MiniMax Mavis | 出厂预置 Agent 团队，主 Agent 自动拆解任务 |
| 图/对话/角色编排框架 | **LangGraph**, CrewAI, AutoGen/MAF, OpenAI Agents SDK, Semantic Kernel, Mastra, MetaGPT | 开发框架级，提供编排原语供开发者构建 |

---

## 2. 深度对比：三大标杆产品

### 2.1 OpenAI Codex -- Agent Loop 状态机

**概述**：OpenAI 的软件工程 Agent，2025 年从「代码补全引擎」重构为「软件工程 Agent」，2026 年每周超 100 万开发者使用。

**架构**：

```
用户请求 → Codex Agent (LLM 推理)
               | 状态机循环
         [推理] → [工具调用] → [观察结果] → [再推理] ...
               |
         文件操作 / Shell 命令 / 浏览器 / 多 Agent 并行
```

**核心特点**：
- **ReAct 循环**：没有预定义的流水线，完全是 LLM 驱动的推理-执行-观察循环
- **上下文窗口管理**是核心工程难点（原生上下文压缩、compaction）
- **多 Agent 并行**：2026 年支持同时驱动多个 Agent 在不同环境中工作
- **长时间任务**：支持跨越数小时甚至数天的复杂工程任务
- **三层架构**：Agent 层 → Harness 工程层 → 工具层

**优势**：极度灵活，LLM 随时可调整策略，适合开放域编程任务
**劣势**：每步都过 LLM（慢、贵），缺乏确定性控制流，可观测性弱

---

### 2.2 OpenClaw (龙虾) -- Gateway + Skills 网关模式

**概述**：2026 年最火的开源 AI Agent 框架（GitHub 25万+ Stars），由奥地利开发者 Peter Steinberger 创建，MIT 开源协议。中文社区因图标形似龙虾而称其为「小龙虾 AI」。

**架构（四大模块）**：

```
用户指令 (WhatsApp/微信/飞书/QQ/CLI...)
    |
[Gateway]  <-- 消息路由 + 多渠道接入（15+ 通讯渠道）
    |
[Agent]    <-- LLM 推理 + 任务规划
    |
[Skills]   <-- 模块化技能包（文件操作、Shell、浏览器、邮件...）
    |
[Memory]   <-- 持久化记忆（SQLite/PostgreSQL）
```

**核心特点**：
- **Skills 是核心抽象**：每个 Skill 是独立的执行单元（类似 Lobster 的 Plugin）
- **本地优先**：数据不离开用户设备，隐私安全
- **系统级操作权限**：可读写文件、执行 Shell、控制浏览器
- **衍生生态丰富**：NanoClaw（极简）、ZeroClaw（Rust 零开销）、TinyClaw（多 Agent 隔离工作区）、SafeClaw（安全增强）
- **TypeScript + Swift** 开发，MIT 协议

**优势**：开源、可定制、隐私安全、Skills 生态庞大、多通讯渠道接入
**劣势**：本质是 LLM 逐步调用 Skills，没有显式流水线编排层，确定性控制流弱

---

### 2.3 腾讯 Marvis -- 1+5 预置多 Agent

**概述**：腾讯 PCG 应用宝团队推出的操作系统级 AI 助手，2026 年 5 月发布，面向 Windows、Mac、安卓三端。

**架构（1+5 Agent 模型）**：

```
用户输入（语音/文字/手势/截图）
    |
[Master Agent] <-- 意图识别 + 任务拆解 + 调度编排 + 冲突仲裁
    | 并行派发
+--------+--------+--------+--------+--------+
|File    |Computer|App     |Browser |Search  |
|Agent   |Agent   |Agent   |Agent   |Agent   |
|文件搜索|系统运维|应用操作|网页交互|信息搜索|
+--------+--------+--------+--------+--------+
    |
[结果汇总] --> 交付用户
```

**核心特点**：
- **预置 Agent 团队**：用户零配置即可使用，6 个出厂 Agent
- **操作系统级深度集成**：与微软/英特尔战略合作，可调用系统 API
- **并行执行**：主 Agent 自动拆解任务，多 Agent 并发处理
- **隐私模式**：可切换本地大模型
- **跨端协同**：支持手机远程操控电脑

**优势**：开箱即用、系统级操控、并行效率高、普通用户无门槛
**劣势**：封闭生态、不可自定义 Agent/工具、任务拆解完全依赖 LLM

---

## 3. 主流框架横向对比表

### 3.1 开发框架类对比

| 维度 | **Lobster** | LangGraph | CrewAI | AutoGen / MAF | OpenAI Agents SDK | Dify | Semantic Kernel | Mastra | MetaGPT |
|------|-------------|-----------|--------|---------------|-------------------|------|-----------------|--------|---------|
| 出品方 | SmartEmployee | LangChain Inc | CrewAI Inc | Microsoft | OpenAI | LangGenius | Microsoft | Mastra | 社区 |
| 编排方式 | 声明式 JSON 流水线 | 有向状态图 | 角色+任务+团队 | 对话+对话代理 | 事件驱动循环 | 可视化拖拽 | 插件+流程编排 | Workflow+Agent | 软件公司模拟 |
| 控制流确定性 | **高**（解析后路径确定） | 高（图遍历） | 中（任务链） | 低（动态对话） | 中（Agent循环） | 高（拖拽流） | 中 | 中 | 低 |
| LLM 调用次数 | **1 次 + THINK 按需** | N 次/步 | N 次/步 | N 次/对话轮 | N 次/步 | 1-N 次 | N 次/步 | N 次/步 | N 次/步 |
| 并行能力 | CompletableFuture.allOf | 子图+条件边 | 任务链间接 | 对话循环 | Agent 循环 | 内置并行 | 插件+异步 | Workflow 并行 | 角色并行 |
| 人工介入 | **APPROVAL 审批闸点** | Human-in-the-loop | 无内置 | 可配置 | 无内置 | 审批节点 | 无内置 | 无内置 | 无内置 |
| 可观测性 | **每节点 NodeExecution** | LangSmith 深度 | 基础日志 | 内置日志 | 内置 Tracing | 可视化面板 | 可配置 | 内置可观测 | 基础日志 |
| 状态持久化 | contextData 内存 | 内置 Checkpointer | 外部存储 | 可配置 | 内置 | 数据库 | 外部集成 | Memory 模块 | 文件系统 |
| 多 Agent 支持 | **Supervisor + AGENT 节点** | 子图+条件边 | 核心能力 | 核心能力 | 可组合 | 弱 | 插件支持 | Agent 编排 | 核心能力 |
| 学习曲线 | 中（JSON 定义） | 中（图概念） | 低（角色隐喻） | 中（对话抽象） | 低（API 简洁） | **最低（拖拽）** | 中 | 低 | 中 |
| 编程语言 | **Java 21** | Python/TS | Python | Python/.NET | Python/TS | Python | Python/Java/C# | TypeScript | Python |
| 开源协议 | 项目内部 | MIT | MIT | MIT | MIT | Apache 2.0 | MIT | MIT | MIT |
| 生产案例 | 企业内部系统 | Cisco, Uber, LinkedIn | 中小企业广泛 | Microsoft 内部 | OpenAI 生态 | 企业 AI 场景 | .NET 企业 | 全栈 AI 应用 | 研究场景 |

### 3.2 产品级系统对比

| 维度 | **Lobster** | **OpenAI Codex** | **OpenClaw** | **腾讯 Marvis** |
|------|-------------|------------------|--------------|-----------------|
| 产品形态 | 企业内部引擎 | 编程 Agent 产品 | 开源 Agent 框架 | 桌面 AI 助手 |
| 编排方式 | JSON 声明式流水线 | LLM ReAct 循环 | Gateway + Skills | 1+5 预置 Agent |
| LLM 依赖度 | 低（1 次生成） | 高（每步调用） | 高（每步调用） | 高（拆解+执行） |
| 执行速度 | **快**（引擎确定性执行） | 慢（LLM 推理延迟） | 中 | 中 |
| 执行成本 | **低** | 高 | 中高 | 中 |
| 可审计性 | **强**（JSON 可版本管理） | 弱（日志流） | 中（Skill 日志） | 弱 |
| 可重试性 | **精确到节点级** | 靠 LLM 重试 | Skills 自带 | 内置 |
| 人工审批 | **APPROVAL 闸点** | 无 | 无 | 无 |
| 系统级操作 | 否（业务工具） | 是（文件/Shell） | 是（系统级） | 是（操作系统级） |
| 开源 | 项目内部 | 部分开源 | MIT 开源 | 闭源 |
| 可定制 | **高**（Plugin + Agent） | 低 | 高（Skills 生态） | 低（封闭） |
| 隐私保护 | 可自托管 | 云端 | **本地优先** | 本地+云端 |

---

## 4. Lobster 的差异化定位

### 4.1 为什么选择「声明式 JSON 流水线」

Lobster 是四类产品中唯一采用「LLM-as-Planner + Engine-as-Executor」声明式方案的。这个选择的背后是**对企业场景核心诉求的优先级排序**：

```
企业场景诉求优先级：
  1. 可靠性 > 灵活性    → 确定性执行路径，可精确重试
  2. 可审计 > 可定制    → JSON 流水线是可读的执行计划，可 review、版本管理
  3. 低成本 > 高智能    → LLM 仅调用 1 次，不是每步都调用
  4. 可观测 > 高自由度  → 每节点有完整执行记录
  5. 人工介入 > 全自动  → APPROVAL 闸点让关键步骤可暂停等人工确认
```

### 4.2 优势总结

| 优势 | 说明 | 对比 |
|------|------|------|
| 成本低 | LLM 仅调用 1 次生成流水线，后续由引擎执行 | Codex/OpenClaw 每步都调用 LLM |
| 速度快 | 引擎执行比 LLM 推理快几个数量级 | 纯 ReAct 循环的延迟来源是 LLM |
| 可审计 | JSON 流水线是可读的执行计划 | Codex 的执行路径不可预知 |
| 可重试 | 确定性流程可以精确地从失败节点重试 | ReAct 循环难以精确定位失败点 |
| 人工审批 | APPROVAL 节点支持关键步骤暂停等待确认 | Codex/OpenClaw/Marvis 均无此功能 |
| 双层编排 | Supervisor 顶层路由 + Pipeline 底层执行 | 大多数框架只有一层 |
| 动态决策 | THINK 节点在流水线内按需回调 LLM | 比纯 ReAct 更可控，比纯静态更灵活 |

### 4.3 劣势与局限

| 劣势 | 说明 | 缓解措施 |
|------|------|----------|
| 灵活性依赖 JSON 质量 | LLM 生成的 JSON 直接决定执行效果 | 错误纠正重试（最多 3 次）+ 经验回忆 |
| 不支持开放域探索 | 预定义的流水线不适合开放式编程任务 | THINK 节点提供有限的动态决策能力 |
| 缺少可视化 | 目前无拖拽式编辑器 | JSON 本身可读性尚可，可后续增加可视化 |
| 学习成本 | 需要理解 7 种节点类型和 JSON Schema | 本文档 + Prompt 约束 |
| 单语言 | 目前仅 Java 实现 | LangGraph/Mastra 等支持多语言 |

### 4.4 适用场景矩阵

| 场景 | 推荐方案 | 理由 |
|------|---------|------|
| 企业内部多步骤业务流程 | **Lobster** | 确定性、可审计、人工审批、低成本 |
| 开放域编程任务 | **Codex** / Claude Code | 需要 LLM 逐步推理和灵活调整 |
| 个人桌面自动化 | **OpenClaw** / **Marvis** | 需要系统级操作权限，开箱即用 |
| 多角色内容协作 | **CrewAI** | 角色隐喻直观，上手快 |
| 复杂状态机流程 | **LangGraph** | 有向图编排，支持循环和状态持久化 |
| 快速原型 / 非技术团队 | **Dify** | 拖拽式工作流，零代码 |
| .NET 企业应用 | **Semantic Kernel / MAF** | 微软生态深度集成 |
| TypeScript 全栈 AI 应用 | **Mastra** | TS-first，内置 Workflow + Memory |
| 研究 / 实验性项目 | **AutoGen** | 对话式多 Agent，灵活度高 |
| RAG 知识库问答 | **LangChain** / LlamaIndex | RAG 生态最完善 |

---

## 5. 选型决策树

```
你的场景是什么？
|
+-- 需要确定性执行 + 可审计 + 人工审批？
|   └-- 是 --> Lobster（声明式流水线）
|
+-- 需要 LLM 逐步推理的开放域编程？
|   └-- 是 --> Codex / Claude Code / Cline
|
+-- 需要操作系统级自动化（文件/Shell/浏览器）？
|   +-- 开源 + 可定制 --> OpenClaw (龙虾)
|   +-- 开箱即用 --> 腾讯 Marvis
|
+-- 需要多 Agent 角色协作？
|   +-- 快速原型 --> CrewAI
|   +-- 生产级图编排 --> LangGraph
|   +-- 对话式研究 --> AutoGen
|
+-- 需要快速搭建 AI 应用（非技术团队）？
|   └-- Dify（可视化拖拽）
|
+-- 需要 RAG 知识库问答？
|   +-- 灵活组件化 --> LangChain
|   +-- 专注 RAG --> LlamaIndex
|
+-- 需要 .NET 企业级 Agent？
|   └-- Semantic Kernel / Microsoft Agent Framework
|
+-- 需要 TypeScript 全栈 AI？
|   └-- Mastra
|
+-- 需要大规模 Agent 集群？
|   └-- Swarms
```

---

## 6. 技术趋势与展望

### 6.1 行业趋势

2026 年 AI Agent 框架的几个关键趋势：

1. **从「对话式」到「执行式」**：AI 不再只是回答问题，而是真正执行操作（OpenClaw 和 Marvis 代表了这一趋势）
2. **多 Agent 协作成为标配**：几乎所有框架都支持或正在添加多 Agent 编排能力
3. **MCP 协议标准化**：跨框架、跨平台的工具调用标准正在形成（腾讯 Marvis 已计划接入）
4. **可视化 + 代码双轨**：Dify 的拖拽 + LangGraph 的代码编排各有市场，未来可能融合
5. **Agent 即服务（AaaS）**：从开发框架向产品化演进（Codex 从 CLI 到桌面到云端）

### 6.2 Lobster 的演进方向

基于行业趋势，Lobster 可考虑以下演进：

| 方向 | 说明 |
|------|------|
| 增强 THINK 节点 | 支持多轮 LLM 交互的 sub-loop，融合 ReAct 灵活性 |
| 可视化编辑器 | 拖拽式流水线设计 + JSON 双向同步 |
| MCP 协议集成 | 标准化外部工具调用，对接更广泛的工具生态 |
| 流水线版本管理 | JSON 流水线作为可版本管理的配置资产 |
| 流式输出 | SSE/WebSocket 实时推送节点执行状态 |
| 分布式执行 | 跨节点分布式流水线执行（微服务场景） |
