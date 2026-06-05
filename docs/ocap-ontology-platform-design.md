# OCAP 本体平台模型、规则推理与分段知识图谱设计研究

版本：v1.0
日期：2026-06-04
范围：晶圆厂 MES OCAP 场景下的本体模型、规则推理、知识图谱与前端展示设计

## 1. 结论先行

这个项目不应该被设计成“把全厂 MES 数据库画成一张图”的平台，也不应该被设计成“把流程图搬到网页上”的平台。它更适合被收束为一个面向 OCAP 场景的语义工作台：

```text
本体模型：定义 OCAP 世界里有什么对象、属性、关系、约束和词汇边界。
规则推理：定义在什么条件下，可以从已有事实推出新事实或处理建议。
知识图谱：围绕一个事件或一个 Case，展示当前事实、证据、规则命中和推理结论。
```

三者必须区分：

| 层次 | 本质 | 典型内容 | 不应该混入 |
|---|---|---|---|
| 本体模型 | 领域语义结构 | 类、对象属性、数据属性、枚举、约束、样例实例 | 流程步骤、按钮动作、具体 Case 推理过程 |
| 规则推理 | 条件到结论的机制 | IF/THEN、property chain、阈值判断、动作推荐、推理解释 | 全量类树、页面操作流程 |
| 知识图谱 | 实例事实和证据链 | 某个事件、Case、Plan、Action、Evidence、Disposition 的局部链条 | 全量图谱、静态图片、泛泛业务说明 |
| 流程图 | 人和系统的执行顺序 | 选择 wafer、选择量测 tool、等待结果、提交处置 | 本体类层级、推理规则主体 |

用户前面提出的“问题中心”，例如“为什么 OOC001 触发 OCAP”、“为什么可以 release”，更准确地说不是本体模型的主结构，而是规则推理和知识图谱的验证场景。本体模型可以支撑这些问题，但不应该被这些问题直接组织成页面主干。

最终产品形态建议是：

```text
模型中心
  本体模型
  规则推理

知识图谱
  触发链
  行动链
  处置证据链
  升级责任链
```

这样既保持页面精简，又把本体、规则、图谱的职责分开。

## 2. 外部调研依据

### 2.1 Ontology 101 对本项目的启发

参考：[Ontology Development 101](https://protege.stanford.edu/publications/ontology_development/ontology101.pdf)

Ontology 101 的关键结论：

1. 本体首先是领域术语和关系的明确规格，不是数据库表结构，也不是流程图。
2. 建模要先确定领域和范围，再列术语、定义类、定义属性、定义约束、补实例。
3. Competency questions 是验证本体覆盖范围的测试问题，不等于前端信息架构。
4. 本体要尽量把领域知识和操作知识分开。这个原则正好对应本项目要区分本体模型、规则推理和流程图。

因此，OCAP 本体模型页不应该围绕“为什么触发”、“为什么放行”直接展开，而应该围绕“OCAP 领域有哪些稳定概念和关系”展开。那些“为什么”的回答应该由规则推理和图谱解释承接。

### 2.2 Protégé 对前端模型页的启发

参考：

- [Protégé Class Hierarchy](https://protegeproject.github.io/protege/views/class-hierarchy/)
- [Protégé Object Property Description](https://protegeproject.github.io/protege/views/object-property-description/)

Protégé 的界面思想不是默认画一张巨大的关系图，而是：

```text
左侧：类层级、属性层级
中间：当前类或属性的定义
局部：限制、注释、domain/range、inverse、实例
```

对本项目的前端启发是：

1. 本体模型页应该是“类树 + 概念详情 + 约束检查”的组合。
2. 对象属性应该有独立视图，展示 domain、range、inverse、cardinality、property chain 影响。
3. ABox 实例只是样例，不应该喧宾夺主。
4. 技术细节可以折叠，例如 IRI、OWL 片段、SHACL 片段、SPARQL 示例。

### 2.3 OWL 和 SHACL 对模型能力的启发

参考：

- [W3C OWL 2 Primer](https://www.w3.org/TR/owl2-primer/)
- [W3C SHACL](https://www.w3.org/TR/shacl/)

OWL 层适合表达：

```text
Class
ObjectProperty
DatatypeProperty
Individual
subClassOf
inverseOf
domain/range
property chain
```

SHACL 层适合表达：

```text
必填字段
最小/最大基数
取值类型
枚举范围
数据完整性检查
```

这说明前端本体模型页至少要能展示：

```text
类层级
对象属性
数据属性
约束
实例样例
模型质量
```

但 OWL property chain 和业务 IF/THEN 规则在产品上应该归到“规则推理”视图中展示。它们可以来自 OWL 公理，也可以来自规则引擎，但用户理解它们时关注的是输入事实、条件、输出事实和解释。

### 2.4 图谱可视化调研对知识图谱页的启发

参考：

- [Cambridge Intelligence: Hairball Effect](https://cambridge-intelligence.com/blog/hairball-effect-in-graph-visualization/)
- [Cambridge Intelligence: Big Graph Data Visualization](https://cambridge-intelligence.com/blog/big-graph-data-visualization/)
- [Neo4j Bloom Overview](https://neo4j.com/docs/bloom-user-guide/current/bloom-visual-tour/bloom-overview/)

复杂图谱产品的共同经验是：不能默认展示全量图。全量图会迅速变成 hairball，节点和边互相覆盖，用户看不到结论。

本项目知识图谱应该遵守这些原则：

1. 必须以事件、Case、Lot、Equipment 等锚点进入。
2. 必须按问题切片，例如触发链、行动链、处置证据链、升级责任链。
3. 默认节点数控制在 8 到 12 个，超过后聚合为分组节点。
4. 默认展开深度不超过 2 跳，允许用户手动展开。
5. 图谱节点和边必须来自 API 或配置，不允许硬编码静态图片。
6. 视觉上要区分显式事实和推理事实。

## 3. 项目现状依据

当前项目已经具备 OCAP 化的基础。

### 3.1 本体文件

`ontology/domain/ocap-mvp-v1.yaml` 已经声明：

```text
version: ocap-ontology-mvp-v1
id: wafer-ocap-ontology
label: 晶圆厂MES OCAP本体
namespace: http://www.semanticweb.org/ocap/ontology#
```

其描述明确写着：这是纯 OCAP 领域本体，覆盖异常事件、触发规则、OCAP 计划、case、动作执行、处置、证据和责任角色，不包含数据源、Mapping、RDF 作业或 LLM 日志等平台配置对象。

这说明本体边界已经是正确方向：领域本体只表达业务语义，平台运行对象不进入本体。

### 3.2 质量报告

`ontology/ocap-quality-report.json` 显示当前模型规模：

| 指标 | 数量 |
|---|---:|
| 类 | 38 |
| 对象属性 | 34 |
| 数据属性 | 29 |
| Competency questions | 4 |
| 通过的 competency questions | 4 |
| 验证检查项 | 8 |
| 通过验证项 | 8 |
| 本体 triples | 1499 |
| SHACL triples | 589 |
| 实例 triples | 576 |
| 状态 | pass |

质量报告中已经有 4 条 property chain：

```text
eventRelatedToLimit:
  eventBasedOnMeasurement -> measurementComparedWithLimit

eventTriggersPlan:
  eventViolatesRule -> ruleHandledByPlan

caseExecutesPlan:
  caseTriggeredByEvent -> eventTriggersPlan

caseRequiresAction:
  caseExecutesPlan -> planRequiresAction
```

这些是规则推理页的重点内容，不应该隐藏在本体模型页深处。

### 3.3 工作台配置

`ontology/workbench/ocap-semantic-workbench-v1.yaml` 已经提出：

```text
materialized-first OCAP chain view
图谱展示按触发链、动作链、处置证据链和升级责任链裁剪子图
```

这和本设计的方向一致。后续前端不应该在组件里硬编码分段逻辑，而应该逐步把分段配置沉到 workbench YAML 或后端 graph scope API。

### 3.4 当前前端基础

当前前端已经有三个相关入口：

```text
本体模型
知识图谱
规则推理
```

`ObjectModelView.tsx` 已经有：

```text
业务视图 / 本体视图
类树
ConceptStructurePanel
ModelReviewPanel
ontology-concept-lens
datatype property
object property
ABox 个体
OWL 关系语义
competency question
```

`BusinessGraphView.tsx` 已经有：

```text
ontology
trigger
action
disposition
escalation
```

说明当前实现已经接近正确方向，但需要进一步收束：

1. 本体模型页减少和具体问题链路的混合。
2. 规则推理页承担 property chain、IF/THEN、materialized fact 的解释。
3. 知识图谱页只展示锚点 Case 的局部链，不展示全量复杂图。

## 4. 场景 Excel 的参考意义

用户提供的 `/Users/yuhang/Downloads/场景.xlsx` 包含：

```text
NON ocap
OCAP flow
Qtime
Pirun
```

它不是本体模型草图，而是“业务场景需求材料”。它可以帮助我们抽取概念、动作、证据、规则条件和流程步骤，但不能直接复制成类层级或图谱图片。

### 4.1 可以进入本体候选的稳定名词

| 候选概念 | 来自场景 | 建模建议 |
|---|---|---|
| Lot | OCAP flow、Qtime、Pirun | 本体类，OCAP 上下文对象 |
| Wafer | OCAP flow | 本体类，Lot 的组成或处置对象 |
| MeasurementTool | OCAP flow、NON ocap | 本体类或 Equipment 子类 |
| MeasurementRecipe | NON ocap、OCAP flow | 本体类，Recipe 子类 |
| MeasurementResult | OCAP flow、Pirun | 本体类，证据和触发判断输入 |
| SPCChart | NON ocap、Pirun | EvidenceType 或 EvidenceArtifact 子类 |
| ControlLimit / SpecLimit | NON ocap、Pirun | 本体类，约束或判断输入 |
| ProcessTool | NON ocap、Pirun | Equipment 子类或属性 |
| Chamber | NON ocap、Pirun | 本体类 |
| Product | Pirun | 上下文类，当前 OCAP 只保留必要字段 |
| Layer | NON ocap、Pirun | 上下文类或 ProcessStep 属性 |
| Step / Stage | Qtime、Pirun | ProcessStep 或 ProcessStage |
| ReasonCode | OCAP flow | 枚举或字典 |
| Action | NON ocap、OCAP flow、Qtime | OCAPAction |
| Disposition | OCAP flow | DispositionDecision |
| Evidence | NON ocap、Qtime、Pirun | EvidenceArtifact |
| Owner / Role | NON ocap、Qtime | OCAPRole、OCAPActor |
| ReworkFlow | OCAP flow、Qtime | 动作目标或流程引用 |
| DRB / SRC | Qtime、NON ocap | 外部协作对象或 ActionType |
| Pilot / PiRun | Pirun | 后续子域，不应立即扩成当前 OCAP 主模型 |

### 4.2 应归入规则推理的判断句

Excel 中大量句子不是本体类，而是规则条件：

```text
判断是否量测 Recipe 问题
判断是否量测机台问题
判断是否需要加量
判断是否 SPC rule
判断是否 EDC spec issue
If need remeasurement?
If need addmeasurement?
Check 真假 Qtime
If need issue DRB?
If in loop?
if HTH CD +/-1nm?
InlineDefect if pass spec?
```

这些应该进入规则推理层，表达为：

```text
输入事实
判断条件
输出结论
推荐动作
解释文本
```

### 4.3 应归入流程设计的步骤

Excel 中的流程图步骤，例如：

```text
Select remeasurement wafer
Select measurement tool
Wait Result
Select ReasonCode & Action & Disposition
Auto Create Pilot
Push to run
Open recipe
Open tool
Close workflow
```

这些是用户操作或系统流程，不是本体概念。它们可以影响前端交互设计，但不应该直接建成本体类。

### 4.4 动作组合不能膨胀成类

Excel 中有很多组合动作：

```text
Release + Jobout
Release + Cancel Jobin
Release + Remeasure
Release + Jobout + Hold lot + Issue SRC
Release + Cancel Jobin + Hold + Issue SRC
Rls + Cancel Jobin + Auto SRC rework
```

不要建成：

```text
ReleaseCancelJobinAutoSrcRework
```

应该建模为：

```text
ActionPlan
  requiresAction Release
  requiresAction CancelJobin
  requiresAction IssueSRC
  requiresAction Rework
```

这样动作类型可复用，动作组合由实例或规则配置表达。

## 5. 产品信息架构

建议最终导航保持极简：

```text
模型中心
知识图谱
```

模型中心内部有两个页签：

```text
本体模型
规则推理
```

如果当前代码已经有独立的“本体模型 / 知识图谱 / 规则推理”三个导航，也可以保留，但视觉上要让它们形成明确层次：

```text
本体模型：静态语义定义
规则推理：动态推导机制
知识图谱：实例链路解释
```

不建议把数据源、语义映射、RDF 作业、LLM 日志、标准工件作为主导航。它们可以放到设置、导出、开发者折叠区或工作台二级入口。当前阶段聚焦核心价值，避免平台看起来像一个杂糅的管理后台。

## 6. 本体模型模块设计

### 6.1 模块目标

本体模型页回答：

```text
OCAP 领域有哪些稳定对象？
这些对象有哪些属性？
对象之间有哪些关系？
有哪些约束？
当前模型是否完整、可验证、可导出？
```

本体模型页不回答：

```text
某个 Case 为什么触发？
某个 Lot 为什么 release？
某条规则为什么命中？
工程师下一步怎么操作？
```

这些属于规则推理和知识图谱。

### 6.2 页面框架

推荐布局：

```text
页面顶部：模型状态条
  版本、命名空间、质量状态、类数量、属性数量、CQ 通过数

左侧：概念浏览器
  类
  对象属性
  数据属性
  枚举/字典
  搜索和分层过滤

中间：概念透镜
  当前选中类或属性的业务定义、语义结构、属性、关系、约束

右侧：模型检查器
  质量检查、被哪些规则使用、样例实例、技术细节折叠区
```

这个页面不需要大图作为主视觉。最多在概念详情中展示局部 1 跳关系，不展示全量本体图。

### 6.3 顶部模型状态条

顶部只保留高信号信息：

| 字段 | 示例 | 展示方式 |
|---|---|---|
| 模型名称 | 晶圆厂 MES OCAP 本体 | 标题 |
| 版本 | ocap-ontology-mvp-v1 | 小标签 |
| 命名空间 | ocap ontology namespace | 折叠或 tooltip |
| 类数量 | 38 | KPI |
| 对象属性 | 34 | KPI |
| 数据属性 | 29 | KPI |
| CQ 通过 | 4 / 4 | KPI |
| SHACL 状态 | pass | 状态徽标 |
| 本体状态 | draft | 状态徽标 |

不要在顶部放数据源数量、Mapping 数量、RDF 作业数量、LLM 调用数量。这些不属于本体模型核心。

### 6.4 左侧概念浏览器

左侧不是普通目录，而是本体导航器。

建议有 4 个切换：

```text
类
关系
字段
字典
```

类树建议按语义层分组，而不是完全按字母排序：

| 分组 | 包含 |
|---|---|
| 上下文对象 | Lot、Wafer、Equipment、Chamber、ProcessStep、Recipe、Product、Layer |
| 异常事件 | AbnormalEvent、OutOfControlEvent、OutOfSpecEvent、EquipmentAlarmEvent |
| 测量与控制 | MeasurementResult、ControlLimit、MeasurementParameter、SPCRule |
| 规则与计划 | OCAPTriggerRule、OCAPPlan、OCAPAction |
| Case 与执行 | OCAPCase、ActionExecution |
| 处置与证据 | DispositionDecision、EvidenceArtifact、RootCause |
| 责任与升级 | OCAPRole、OCAPActor、EscalationAction |

交互规则：

1. 默认只展开一级分组。
2. 搜索支持中文名、英文类名、业务别名。
3. 选中类后，中间刷新概念透镜。
4. 类树只显示结构，不把属性、规则、实例全部塞进树里。
5. 树节点旁可以显示小数字，例如实例样例数、属性数，但不要显示过多状态。

### 6.5 中间概念透镜

概念透镜是本体模型页的核心。每次只解释一个概念。

以 `OutOfControlEvent` 为例，建议结构：

```text
标题区
  中文名：失控事件
  英文名：OutOfControlEvent
  类型：Class
  所属分组：异常事件
  父类路径：OCAPEntity > AbnormalEvent > OutOfControlEvent

业务定义
  表示检测到超出控制限、违反 SPC 规则或满足 OCAP 触发条件的异常事件。

数据字段
  hasEventCode
  hasSeverity
  hasDetectedAt
  hasEventStatus

对象关系
  eventBasedOnMeasurement -> MeasurementResult
  measurementComparedWithLimit -> ControlLimit
  eventViolatesRule -> OCAPTriggerRule
  eventTriggersPlan -> OCAPPlan

约束
  必须有事件编码
  必须有关联测量或异常来源
  可以关联一个或多个触发规则

样例实例
  OOC001
  OOC002
```

### 6.6 数据字段展示

数据字段表不应该像数据库字段表一样冗长。每行只放关键列：

| 字段 | 类型 | 必填 | 基数 | 示例 | 说明 |
|---|---|---|---|---|---|
| hasEventCode | string | 是 | 1 | OOC001 | 异常事件编码 |
| hasSeverity | enum | 是 | 1 | CRITICAL | 严重度 |
| hasMeasuredValue | decimal | 否 | 0..1 | 108.7 | 测量值 |
| hasDetectedAt | datetime | 是 | 1 | 2026-06-04 09:30 | 检出时间 |

点击字段后，右侧显示技术细节：

```text
datatype property id
domain
range
cardinality
SHACL path
allowed values
```

### 6.7 对象关系展示

对象关系是本体模型页最重要的部分之一，但也不能画成大网。

建议用“关系句子”展示：

```text
异常事件 基于 测量结果
异常事件 比较 控制限
异常事件 违反 触发规则
触发规则 由 OCAP 计划处理
OCAP Case 执行 OCAP 计划
OCAP 计划 要求 动作
处置决策 由 证据支持
角色 分配给 责任人
```

表格列：

| 关系 | 方向 | 目标类 | 基数 | inverse | 是否参与推理 |
|---|---|---|---|---|---|
| eventBasedOnMeasurement | 当前类 -> MeasurementResult | MeasurementResult | 0..1 | measurementSupportsEvent | 是 |
| eventViolatesRule | 当前类 -> OCAPTriggerRule | OCAPTriggerRule | 0..n | ruleViolatedByEvent | 是 |
| eventTriggersPlan | 当前类 -> OCAPPlan | OCAPPlan | 0..n | planTriggeredByEvent | 推理结果 |

如果某个关系由 property chain 推出，要显示“推理结果”标签，但不要在本体模型页展开完整推理过程。完整解释跳到规则推理页。

### 6.8 约束展示

约束区展示 SHACL/OWL 质量信息，不展示大段 Turtle。

建议显示：

```text
完整性
  hasEventCode 必填
  hasSeverity 必填

关系约束
  eventViolatesRule 的目标必须是 OCAPTriggerRule
  caseHasDisposition 的目标必须是 DispositionDecision

基数
  OCAPCase 至少关联一个触发事件
  ActionExecution 必须实现一个 OCAPAction

枚举
  severity: LOW / MEDIUM / HIGH / CRITICAL
  actionStatus: REQUIRED / IN_PROGRESS / COMPLETED / WAIVED / OVERDUE
```

状态用轻量徽标：

```text
pass
warning
missing
```

不要把质量报告做成很大的日志页。

### 6.9 样例实例展示

本体模型页可以展示 ABox 样例，但只作为“这个类有哪些实例”的辅助。

例如：

| 实例 | 类型 | 关键状态 | 查看 |
|---|---|---|---|
| OutOfControlEventOOC001 | OutOfControlEvent | CRITICAL | 跳到图谱 |
| OutOfControlEventOOC002 | OutOfControlEvent | HIGH | 跳到图谱 |
| EquipmentAlarmEventALM001 | EquipmentAlarmEvent | CRITICAL | 跳到图谱 |

点击“跳到图谱”时，知识图谱以该实例作为锚点打开，而不是打开全量图。

### 6.10 模型检查器

右侧模型检查器建议分 4 块：

```text
质量状态
  OWL parse pass
  SHACL parse pass
  class hierarchy acyclic pass
  property endpoints pass

被哪些规则使用
  eventTriggersPlan property chain
  caseExecutesPlan property chain

样例实例
  最多 3 个

技术细节
  IRI
  RDF/OWL 片段
  SHACL 片段
  SPARQL 示例
```

技术细节默认折叠，避免页面变成工程日志。

## 7. 规则推理模块设计

### 7.1 为什么必须单独有规则推理

用户指出得对：“问题中心”更多是规则推理的体现，而不是本体模型的主结构。

例如：

```text
为什么 OOC001 触发 CMP thickness OCAP？
```

本体模型只定义这些对象和关系：

```text
OutOfControlEvent
MeasurementResult
ControlLimit
OCAPTriggerRule
OCAPPlan
eventViolatesRule
ruleHandledByPlan
eventTriggersPlan
```

真正回答“为什么触发”的，是规则：

```text
如果事件违反了某条触发规则
并且该触发规则由某个 OCAP Plan 处理
那么可以推出：事件触发该 OCAP Plan
```

所以规则推理页负责“怎么推出”，本体模型页负责“有哪些语义材料可以被推出”。

### 7.2 规则类型

规则推理模块至少包含 3 类规则：

| 类型 | 示例 | 技术来源 |
|---|---|---|
| 本体公理推理 | property chain 推出 eventTriggersPlan | OWL |
| 业务条件规则 | measuredValue > UCL 推出 OutOfControlEvent | Rule engine / SPARQL / Java service |
| 处置推荐规则 | 动作完成且证据通过，建议 release | Rule engine / 决策表 |

不要把所有规则都强行写进 OWL。OWL 适合稳定语义推理，阈值、流程状态、动作推荐更适合规则引擎或决策表。

### 7.3 规则页框架

推荐布局：

```text
顶部：规则总览
  已启用规则数
  本体公理数
  业务规则数
  最近物化时间

左侧：规则目录
  触发规则
  行动规则
  处置规则
  升级规则
  Qtime / PiRun 扩展候选

中间：规则详情
  输入事实
  判断条件
  输出事实
  解释模板

右侧：样例验证
  命中 Case
  显式事实
  推理事实
  来源属性或代码
```

### 7.4 规则卡片字段

每条规则应该有稳定结构：

| 字段 | 含义 |
|---|---|
| ruleId | 稳定规则 ID |
| label | 中文名称 |
| group | trigger / action / disposition / escalation |
| type | owl-chain / threshold / decision-table / service-rule |
| status | enabled / draft / disabled |
| inputFacts | 需要哪些事实 |
| condition | 判断条件 |
| outputFacts | 推出的事实 |
| explanation | 给业务用户看的解释模板 |
| source | 来源，本体 YAML、规则配置、服务代码 |
| sampleCases | 可验证的样例 |

### 7.5 规则详情展示方式

不要把规则展示成代码块为主。建议用“输入 -> 条件 -> 输出”的三段式。

示例 1：事件触发计划

```text
规则：事件触发 OCAP Plan

输入事实：
  Event eventViolatesRule TriggerRule
  TriggerRule ruleHandledByPlan OCAPPlan

判断条件：
  两条关系同时存在

输出事实：
  Event eventTriggersPlan OCAPPlan

解释：
  该事件违反了触发规则，且该规则由指定 OCAP Plan 处理，因此事件触发该 OCAP Plan。
```

示例 2：Case 执行计划

```text
规则：Case 执行触发计划

输入事实：
  Case caseTriggeredByEvent Event
  Event eventTriggersPlan OCAPPlan

输出事实：
  Case caseExecutesPlan OCAPPlan
```

示例 3：Case 需要动作

```text
规则：Case 继承计划要求动作

输入事实：
  Case caseExecutesPlan OCAPPlan
  OCAPPlan planRequiresAction OCAPAction

输出事实：
  Case caseRequiresAction OCAPAction
```

示例 4：测量值超 UCL

```text
规则：测量值超过上控制限

输入事实：
  MeasurementResult.hasMeasuredValue
  ControlLimit.hasUpperControlLimit

判断条件：
  measuredValue > upperControlLimit

输出事实：
  Event classified as OutOfControlEvent
  Event eventViolatesRule OCAPTriggerRule
```

示例 4 是业务条件规则，不是单纯本体类层级。

### 7.6 与 competency questions 的关系

Competency questions 不应该成为本体模型页的主导航，而应该成为规则和模型的验收入口：

| CQ | 在本体模型中的作用 | 在规则推理中的作用 | 在知识图谱中的作用 |
|---|---|---|---|
| 为什么触发 OCAP | 检查类和属性是否存在 | 检查触发规则是否可推导 | 展示触发链 |
| 必须执行哪些动作 | 检查 Plan、Action、Execution | 检查 caseRequiresAction 推理 | 展示行动链 |
| 为什么可以 release | 检查 Evidence、Disposition | 检查处置规则 | 展示证据链 |
| 为什么升级 | 检查 Role、Actor、Escalation | 检查升级规则 | 展示责任链 |

## 8. 知识图谱模块设计

### 8.1 模块目标

知识图谱页回答：

```text
当前这个事件或 Case 发生了什么？
它关联哪些对象？
哪些是原始事实？
哪些是推理事实？
哪些证据支持这个结论？
下一步动作或处置是什么？
```

知识图谱页不回答：

```text
整个本体有哪些类？
全厂所有实体如何互联？
完整 RDF 图有多少节点？
流程图图片长什么样？
```

### 8.2 图谱入口

图谱必须以锚点进入：

```text
事件 ID：OOC001
Case ID：OCAP001
Lot ID
Wafer ID
Equipment ID
Plan ID
```

默认锚点建议是最近或样例 Case，例如 `OCAP001`。没有锚点时不要渲染全量图，显示搜索框和最近 Case 列表。

### 8.3 页面框架

推荐布局：

```text
顶部：锚点搜索 + 分段切换

左侧：链路摘要
  当前 Case
  分段列表
  关键状态

中间：局部图谱画布
  仅展示当前分段的必要节点和边

右侧：节点详情和推理解释
  当前选中节点
  显式事实
  推理事实
  证据
  来源规则

底部：事实层切换
  全部
  仅显式事实
  仅推理事实
```

### 8.4 分段设计

知识图谱至少提供 4 个分段：

```text
触发链
行动链
处置证据链
升级责任链
```

可选增加：

```text
本体切片
```

但本体切片也只能显示当前实例涉及的类和属性，不显示完整本体图。

### 8.5 触发链

触发链回答：

```text
为什么这个异常事件触发了某个 OCAP Plan？
```

默认节点：

```text
AbnormalEvent / OutOfControlEvent
MeasurementResult
ControlLimit
OCAPTriggerRule
OCAPPlan
```

默认边：

```text
eventBasedOnMeasurement
measurementComparedWithLimit
eventViolatesRule
ruleHandledByPlan
eventTriggersPlan
```

展示方式：

```text
OOC001
  -> 基于测量结果 MR001
  -> 测量值超过 UCL
  -> 违反 CMP 膜厚触发规则
  -> 触发 CMP Thickness OCAP Plan
```

`eventTriggersPlan` 如果是 property chain 推出，必须用虚线或推理标签标识。

右侧解释：

```text
推理来源：
eventViolatesRule + ruleHandledByPlan => eventTriggersPlan
```

### 8.6 行动链

行动链回答：

```text
这个 Case 必须做什么？实际做到了什么状态？
```

默认节点：

```text
OCAPCase
OCAPPlan
OCAPAction
ActionExecution
Lot
Equipment
OCAPActor
```

默认边：

```text
caseExecutesPlan
planRequiresAction
caseRequiresAction
caseHasActionExecution
executionImplementsAction
actionAppliesToLot
actionAppliesToEquipment
executionPerformedBy
```

展示时必须区分：

| 类型 | 含义 | 视觉 |
|---|---|---|
| RequiredAction | 计划要求动作 | 蓝色或中性节点 |
| ActionExecution | 实际执行记录 | 根据状态上色 |
| COMPLETED | 已完成 | 绿色状态点 |
| IN_PROGRESS | 进行中 | 蓝色状态点 |
| OVERDUE | 超时 | 红色状态点 |
| WAIVED | 豁免 | 灰色状态点 |

超过 5 个动作时，图上聚合为：

```text
Required Actions (5)
Executions (5)
```

点击后再展开，不默认铺满画布。

### 8.7 处置证据链

处置证据链回答：

```text
为什么这个 Case 可以 release、rework、hold 或 scrap？
```

默认节点：

```text
OCAPCase
DispositionDecision
EvidenceArtifact
MeasurementResult
Lot
ReleaseAction / ReworkAction / ScrapAction
```

默认边：

```text
caseHasDisposition
decisionSupportedByEvidence
caseHasEvidence
evidenceDerivedFromMeasurement
decisionAppliesToLot
```

展示重点不是“节点多”，而是“证据是否足够”。

右侧可以展示：

| 证据 | 来源 | 支持结论 | 状态 |
|---|---|---|---|
| 复测结果 | MeasurementResultMR001Remeasure | 支持 release | pass |
| SPC chart | ChartEvidence | 支持趋势恢复 | pass |
| 工程确认 | EngineerConfirmation | 支持关闭 Case | pass |

如果缺少证据，显示：

```text
当前处置缺少复测证据，release 结论不可解释。
```

### 8.8 升级责任链

升级责任链回答：

```text
这个 Case 为什么升级？升级给谁？
```

默认节点：

```text
OCAPCase
AbnormalEvent / EquipmentAlarmEvent
EscalationAction
OCAPRole
OCAPActor
Equipment
```

默认边：

```text
caseTriggeredByEvent
caseRequiresAction
caseEscalatedTo
roleAssignedToActor
actorHasRole
```

展示方式：

```text
OCAP003
  -> 由 CRITICAL 设备报警触发
  -> 命中升级规则
  -> 升级给 Equipment Manager
  -> 当前责任人 Zhang Wei
```

升级规则本身仍然在规则推理页维护，图谱页只展示命中结果和解释。

### 8.9 图谱节点和边的限制

必须设置默认限制：

```text
默认节点数：8 到 12
默认边数：12 到 18
默认深度：2
默认只展示当前分段关系
```

超过限制时：

```text
3 个证据 -> 聚合成 Evidence Group
5 个动作 -> 聚合成 Action Group
多个责任人 -> 聚合成 Actor Group
多个测量结果 -> 聚合成 Measurement Group
```

用户可以点击聚合节点展开，但每次只展开一组，避免画布失控。

### 8.10 显式事实和推理事实

图谱必须区分事实类型：

| 类型 | 来源 | 视觉 |
|---|---|---|
| 显式事实 | ABox、CSV、数据库、TTL 中直接存在 | 实线 |
| 推理事实 | OWL property chain、规则引擎物化结果 | 虚线 |
| 规则来源 | 推理规则或 property chain | 边标签或右侧解释 |
| 证据来源 | Measurement、Chart、History、Report | 右侧证据表 |

示例：

```text
OOC001 --eventViolatesRule--> CMPThicknessRule       显式事实
CMPThicknessRule --ruleHandledByPlan--> CMPPlan      显式事实
OOC001 --eventTriggersPlan--> CMPPlan                推理事实
```

右侧解释：

```text
eventTriggersPlan 由以下 property chain 推出：
eventViolatesRule -> ruleHandledByPlan
```

### 8.11 禁止硬编码图片

图谱页不能硬编码 Excel 里的流程图图片，也不能在 React 组件里写死一组节点数组当作业务图谱。

允许：

```text
节点来自 /api/ontology/instances
边来自 /api/ontology/instances 或 /api/graphs/business
类定义来自 /api/ontology/schema
质量状态来自 /api/ontology/quality
分段配置来自 workbench YAML 或后端 graph scope API
节点样式由 class/type/status 映射
边样式由 predicate/factType 映射
```

不允许：

```text
使用静态 PNG 作为知识图谱
把 Excel 流程图截图放进页面当图谱
在组件里硬编码 OOC001 的全部节点和坐标
默认展示全量实例图
把流程步骤当成本体关系画出来
```

## 9. 流程图的正确位置

流程图有价值，但位置要正确。

Excel 中的 `OCAP flow` 可以帮助前端理解操作顺序：

```text
生成 OCAP Flow
选择重测 wafer
选择量测 tool
判断是否加测
等待结果
选择 reason code、action、disposition
release / remeasure / rework / split / SRC
```

这些可以影响：

```text
Case 处理页面的步骤条
动作执行面板
处置表单
工程师工作流
```

但不应该影响：

```text
本体类层级
规则推理主结构
知识图谱节点来源
```

如果以后要展示流程，也应该从流程配置或状态机生成：

```text
ProcessDefinition
  steps
  transitions
  guards
  actions
```

而不是把 Excel 图片嵌进产品。

## 10. 前端视觉设计原则

### 10.1 整体风格

这是晶圆厂工程工作台，不是营销官网。视觉应该是：

```text
安静
克制
信息密度适中
边界清晰
可扫描
适合反复使用
```

不建议：

```text
大面积 hero
装饰性渐变背景
大卡片堆叠
整屏炫酷网络图
复杂插画
静态流程图截图
```

### 10.2 页面密度

建议使用三栏结构：

```text
左：导航和列表
中：主内容
右：上下文详情
```

这样比“满屏卡片”更适合本体和图谱场景。

卡片只用于：

```text
重复项
状态摘要
节点详情
证据条目
规则条目
```

不要把页面 section 都做成浮动卡片，也不要卡片套卡片。

### 10.3 颜色和状态

颜色只表达语义，不做装饰。

建议：

| 语义 | 颜色倾向 |
|---|---|
| 本体定义 | 中性灰、蓝灰 |
| 显式事实 | 稳定蓝 |
| 推理事实 | 紫或靛色虚线，但面积要小 |
| pass / completed | 绿色 |
| warning / in progress | 琥珀色 |
| error / overdue | 红色 |
| waived / disabled | 灰色 |

避免整个平台变成单一蓝紫渐变主题。OCAP 是工程系统，颜色要服务状态判断。

### 10.4 字体和标签

界面文案要短：

```text
本体模型
规则推理
知识图谱
触发链
行动链
处置链
升级链
显式事实
推理事实
证据
约束
```

不要在页面里写长篇说明。长说明应该在 tooltip、右侧解释、文档里。

### 10.5 图谱画布

图谱画布要求：

1. 稳定布局，不因 hover 或标签变化导致节点跳动。
2. 节点大小有限制，长名称换行或 tooltip。
3. 边标签默认只显示核心谓词，长谓词折叠。
4. 高亮当前链路，弱化非当前分段节点。
5. 点击节点时右侧刷新详情，不弹出大块遮挡层。
6. 支持“展开一跳”和“收起分组”，但不支持一键展开全部。

如果使用 `@xyflow/react`，建议把它用于实例图谱画布；本体模型页仍以树和详情为主，不需要强行用 React Flow 画本体图。

## 11. 数据和接口设计建议

### 11.1 本体模型接口

本体模型页需要的数据：

```text
GET /api/ontology/schema
GET /api/ontology/quality
GET /api/ontology/instances?classId=...
```

前端需要的数据结构：

```text
OntologySchema
  classes
  objectProperties
  datatypeProperties
  enumerations
  competencyQuestions

OntologyQuality
  summary
  validationChecks

OntologyInstancePreview
  id
  label
  classId
  keyProperties
```

### 11.2 规则推理接口

建议补充规则视图接口：

```text
GET /api/reasoning/rules
GET /api/reasoning/rules/{ruleId}
GET /api/reasoning/rules/{ruleId}/samples
GET /api/reasoning/materialized-facts?caseId=...
```

规则对象建议：

```yaml
id: RuleEventTriggersPlan
label: 事件触发 OCAP Plan
group: trigger
type: owl-property-chain
status: enabled
inputFacts:
  - Event eventViolatesRule TriggerRule
  - TriggerRule ruleHandledByPlan OCAPPlan
condition: both input facts exist
outputFacts:
  - Event eventTriggersPlan OCAPPlan
explanation: 事件违反触发规则，且该规则由计划处理，因此事件触发计划。
source:
  file: ontology/domain/ocap-mvp-v1.yaml
  propertyChain: eventViolatesRule -> ruleHandledByPlan
```

### 11.3 知识图谱接口

图谱页不要自己筛全量数据。后端应该返回已经按 scope 裁剪的子图。

建议接口：

```text
GET /api/graphs/ocap?anchorType=case&anchorId=OCAP001&scope=trigger
GET /api/graphs/ocap?anchorType=case&anchorId=OCAP001&scope=action
GET /api/graphs/ocap?anchorType=case&anchorId=OCAP001&scope=disposition
GET /api/graphs/ocap?anchorType=case&anchorId=OCAP001&scope=escalation
```

返回结构：

```yaml
anchor:
  id: OCAPCaseOCAP001
  label: OCAP001
  type: OCAPCase
scope:
  id: trigger
  label: 触发链
nodes:
  - id: OutOfControlEventOOC001
    label: CMP 膜厚异常
    classId: OutOfControlEvent
    status: CRITICAL
    group: event
edges:
  - id: e1
    source: OutOfControlEventOOC001
    target: OCAPTriggerRuleCMPFilmThicknessHigh
    predicate: eventViolatesRule
    factType: explicit
  - id: e2
    source: OutOfControlEventOOC001
    target: OCAPPlanCMPThicknessHigh
    predicate: eventTriggersPlan
    factType: inferred
    ruleId: RuleEventTriggersPlan
explanations:
  - edgeId: e2
    ruleId: RuleEventTriggersPlan
    text: eventViolatesRule + ruleHandledByPlan => eventTriggersPlan
groups:
  - id: EvidenceGroup
    count: 3
    expandable: true
```

### 11.4 分段配置

分段不建议硬编码在组件里。可以放到 workbench YAML：

```yaml
graphScopes:
  - id: trigger
    label: 触发链
    anchorClasses:
      - OCAPCase
      - AbnormalEvent
    includePredicates:
      - caseTriggeredByEvent
      - eventBasedOnMeasurement
      - measurementComparedWithLimit
      - eventViolatesRule
      - ruleHandledByPlan
      - eventTriggersPlan
    defaultDepth: 2
    maxNodes: 12
    inferredPredicates:
      - eventTriggersPlan
```

前端只读取配置并渲染，不维护业务关系白名单。

## 12. 三个核心页面的详细蓝图

### 12.1 本体模型页

```text
Header
  晶圆厂 MES OCAP 本体
  version: ocap-ontology-mvp-v1
  pass
  38 classes
  34 object properties
  29 datatype properties

Left Panel
  Search
  Tabs: 类 / 关系 / 字段 / 字典
  Grouped tree

Center
  Concept Lens
    定义
    父类路径
    数据字段
    对象关系
    约束

Right Panel
  Quality
  Used by Rules
  Sample Instances
  Technical Details
```

用户打开后应该能在 30 秒内理解：

```text
这是 OCAP 本体
它覆盖异常、计划、Case、动作、处置、证据、责任
它通过质量检查
它不是数据源配置页面
```

### 12.2 规则推理页

```text
Header
  OCAP 规则推理
  enabled rules
  materialized facts
  last run

Left Panel
  Trigger
  Action
  Disposition
  Escalation
  Future: Qtime / PiRun

Center
  Rule Detail
    IF input facts
    AND conditions
    THEN output facts
    Explanation template

Right Panel
  Sample Case
  Explicit Facts
  Inferred Facts
  Related Ontology Terms
```

用户打开后应该能明确：

```text
哪些结论是规则推出的
规则需要哪些输入事实
规则输出什么新事实
这个规则和哪些本体属性有关
```

### 12.3 知识图谱页

```text
Header
  Search Case/Event/Lot/Equipment
  Scope Switch: 触发链 / 行动链 / 处置链 / 升级链

Left Panel
  Current Anchor
  Chain Summary
  Node Groups

Canvas
  Scoped graph
  Explicit edge: solid
  Inferred edge: dashed
  Aggregated nodes

Right Panel
  Selected node/edge detail
  Evidence
  Rule explanation
  Source facts

Bottom
  Fact filter: 全部 / 显式 / 推理
```

用户打开后应该能明确：

```text
当前 Case 为什么触发
需要做什么动作
处置结论由哪些证据支持
是否发生升级
哪些关系是原始事实，哪些是推理事实
```

## 13. 不应该做的事情

### 13.1 不要把流程图当本体模型

错误做法：

```text
把 If need remeasurement? 建成类
把 Select measurement tool 建成类
把 Wait Result 建成类
```

正确做法：

```text
RemeasurementAction 是动作类型
MeasurementTool 是本体对象
Wait Result 是流程状态或前端步骤
If need remeasurement 是规则条件
```

### 13.2 不要把规则条件混进类层级

错误做法：

```text
class 判断是否SPCRule
class IfNeedDRB
class IfHTHCDPlusMinus1nm
```

正确做法：

```text
RuleCheckSpcViolation
RuleNeedDRB
RuleHTHCDThreshold
```

这些出现在规则推理页，而不是本体模型页类树。

### 13.3 不要把动作组合建成大量类

错误做法：

```text
ReleaseCancelJobinAutoSRCRework
ReleaseJoboutHoldLotIssueSRC
```

正确做法：

```text
ActionPlan
  requiresAction Release
  requiresAction CancelJobin
  requiresAction IssueSRC
  requiresAction Rework
```

### 13.4 不要展示全量复杂图谱

错误做法：

```text
页面加载后直接展示所有类、所有实例、所有关系
```

正确做法：

```text
选择 Case
选择分段
展示 8 到 12 个必要节点
允许按需展开
```

### 13.5 不要硬编码展示图片

错误做法：

```text
把 Excel 流程图截图放进知识图谱页
用静态 PNG 展示 OCAP 链路
在 React 组件里写死节点坐标和图片
```

正确做法：

```text
图谱来自 API
布局由图谱组件计算
分段来自配置
图片最多作为原始需求附件，不作为产品图谱资产
```

## 14. 后续落地优先级

### P0：先收束信息架构

1. 主导航保留本体模型、规则推理、知识图谱。
2. 数据源、Mapping、导出、日志从主视觉降级。
3. 本体模型页只讲模型定义。
4. 规则推理页只讲推导机制。
5. 知识图谱页只讲实例链路。

### P1：重构本体模型页

1. 顶部模型状态条。
2. 左侧概念浏览器。
3. 中间概念透镜。
4. 右侧质量和规则引用。
5. 技术细节折叠。

### P2：补足规则推理页

1. 展示 property chain。
2. 展示 IF/THEN 业务规则。
3. 展示输入事实和输出事实。
4. 展示样例 Case 命中结果。
5. 支持跳转到知识图谱。

### P3：重构知识图谱为分段式

1. 锚点搜索。
2. 分段切换。
3. 后端返回 scope 子图。
4. 显式/推理事实区分。
5. 聚合节点和按需展开。

### P4：接入 Excel 场景中的扩展域

1. Qtime 先作为规则扩展候选。
2. PiRun 先作为流程和证据扩展候选。
3. Non-OCAP inline 先作为动作和证据字典来源。
4. 不急于并入当前 OCAP 主本体。

## 15. 验收标准

### 本体模型页验收

用户能在一个页面中看到：

```text
OCAP 本体范围
核心类分组
类的定义
数据属性
对象属性
约束
样例实例
质量状态
```

用户不会看到：

```text
全量 RDF dump
流程图截图
平台配置对象
过多数据源和 Mapping 信息
某个 Case 的完整推理过程
```

### 规则推理页验收

用户能看到：

```text
规则输入事实
判断条件
输出事实
解释模板
样例命中
关联本体属性
```

用户能明确区分：

```text
显式事实
推理事实
OWL property chain
业务 IF/THEN 规则
```

### 知识图谱页验收

用户能看到：

```text
某个 Case 的触发链
某个 Case 的行动链
某个 Case 的处置证据链
某个 Case 的升级责任链
```

并且：

```text
默认不展示全量图
节点数量可控
边类型清晰
推理来源可解释
没有硬编码图片
```

## 16. 最终产品定义

建议产品定义为：

```text
面向晶圆厂 OCAP 场景的本体驱动知识图谱平台。
它用本体模型定义异常处理领域语言，
用规则推理把事实转化为可解释结论，
用分段知识图谱展示单个 Case 的触发、行动、处置和升级证据链。
```

最核心的设计原则：

```text
本体模型讲结构。
规则推理讲推导。
知识图谱讲实例证据。
流程图只讲操作顺序。
```

只要这个边界守住，前端就会自然变得简洁：页面少，内容准，图谱不乱，用户能直接理解平台价值。
