# 企业本体平台项目统一报告

更新日期：2026-05-20  
项目目录：`semantic-search-mvp`  
报告范围：整合并取代 `docs` 目录下原有合同接入手册、平台评估、控制台改造进展文档；同时对当前代码、配置、脚本、前端工程、后端服务和现有合同数据进行核验。

## 1. 总体结论

本项目已经不只是“企业本体论语义检索 MVP”，更准确的定位是：

```text
企业对象语义平台原型 v0.6
```

它已经形成了几条可运行的局部链路，但还没有形成一条真正统一的企业对象平台主线。

从“功能清单”看，项目已经具备数据源、对象建模、发布、图谱、问答、合同接入和控制台；但从“平台生命周期”看，当前更像是三条原型链路共享了同一个 RDF 命名空间和同一个控制台外壳：

```text
通用对象平台链路：
Workspace / DataSource
-> 对象模型
-> 发布 OWL/RDF
-> RDF4J
-> 图谱 / 问答

合同文档接入链路：
合同 PDF / TXT
-> 抽取 JSON
-> 合同关系确认
-> 合同事实草稿 / 待发布
-> 发布中心
-> run-local contract-instances.ttl
-> 当前 RDF4J 运行图谱

CIM 演示业务链路：
cim_demo_mock
-> Contract / PaymentMilestone / Invoice / ServiceTicket
-> 发布图谱
-> 固定问答模板
```

近期新增的合同接入能力，让平台从“采购供应链对象图谱”扩展到了“合同文本 -> 本体对象 -> 文件关系 -> 当前有效约束 -> 查询/监控”的合同知识层：

```text
合同 PDF / TXT 上传
-> PDFBox 或 UTF-8 文本提取
-> 规则 Schema 抽取
-> LLM 智能解析
-> 人工修正草稿
-> 候选文件关系确认/驳回
-> ContractBundle / ContractDocument / ContractDocumentRelation / EffectiveContractTerm
-> 合同事实草稿 / 待发布
-> 发布中心生成 run-local contract-instances.ttl
-> 当前 RDF4J 运行图谱
```

当前已经基本跑通“主合同 + 补充协议”的局部闭环：系统能够识别同一合同组、生成 `amends` 文件关系，确认后进入待发布事实，并在发布中心生成本次 run 的合同 RDF，用补充协议覆盖当前有效金额、交付日期和质保月数。

但更重要的问题是：这些能力还没有被统一的对象主数据、统一本体契约、统一发布生命周期和统一应用上下文串起来。短板不仅集中在条款级对象化、验收/付款/SLA 履约事实联动、合同组关系图、当前有效条款 API、多业务域运行隔离和平台状态数据库化，也集中在“同一业务事实由哪条链路负责、用哪个对象表达、发布到哪个图谱、由哪个页面消费”尚未收束。

## 整体连贯性诊断

### 诊断结论

用户直觉是准确的：当前平台不是“完全连成一体后还有细节没完善”，而是“多个有价值的功能片段已经能跑，但平台主线还没有统一”。

更直接地说：

```text
现在的问题不是没有功能，
而是功能之间缺少同一套对象契约、生命周期契约和上下文契约。
```

当前各模块之间的关系更接近：

```text
前端把它们放在同一个控制台里
后端把它们放在同一个 Spring Boot 服务里
RDF4J 把它们加载到同一个仓库里
但业务语义上还没有真正对齐成一个平台
```

因此，不能继续只按“页面缺什么、接口缺什么”推进。下一步必须先确定平台主干，否则会越做越像一组功能演示，而不是一个企业本体平台。

### 当前实际存在的三条链路

#### 第一条：通用对象平台链路

代码和配置主线：

```text
config/platform_workspaces.json
config/platform_data_sources.json
config/platform_publish_runs.json
console/src/state/usePlatform.ts
service/src/main/java/com/keyang/ontology/service/WorkspaceService.java
service/src/main/java/com/keyang/ontology/service/PublishService.java
```

这条链路的目标是：

```text
业务域 Workspace
-> 数据源 DataSource
-> 对象模型 Object Model
-> 发布运行 Publish Run
-> OWL/RDF
-> 运行图谱
```

当前相对连贯的部分：

```text
控制台能够选择 workspace。
workspace 能关联 data source。
对象模型能编辑字段和关系。
发布中心能基于 workspace 生成 ontology_mapping.yaml、ontology.ttl、business-instances.ttl。
图谱页能读取 workspace 对象关系形成业务对象网络。
```

但这条链路的问题是：

```text
对象模型在前端主要是字符串表达，例如 property:column:type、relation=column->Target。
它还不是稳定的模型元数据。

发布服务会生成新的映射，但不会自然继承合同文档接入中的 document_objects。
因此自定义 workspace 发布后，合同抽取链路使用的一些类可能不在当前 workspace 的本体定义里。

治理、仪表盘、规则页面仍有一部分逻辑依赖默认采购映射或旧统计口径。
这会导致当前 active workspace 是 CIM 合同业务域时，部分指标仍像是在解释采购供应链 Demo。
```

#### 第二条：合同文档接入链路

代码和数据主线：

```text
data/contracts/contract_catalog.json
data/contracts/extractions/*.json
data/contracts/business_context.json
config/contract_extraction_schema.yaml
service/src/main/java/com/keyang/ontology/service/ContractIntakeService.java
service/src/main/java/com/keyang/ontology/service/LlmContractExtractionService.java
output/contract-instances.ttl
output/publish/{workspaceId}/{runId}/contract-instances.ttl
console/src/views/ContractIntakeView.tsx
console/src/views/WorkbenchView.tsx
```

这条链路的目标是：

```text
合同文件
-> 文本提取
-> Schema / LLM 抽取
-> 人工确认
-> 合同组
-> 文件关系
-> 当前有效条款
-> 合同事实草稿
-> 发布中心生成合同 RDF 实例
```

当前相对连贯的部分：

```text
主合同和补充协议能够被抽取。
同一合同组可以通过 bundleId 聚合。
补充协议可以形成 amends 关系。
确认后可以生成 ContractBundle、ContractDocument、ContractDocumentRelation、EffectiveContractTerm。
发布中心可以把已确认合同事实写入本次 run 的 contract-instances.ttl，并加载到 RDF4J 当前运行图谱。
```

但这条链路的问题是：

```text
它使用 data/contracts 下的 JSON 作为事实来源，而不是平台对象模型或平台数据源。

合同对象不是通过 ObjectModelView 完整管理，而是由合同接入服务生成事实草稿后参与发布。

合同接入生成的类和属性不一定存在于当前 active workspace 发布出的 ontology.ttl 中。

售后协议 relation 可以是 Confirmed，但对应 extraction 如果仍是 Draft，就不会进入发布 RDF。
这说明“文件确认、关系确认、发布确认”的状态机仍需要继续细化。
```

#### 第三条：CIM 演示业务知识链路

代码和数据主线：

```text
config/platform_workspaces.json
config/platform_data_sources.json
output/publish/cim_contract_business_knowledge/...
service/src/main/java/com/keyang/ontology/service/AskService.java
scripts/init_cim_demo_mock.py
```

这条链路的目标是：

```text
cim_demo_mock MySQL 数据
-> Customer / Project / Contract / ContractLine / PaymentMilestone / Invoice / ServiceTicket
-> 发布图谱
-> CIM 项目问答
```

当前相对连贯的部分：

```text
activeWorkspaceId 是 cim_contract_business_knowledge。
数据源指向 cim_demo_mock。
发布结果中有 Customer、Project、Contract、PaymentMilestone、Invoice、ServiceTicket 等对象。
AskService 中有面向 CIM 项目的固定问答模板。
```

但这条链路的问题是：

```text
它描述的是同一个业务合同场景，却没有和合同文档接入链路做实体对齐。

发布图谱里有 bm:Contract_CON_MAIN。
合同接入图谱里有 bm:ProcurementContract_CGHT20230135 和 bm:ContractBundle_CB_CGHT20230135。
它们看起来都指向合同号 CGHT20230135，但 RDF 中没有 owl:sameAs、主数据映射或统一 ID。

问答模板主要查询 CIM MySQL 发布出的 Contract / PaymentMilestone / Invoice / ServiceTicket，
而不是查询合同抽取链路生成的 ContractBundle / ProcurementContract / EffectiveContractTerm。
```

### 最核心的不连贯点

#### 1. 存在两个事实来源

当前平台有两套事实来源：

```text
业务对象事实来源：
MySQL -> workspace -> publish -> business-instances.ttl

合同文档事实来源：
PDF/TXT -> extraction JSON -> contract-instances.ttl
```

这两套来源都合理，但现在没有一个明确的“主数据归并层”。

缺少的问题是：

```text
同一个合同号如何对应同一个 canonical Contract？
同一个付款节点来自 MySQL 和来自 PDF 时，谁是事实、谁是证据、谁是修订？
合同文本条款和履约事实之间如何绑定？
合同组、项目、客户、订单、发票、工单之间的主键如何统一？
```

#### 2. 存在两套合同模型

当前发布业务模型中有：

```text
Contract
ContractLine
DeliveryMilestone
AcceptanceRecord
PaymentMilestone
Invoice
ServiceTicket
```

合同接入模型中有：

```text
ContractBundle
ContractDocument
ContractDocumentRelation
EffectiveContractTerm
ProcurementContract
ContractLine
DeliveryMilestone
PaymentMilestone
ServiceLevelCommitment
```

它们不是简单的“一个粗模型、一个细模型”，而是存在重复和交叉。

最典型的问题是：

```text
Contract vs ProcurementContract：
一个来自 CIM 业务库发布，一个来自 PDF 合同抽取。
同一合同号下没有统一实体。

PaymentMilestone vs PaymentMilestone：
名字相同，但字段和关系不同。
```

#### 3. 同名类存在不兼容形状

在 CIM 发布图谱中，`PaymentMilestone` 更像履约和回款跟踪对象：

```text
hasPaymentId
hasSequenceNo
hasPlannedAmount
hasPaymentStatus
hasContract -> Contract
hasMismatchNote
```

在合同抽取图谱中，`PaymentMilestone` 更像合同条款中的付款约定：

```text
hasMilestoneId
hasSequence
hasPercentage
hasBasisAmountTaxIncluded
hasAmountTaxIncluded
hasPaymentMethod
belongsToContract -> ProcurementContract
```

这会造成一个严重后果：

```text
RDF 层看到的都是 bm:PaymentMilestone，
但上层应用不知道它到底是“合同约定付款节点”还是“业务履约付款节点”。
```

如果不拆分或统一，后续问答、规则、图谱展示都会出现似是而非的结果。

建议二选一：

```text
方案 A：拆分语义
ContractPaymentTerm：合同条款中的付款约定
PaymentMilestone：业务履约中的付款节点

方案 B：保留 PaymentMilestone，但定义统一超集 schema
所有来源都必须映射到统一字段，并用 source/provenance 标识来自合同文本还是业务系统。
```

从平台长期演进看，方案 A 更清晰。

#### 4. 图谱加载已经收束到发布版本，但仍不是完整语义融合

当前 `SemanticGraphService` 已经改为优先加载 active publish run manifest 中声明的图谱文件，包括本次发布的业务 RDF、合同 RDF 和 ontology 文件。`output/contract-instances.ttl` 不再作为正式运行图谱的全局自动混入来源。

这解决的是“版本边界”问题：发布了哪个 run，语义查询就只看到这个 run 的图谱内容。

但从图谱语义看，当前仍然是把同一个 run 内的业务 RDF、合同 RDF 和规则 RDF 加载到同一个 RDF4J repository 里。它是运行层的物理合并，还不等于已经完成 canonical entity resolution 和完整语义融合。

这带来的好处是：

```text
SPARQL 能一次查到同一个发布版本内的业务图谱和合同图谱。
控制台看起来像有统一知识图谱。
```

但真实问题是：

```text
只是把 triples 放进了同一个仓库，
并不代表实体已经对齐、类已经统一、生命周期已经统一、权限和版本已经统一。
```

当前缺少：

```text
canonical ID 规则
entity resolution
source provenance
named graph / workspace graph 隔离
跨来源冲突处理
合同文本事实与业务履约事实的优先级规则
```

#### 5. 前端导航是一体的，但业务上下文不是一体的

控制台导航包括：

```text
ask
workbench
datasource
model
graph
rules
contracts
publish
```

它给人的感觉是一个平台，但每个页面实际消费的上下文不完全相同：

```text
DataSource / Model / Publish：
围绕 workspace 和 data source。

Contracts / Workbench：
围绕 data/contracts extraction JSON。

Ask：
围绕 RDF4J 当前仓库和 AskService 固定模板。

Rules：
主要展示 workspace.ruleBlueprints，而不是统一风险发现闭环。

Graph：
优先使用 workspace 对象关系，必要时 fallback 到默认 ontology config。
```

所以用户在页面之间切换时，会感受到“它们像是在说同一个业务，但每页的事实来源和概念焦点都不一样”。

#### 6. 规则风险还不是闭环

当前 `RuleRiskView` 更像规则蓝图展示页，不是真正的风险发现和处置中心。

平台应该形成：

```text
规则定义
-> 规则执行
-> 风险发现
-> 证据链
-> 人工复核
-> 处置状态
-> 重新发布或回写业务系统
```

但当前更接近：

```text
workspace 里展示 ruleBlueprints
历史采购 Demo 里有 RuleFinding
合同接入里有 ContractRiskFinding / ContractReviewWarning
它们尚未进入同一个风险中心
```

这也是“平台感不完整”的来源之一。

#### 7. Dashboard 和 Governance 仍有旧 Demo 口径

当前部分后端服务仍会读取默认 `config/ontology_mapping.yaml` 或使用采购供应链对象口径。

如果 active workspace 是 `cim_contract_business_knowledge`，但 Dashboard 或 Governance 仍在解释：

```text
PurchaseOrder
Supplier
Delivery
QCReport
RuleFinding
```

用户就会看到“当前业务域是合同 CIM，但指标像采购供应链”的错位。

### 连贯性评分

| 链路 | 当前评分 | 判断 |
| --- | ---: | --- |
| 数据源 -> workspace -> 发布 | 7/10 | 主线基本成立，但模型元数据仍偏轻量 |
| workspace -> 图谱展示 | 6/10 | 能展示，但部分 fallback 仍可能回到默认采购映射 |
| 合同上传 -> 合同 RDF | 6/10 | 局部闭环可用，但没有进入平台发布生命周期 |
| 合同文档 -> CIM 业务事实 | 2/10 | 同一合同号没有实体归并，合同条款和业务履约事实未打通 |
| 问答 -> 统一本体 | 4/10 | 能回答演示问题，但依赖固定模板和混合图谱，不是稳定语义层 |
| 规则风险 -> 处置闭环 | 2/10 | 规则、风险、合同复核还没有合并成一个治理闭环 |
| Dashboard / Governance -> 当前业务域 | 3/10 | 仍有默认采购 Demo 口径残留 |
| 平台整体一致性 | 4/10 | 有平台雏形，但还没有形成统一对象生命周期 |

### 平台应该收束成的一条主线

#### 术语校正：这里的 Workspace 不是前端功能，而是运行边界

当前报告和代码里大量使用 `workspace`，但从产品逻辑看，平台前端并不一定需要暴露一个叫“工作区”的功能。这里真正要表达的是：

```text
业务域 / 模型草稿 / 发布图谱版本 / 当前运行图谱
```

也就是说，`workspaceId` 在工程里可以继续作为内部上下文 ID，但产品叙事上应理解为：

```text
某一套业务对象模型、数据源映射、合同事实、规则配置和发布版本的边界。
```

如果不想在产品上讲 workspace，可以统一改叫：

```text
业务域
模型版本
发布版本
运行图谱版本
```

因此，本报告后文提到 workspace 时，不应理解为“平台必须有一个工作区菜单”，而应理解为“这批模型和图谱事实属于同一个发布上下文”。

#### 面向当前产品的主线定义

建议把平台主线重新定义为：

```text
接入数据源
-> 数据源识别：表、字段、主键、外键、样例、字段画像
-> 初始化对象候选：对象类型候选、字段映射候选、关系候选
-> 对象模型 / 本体模型草稿：规则识别 + LLM 识别 + 人工编辑
-> 应用到本体模型草稿：对象、字段、关系、规则、映射均为 draft
-> 发布中心发布
-> 按已发布模型从数据源提取 Foundry 对象事实
-> 执行规则和实体归并
-> 导出 RDF：结构图谱、实例图谱、合同图谱、风险图谱、血缘图谱
-> 加载 RDF4J 当前运行图谱
-> 业务关系图谱 / 语义问答 / 规则查询 / 治理视图
```

这条主线里最关键的分界是：

```text
数据源识别阶段只产生候选和草稿。
发布中心才真正产生 Foundry 对象事实和正式 RDF 运行图谱。
```

也就是说，数据源接入后可以做：

```text
连库
探表
读取字段
取样例
识别主键 / 外键
生成对象候选
生成关系候选
```

但不应该在这一阶段就生成正式 Foundry 对象事实。因为还没有经过人工确认的对象模型、字段映射、关系映射和规则配置。

正式 Foundry 提取应该发生在：

```text
发布中心发布时
```

发布时系统才知道：

```text
哪些表要抽取
哪些字段映射成对象属性
哪些字段或外键映射成对象关系
哪些规则要执行
哪些本体类和 RDF 属性要生成
哪些事实可以进入当前运行图谱
```

#### 合同接入在主线中的位置

合同接入不应该是一条独立旁路，而应该被视为另一种数据源适配器，只是它的源不是 MySQL 表，而是文档：

```text
合同上传
-> 文本提取
-> 规则抽取 + LLM 智能解析
-> 合同对象候选：ContractDocument / ContractBundle / PaymentTerm / DeliveryTerm / WarrantyTerm / ServiceLevelTerm
-> 关系候选：主合同、补充协议、售后协议、变更关系、条款覆盖关系
-> 人工确认
-> 合同事实草稿 / 待发布事实
-> 发布中心统一发布
-> 进入当前发布图谱版本
```

因此，合同解析完成后，不应该直接同步到正式运行图谱。正确状态应该是：

```text
已上传
-> 已解析
-> 待复核
-> 已确认
-> 待发布
-> 已发布
```

可以允许一个例外：

```text
合同解析后进入“草稿预览图谱”，用于人工检查合同关系。
```

但草稿预览图谱不能等同于正式语义查询使用的运行图谱。正式运行图谱只能由发布中心更新。

如果合同上传解析后直接写入 RDF4J，会造成版本错乱：

```text
业务数据是发布版本 A
合同事实却是刚刚上传的新解析结果
语义查询看到的是两个不同时间点的世界
```

这会导致无法回答：

```text
某条合同事实属于哪次发布？
回滚发布版本时合同事实是否回滚？
规则命中是基于哪个业务数据版本和哪个合同文本版本？
语义问答引用的证据是否来自同一次发布？
```

#### 业务关系图谱的本质

业务关系图谱不是单纯的前端展示，也不是一个可以脱离模型随便画边的页面。它的本质是：

```text
已发布对象模型定义的类型关系
+ 已发布数据源提取出的实例覆盖
+ 当前 RDF 运行图谱相对对象模型的诊断
```

需要明确区分两层图谱：

```text
模型关系图：
对象类型之间如何关联。
例如 Contract -> Project -> Customer
例如 PaymentMilestone -> Contract
例如 Invoice -> PaymentMilestone
```

```text
实例关系图：
具体业务对象之间如何关联。
例如 CGHT20230135 -> PRJ_CIM_2023 -> 合肥视涯
例如 PAY_003 -> INV-CIM-202502-001
例如 补充协议 -> 修订主合同交付日期
```

合同解析出的文件、条款、变更识别、复核/校验、规则命中和风险发现属于合同分析或治理层。它们可以形成自己的实例图、证据链和治理闭环，但不应被业务关系图谱画布自动提升为主模型对象。只有经过对象模型草稿确认并发布的稳定业务对象，才进入主模型关系图。

前端可以承担两个角色：

```text
展示：展示当前运行图谱中已经发布的对象和关系。
编辑：编辑对象模型草稿、关系映射草稿、人工确认的关系断言草稿。
```

但这两个角色不能放在同一个页面里混做。当前平台应采用下面的产品边界：

```text
对象模型页：编辑对象、字段、关系、映射和规则草稿。
合同接入页：确认合同抽取事实、合同文件关系和条款事实草稿。
发布中心：把已确认草稿固化为 Foundry 快照和正式 RDF 运行图谱。
业务关系图谱页：只读取当前 active run，展示 model / schema / runtime 是否对齐。
```

也就是说，业务关系图谱不再承担“第二个对象模型编辑器”的职责。它应该回答的是：

```text
当前发布版本里有哪些对象类？
哪些对象类来自模型、来自本体声明、来自运行实例？
哪些关系在模型中定义了但还没有实例？
哪些运行关系已经出现但没有纳入对象模型？
合同抽取出来的类和关系是否已经被统一业务模型接住？
```

前端如果需要编辑关系，编辑结果也不应直接写入正式 RDF4J。它应该先写入对象模型草稿或合同事实草稿，然后通过发布中心进入正式运行图谱。

本轮已将业务关系图谱按这个边界收束：

```text
后端新增 /api/graphs/business
-> 汇总 workspace 对象模型
-> 汇总 ontology schema
-> 查询当前 RDF4J 运行图谱的类实例数和关系实例数
-> 输出 nodes / edges / diagnostics
```

前端 `BusinessGraphView` 不再硬编码 classPriority、classLabels、classYHints，也不再从合同接入草稿手工拼上下文实例图。页面改为“业务关系体检”：展示对象类、运行关系、模型关系、诊断问题、关系明细和 model/schema/runtime 来源。

#### 本轮已落地的生命周期收束

本轮代码已先把最容易造成版本错乱的边界收住：

```text
合同确认 / 合同关系确认
-> 标记为待发布事实
-> /api/contracts/sync 只生成准备快照，不刷新正式图谱
-> 发布中心生成 run-local contract-instances.ttl
-> RDF4J 只加载本次 run 的 ontology.owl、business-instances.ttl、contract-instances.ttl
-> 合同抽取记录回写为已发布，并记录 publishedRunId
```

因此，`output/contract-instances.ttl` 现在只作为兼容性的准备快照存在，不再作为正式运行图谱的全局自动混入来源。正式语义查询看到的合同事实，来自当前激活发布 run 下的 `contract-instances.ttl`。

发布中心已经从技术流水线展示收束为发布决策页：

```text
顶部：发布结论 + 摘要
中部：本次发布的价值
底部：发布日志与技术回执
```

其中 Foundry 当前采用的是“按 run 全量快照重建 + active 指针切换”，不是在同一组 collection 上做增量 upsert。也就是说，每次发布会生成本次 run 的对象集合、原始快照集合、质量集合和规则发现集合，当前业务域只指向最新发布 run 的这些集合。

发布中心默认不再平铺 Mongo collection、RDF 产物、合同文件明细等工程信息，而是先回答：

```text
能不能发布？
发布后让哪些业务能力生效？
当前运行版本是什么？
最近发布是否成功？
```

技术细节只保留在折叠的发布回执中，用于排查和审计。

#### 语义查询的正确职责划分

语义查询应该同时使用 RDF 图谱和 Foundry 提取层，但两者职责不同：

```text
RDF 图谱负责理解业务结构：
对象类型是什么
对象之间怎么关联
合同和业务事实如何连起来
规则命中了哪些对象
当前运行图谱里有哪些可推理路径
```

```text
Foundry 提取层负责提供证据：
原始字段值
源表 / 源文档
抽取置信度
血缘
质量问题
人工修正记录
```

因此，问答链路应是：

```text
用户问题
-> 根据本体模型和当前运行图谱生成查询计划
-> RDF4J 查询对象关系、语义路径、规则命中
-> 回查 Foundry 层获取原始证据和血缘
-> 综合回答，并说明依据
```

不建议让 LLM 直接绕过图谱去查原始表，也不建议只查 RDF 而不给出来源证据。正确方式是：

```text
RDF 决定“查什么关系”
Foundry 提供“凭什么这样回答”
```

#### 当前项目最适合收束成的对象骨架

当前项目最适合收束成下面这条对象骨架：

```text
Customer
-> Project
-> ContractBundle
-> ContractDocument
-> Contract
-> ContractLine
-> DeliveryMilestone
-> AcceptanceFact
-> PaymentTerm
-> PaymentMilestone
-> Invoice
-> ServiceAgreement / SLA
-> WorkOrderEvent
```

这里需要明确区分：

```text
PaymentTerm：
合同文本里约定的付款条件。

PaymentMilestone：
业务履约过程中产生或跟踪的付款节点。

Invoice / PaymentEvidence：
财务侧履约证据。

AcceptanceFact：
验收侧履约证据。
```

### 必须优先做的收束决策

#### 决策 1：确定合同主实体

当前有三种“合同中心”：

```text
ContractBundle
Contract
ProcurementContract
```

建议收束为：

```text
ContractBundle：一组合同文件和变更文件的聚合根。
Contract：业务合同主实体，使用 contractNo 作为业务键。
ContractDocument：具体文件。
ProcurementContract：如果没有强行业必要，建议并入 Contract 或作为 Contract 的 subtype。
```

也就是说：

```text
ContractBundle 管文件组。
Contract 管业务合同。
ContractDocument 管证据文件。
```

#### 决策 2：确定统一 ID 规则

必须给出稳定规则：

```text
Contract：
contractNo -> bm:Contract_{normalizedContractNo}

ContractBundle：
bundleId -> bm:ContractBundle_{bundleId}

ContractDocument：
documentId -> bm:ContractDocument_{documentId}

PaymentTerm：
contractNo + sequence -> bm:PaymentTerm_{contractNo}_{sequence}

PaymentMilestone：
业务系统 payment_id -> bm:PaymentMilestone_{paymentId}
```

并显式建立：

```text
ContractBundle --hasBusinessContract--> Contract
ContractDocument --evidences--> Contract
PaymentTerm --definesExpectedPaymentFor--> PaymentMilestone
Invoice --settles--> PaymentMilestone
AcceptanceFact --triggers--> PaymentTerm
```

#### 决策 3：合同接入必须进入发布生命周期

原先的问题模式是：

```text
合同确认
-> 直接写 output/contract-instances.ttl
-> RDF4J reload
```

这个模式应当废止，原因是它绕过了发布中心，会让运行图谱被“发布外的新事实”污染。

当前已经按下面的方向收束：

```text
合同上传
-> 文本提取
-> LLM / 规则解析
-> 人工复核确认
-> 写入合同事实草稿
-> 标记为待发布
-> 发布中心统一发布
-> 生成本次发布版本的 contract-instances.ttl
-> RDF4J 加载本次发布版本 manifest 中声明的合同 RDF
```

这里要坚持一个原则：

```text
发布中心是唯一能改变正式运行图谱的入口。
```

合同解析完成后可以进入草稿预览，但不能自动进入正式语义查询图谱。只有发布中心发布之后，合同事实才成为当前运行图谱的一部分。

短期可以不做完整数据库，但至少要在文件结构上表达生命周期：

```text
data/business-domains/{domainId}/drafts/contracts/*.json
output/publish/{domainId}/{runId}/contract-instances.ttl
```

而不是全局固定：

```text
output/contract-instances.ttl
```

如果工程上仍保留 `workspaceId` 字段，它应被视为内部业务域 ID，而不是前端必须展示的工作区功能。

#### 决策 4：同名不同义的类必须拆分或统一

优先处理：

```text
PaymentMilestone
ContractLine
DeliveryMilestone
```

建议第一步先拆：

```text
ContractLine：合同文本中的行项目。
DeliveryMilestone：合同约定的交付节点。
PaymentTerm：合同约定的付款条款。

BusinessDeliveryMilestone / DeliveryFact：业务履约事实。
PaymentMilestone：业务回款节点。
```

这样问答才可以稳定回答：

```text
合同约定什么时候付款？
实际是否达到付款触发条件？
发票是否开具？
回款是否完成？
差异来自合同、验收、发票还是业务系统？
```

### 下一步不应该继续散做页面

短期最容易误入的方向是：

```text
继续加合同组详情页
继续加更多问答模板
继续加更多图谱节点
继续加更多抽取字段
```

这些都可以做，但如果不先统一主线，会导致更多重复对象和更多页面错位。

建议接下来按下面顺序推进。

#### P0：建立统一合同对象契约

产出物：

```text
docs/enterprise_ontology_platform_report.md 中固定 canonical contract model。
config/ontology_mapping.yaml 或 workspace mapping 中加入统一合同对象。
明确 ContractBundle / Contract / ContractDocument / PaymentTerm / PaymentMilestone 的边界。
```

验收：

```text
同一个合同号 CGHT20230135 只对应一个 canonical Contract。
PDF 抽取合同、CIM 业务合同、问答模板都指向它。
```

#### P0：建立实体归并关系

产出物：

```text
entity_resolution.json 或等效服务。
Contract_CON_MAIN -> Contract_CGHT20230135
ProcurementContract_CGHT20230135 -> Contract_CGHT20230135
ContractBundle_CB_CGHT20230135 -> Contract_CGHT20230135
```

验收：

```text
SPARQL 查询合同号 CGHT20230135 时，可以同时拿到：
合同文件
补充协议
业务合同
付款条款
付款履约节点
发票
服务工单
```

#### P0：把合同 RDF 纳入 workspace publish run

产出物：

```text
output/publish/{workspaceId}/{runId}/contract-instances.ttl
```

而不是全局唯一：

```text
output/contract-instances.ttl
```

验收：

```text
切换 workspace 不会把无关合同实例混进当前图谱。
Ask / Graph / Rules 都读取同一个 active run。
```

#### P1：把 Rules 改为统一风险中心

风险来源包括：

```text
RuleFinding
ContractRiskFinding
ContractReviewWarning
ContractVerificationCheck
LLM extraction confidence warning
业务履约偏差
```

验收：

```text
风险页不再只是 ruleBlueprints。
它要展示发现、证据、来源、影响对象、状态、处置动作。
```

#### P1：让 AskService 面向 canonical model

问答应该从：

```text
固定模板 + 当前混合仓库
```

收束为：

```text
当前 workspace
-> 当前 active run schema
-> canonical object model
-> contract/business provenance
-> SPARQL
```

验收：

```text
同一个问题不因为数据来自 PDF 或 MySQL 而得到两套割裂答案。
```

## 完整平台整合方案

### 整合目标

完整平台不是“把所有功能放进同一个导航菜单”，而是让所有能力围绕同一条平台主线运行：

```text
同一个业务域
同一套对象模型
同一个实体主数据
同一个发布版本
同一套图谱上下文
同一套问答、规则、治理和审计视图
```

整合后的平台应该回答三个核心问题：

```text
这个业务事实从哪里来？
它归属于哪个 canonical object？
它在哪个 workspace 的哪个 publish run 中生效？
```

如果任何页面、接口或图谱实例回答不了这三个问题，就说明它还没有真正纳入平台。

### 平台总体形态

建议把平台拆成四层，但由 `Workspace` 串起来：

```text
1. Control Plane：平台控制层
   Workspace、数据源、模型、发布、版本、权限、审计。

2. Ingestion Plane：接入层
   MySQL / API / CSV / 合同文档 / 未来其他非结构化文档。

3. Semantic Plane：语义层
   Canonical Object Model、实体归并、RDF/OWL、Named Graph、Provenance、RuleFinding。

4. Application Plane：应用层
   工作台、对象图谱、合同档案、问答、规则风险、治理仪表盘。
```

一条完整请求链应该是：

```text
用户选择 Workspace
-> 平台加载 active publish run
-> 页面只读取这个 workspace/run 下的对象、图谱、风险和问答上下文
-> 所有新增事实先进入 draft facts
-> 经确认、归并、校验后进入 publish run
-> 发布后的图谱成为查询和治理唯一事实面
```

### 核心原则

#### 原则 1：Workspace 是平台边界

现在 `Workspace` 主要服务于结构化数据源和发布。整合后，它必须成为所有能力的边界：

```text
数据源属于 workspace
合同文件属于 workspace
对象模型属于 workspace
抽取草稿属于 workspace
实体归并属于 workspace
发布版本属于 workspace
问答、规则、图谱、治理都必须带 workspace 上下文
```

因此，合同接入接口不应该长期保持全局形态：

```text
/api/contracts/extractions
/api/contracts/sync
```

目标形态应逐步改为：

```text
/api/workspaces/{workspaceId}/sources/contracts/uploads
/api/workspaces/{workspaceId}/draft-facts
/api/workspaces/{workspaceId}/entity-resolution/candidates
/api/workspaces/{workspaceId}/publish
/api/workspaces/{workspaceId}/graphs/current
```

短期不一定要马上改 URL，但服务内部必须按 `workspaceId` 存储和过滤。

#### 原则 2：合同接入是 Source Adapter，不是第二个平台

合同接入原先像独立子系统：

```text
PDF
-> extraction JSON
-> contract-instances.ttl
-> RDF4J reload
```

整合后应改为：

```text
PDF / TXT
-> Contract Document Adapter
-> Draft Object Facts
-> Review / Confirm
-> Entity Resolution
-> Publish Run
-> Workspace Graph
```

也就是说，合同抽取结果不能直接变成运行图谱的全局事实，而应该先进入平台草稿层。

合同接入的职责是“产生候选事实和证据”，不是“绕过平台模型直接写最终 RDF”。

#### 原则 3：区分合同约定与业务履约事实

完整平台必须把“文本约定”和“业务事实”分开：

```text
合同文本产生的是 Term / Obligation / Clause / Evidence。
业务系统产生的是 Fact / Event / Status / Transaction。
```

例如付款相关对象应该拆成：

```text
PaymentTerm：
合同中约定的付款条件、比例、触发条件、金额依据。

PaymentMilestone：
业务系统中跟踪的付款节点、计划金额、状态、逾期、回款进展。

Invoice：
财务开票事实。

PaymentEvidence：
回款凭证或收款事实。

AcceptanceFact：
验收事实，可能触发付款条件。
```

这样平台才能回答：

```text
合同约定是什么？
实际履约到了哪一步？
偏差在哪里？
证据来自哪份合同、哪张发票、哪次验收或哪个系统？
```

#### 原则 4：所有图谱事实必须带来源和版本

每个 published fact 至少要能追溯：

```text
workspaceId
publishRunId
sourceId
sourceType
sourceRecordId / documentId
extractionId / ingestionRunId
confidence
reviewStatus
validFrom / validTo
generatedAt
```

这决定了平台是否可治理。没有 provenance 的图谱只能做演示，不能做企业平台。

#### 原则 5：问答、规则、图谱只读 active run

整合后应用层不能各自找数据：

```text
AskService 不直接猜默认模板。
RuleRiskView 不只读 ruleBlueprints。
Dashboard 不再读旧采购固定口径。
GraphView 不再 fallback 到无关默认映射。
ContractView 不再只拼 extraction JSON。
```

它们都应该读：

```text
activeWorkspace
activePublishRun
canonicalObjectModel
publishedGraph
publishedFindings
publishedProvenance
```

### 推荐目标对象模型

当前业务最适合先收束为“项目合同履约知识平台”。建议先把 canonical model 定成下面这组对象。

#### 主数据对象

```text
Customer
Project
Supplier
Contract
ContractBundle
ContractDocument
```

边界：

```text
Customer：客户主数据。
Project：项目主数据，连接客户、合同、交付、工单。
Supplier：供应商或乙方主体。
Contract：业务合同主实体，用 contractNo 作为业务键。
ContractBundle：合同文件组，聚合主合同、补充协议、技术协议、售后协议、验收单等文件。
ContractDocument：单份文件证据。
```

建议关系：

```text
Customer --hasProject--> Project
Project --hasContract--> Contract
ContractBundle --hasBusinessContract--> Contract
ContractBundle --hasDocument--> ContractDocument
ContractDocument --evidences--> Contract
ContractDocument --amends/accepts/extendsServiceOf/definesTechnicalScopeOf--> ContractDocument
```

#### 合同约定对象

```text
ContractClause
ContractLine
PaymentTerm
DeliveryTerm
WarrantyTerm
ServiceLevelTerm
ContractObligation
ClauseChange
EffectiveContractTerm
```

边界：

```text
ContractClause：合同条款原文或结构化条款。
ContractLine：合同标的、模块、服务项或采购明细。
PaymentTerm：合同付款约定。
DeliveryTerm：合同交付约定。
WarrantyTerm：质保约定。
ServiceLevelTerm：SLA 约定。
ContractObligation：由条款派生出的责任。
ClauseChange：补充协议或变更协议对条款的修改。
EffectiveContractTerm：当前有效条款视图。
```

建议关系：

```text
ContractClause --belongsToDocument--> ContractDocument
ContractLine --belongsToContract--> Contract
PaymentTerm --belongsToContract--> Contract
PaymentTerm --definedByClause--> ContractClause
DeliveryTerm --definedByClause--> ContractClause
ServiceLevelTerm --definedByClause--> ContractClause
ClauseChange --modifies--> ContractClause
ClauseChange --produces--> EffectiveContractTerm
EffectiveContractTerm --appliesTo--> Contract
```

#### 业务履约事实对象

```text
DeliveryMilestone
AcceptanceFact
PaymentMilestone
Invoice
PaymentEvidence
ServiceTicket
WorkOrderEvent
ModuleRunSnapshot
```

边界：

```text
DeliveryMilestone：业务系统中的交付节点状态。
AcceptanceFact：验收事实。
PaymentMilestone：业务回款节点状态。
Invoice：开票事实。
PaymentEvidence：收款凭证或回款事实。
ServiceTicket：售后工单。
WorkOrderEvent：工单处理事件。
ModuleRunSnapshot：模块上线、运行、健康状态。
```

建议关系：

```text
DeliveryMilestone --fulfills--> DeliveryTerm
AcceptanceFact --accepts--> ContractLine
AcceptanceFact --triggers--> PaymentTerm
PaymentMilestone --implements--> PaymentTerm
Invoice --bills--> PaymentMilestone
PaymentEvidence --settles--> Invoice
ServiceTicket --evaluates--> ServiceLevelTerm
WorkOrderEvent --belongsTo--> ServiceTicket
ModuleRunSnapshot --observes--> ContractLine
```

#### 风险与治理对象

```text
RiskFinding
RuleFinding
ContractReviewWarning
ContractVerificationCheck
ResolutionAction
AuditEvent
```

建议长期统一为：

```text
Finding
```

并用属性区分来源：

```text
findingType = rule | contract_review | extraction_confidence | delivery_delay | payment_mismatch | sla_breach
source = rule_engine | contract_intake | ask_validation | business_monitor
severity = low | medium | high | critical
status = open | acknowledged | resolved | false_positive
```

这样规则风险页才能成为真正的治理中心，而不是多个风险列表。

### 统一生命周期设计

完整平台需要一个明确状态机。

#### Source / 数据源识别层

```text
Registered
-> Tested
-> Profiled
-> Mapped
-> Active
-> Disabled
```

结构化数据源和合同文档源都应该走这个生命周期。

这个阶段的输出是候选，不是正式事实：

```text
结构化数据源：
表候选
字段候选
主键 / 外键候选
对象类型候选
字段映射候选
对象关系候选

合同文档源：
文本抽取结果
合同类型候选
合同字段候选
条款候选
文件关系候选
风险候选
```

也就是说，数据源识别阶段不应直接生成正式 Foundry 对象事实，更不应直接更新 RDF4J 运行图谱。

#### Draft Fact 层

所有新事实先进入草稿：

```text
Extracted
-> Parsed
-> NeedsReview
-> Confirmed
-> Rejected
-> Resolved
```

适用范围：

```text
MySQL 表字段映射出来的对象候选
PDF 合同抽取出来的条款候选
LLM 识别出来的关系候选
规则引擎产生的风险候选
实体归并产生的匹配候选
```

这里的 `Confirmed` 只表示“可以参与下一次发布”，不表示“已经进入正式运行图谱”。

因此合同接入的状态应拆开：

```text
解析确认：这份合同抽取结果可信。
发布确认：这份合同事实已经进入某个发布版本。
```

两者不能混为一个状态。

#### Entity Resolution 层

```text
Unmatched
-> CandidateMatched
-> AutoMatched
-> ManuallyMatched
-> Split
-> Merged
```

核心输出不是 RDF，而是 mapping：

```text
sourceObjectKey -> canonicalObjectKey
```

例如：

```text
Contract_CON_MAIN -> Contract_CGHT20230135
ProcurementContract_CGHT20230135 -> Contract_CGHT20230135
ContractBundle_CB_CGHT20230135 -> Contract_CGHT20230135
```

#### Publish 层

```text
Draft
-> Validating
-> Previewed
-> Published
-> Active
-> Superseded
-> RolledBack
```

发布层是真正生成运行事实的地方。

发布时需要同时读取：

```text
已确认的对象模型 / 本体模型草稿
已确认的数据源字段映射
已确认的对象关系映射
已确认的合同事实草稿
已确认的实体归并映射
已启用的规则模型
```

然后执行：

```text
从结构化数据源提取 Foundry 对象事实
从合同事实草稿生成合同对象事实
执行规则，生成风险发现
应用实体归并，生成 canonical object key
导出 RDF 文件
写入发布 manifest
激活当前运行图谱
```

发布产物建议固定为：

```text
output/publish/{workspaceId}/{runId}/ontology_mapping.yaml
output/publish/{workspaceId}/{runId}/ontology.ttl
output/publish/{workspaceId}/{runId}/business-instances.ttl
output/publish/{workspaceId}/{runId}/contract-instances.ttl
output/publish/{workspaceId}/{runId}/provenance.ttl
output/publish/{workspaceId}/{runId}/findings.ttl
output/publish/{workspaceId}/{runId}/entity-resolution.json
output/publish/{workspaceId}/{runId}/publish-manifest.json
```

其中 `publish-manifest.json` 应该成为运行时唯一入口：

```json
{
  "workspaceId": "cim_contract_business_knowledge",
  "runId": "RUN-...",
  "schemaGraph": "ontology.ttl",
  "instanceGraphs": [
    "business-instances.ttl",
    "contract-instances.ttl"
  ],
  "provenanceGraph": "provenance.ttl",
  "findingGraph": "findings.ttl",
  "entityResolution": "entity-resolution.json"
}
```

### 数据存储整合方案

短期仍可用 JSON 文件，但目录结构要从“全局文件”改成“workspace 文件”。

#### 当前结构

```text
config/platform_workspaces.json
config/platform_data_sources.json
config/platform_publish_runs.json
data/contracts/
output/contract-instances.ttl  # 兼容准备快照
output/publish/{workspaceId}/{runId}/...
```

#### 建议短期结构

```text
data/workspaces/{workspaceId}/
  workspace.json
  sources/
    data_sources.json
    document_sources.json
  drafts/
    object_facts/*.json
    contract_extractions/*.json
    relation_candidates/*.json
    entity_resolution_candidates/*.json
  confirmed/
    object_facts/*.json
    contract_facts/*.json
    review_decisions/*.json
  publish_runs/
    {runId}/manifest.json
```

`config/` 只保留平台级默认配置：

```text
config/default_ontology_templates.yaml
config/default_extraction_schema.yaml
config/model_setting.json
```

#### 建议中期结构

迁移到数据库：

```text
workspace
source
source_run
object_model
object_fact_draft
entity_resolution
publish_run
graph_manifest
finding
audit_event
```

RDF 文件仍可作为发布产物，而不是唯一状态源。

### 服务层整合方案

建议把后端服务重构为以下职责。

#### WorkspaceService

职责：

```text
业务域管理
active workspace
workspace 配置读写
workspace 生命周期
```

保留，但所有服务都要显式依赖 workspace 上下文。

#### SourceService

合并或统筹：

```text
PlatformDataSourceService
Contract document source metadata
未来 CSV/API source
```

职责：

```text
注册数据源
测试连接
采样/profile
记录 source run
统一 sourceId/sourceType
```

#### IngestionService

新增抽象层。

职责：

```text
运行 source adapter
产生 draft facts
产生 provenance
产生 review candidates
```

Adapter：

```text
MysqlAdapter
ContractDocumentAdapter
ApiAdapter
CsvAdapter
```

`ContractIntakeService` 应逐步下沉为 `ContractDocumentAdapter`。

#### ObjectModelService

职责：

```text
管理 canonical object model
管理字段、关系、枚举、约束
提供 model validation
提供 mapping validation
```

当前 `WorkspaceService` 直接保存 `modelObjects`，可以短期保留；中期应抽出单独服务。

#### EntityResolutionService

新增服务。

职责：

```text
根据规则和候选评分识别同一实体
维护 source object -> canonical object 映射
处理人工 merge/split
输出 entity-resolution.json
```

第一批规则：

```text
Contract：contractNo 精确匹配
Project：projectCode 或 projectName + customer 匹配
Customer：统一社会信用代码优先，否则名称归一化
PaymentTerm：contractNo + sequence + triggerCondition 相似度
ContractDocument：documentId 精确匹配
```

#### PublishService

职责从“结构化数据发布”升级为“workspace 发布编排”：

```text
读取 canonical model
读取 confirmed facts
读取 entity resolution
生成 schema graph
生成 canonical instance graph
生成 provenance graph
生成 findings graph
生成 manifest
激活 run
```

合同 RDF 不再由 `ContractIntakeService.syncConfirmed()` 直接写到全局 `output/contract-instances.ttl`，而是由 `PublishService` 在发布时生成 workspace/run 内产物。

#### SemanticGraphService

职责从“加载 ontology + instances + 全局合同实例”改为“加载 manifest”：

```text
reload(manifest)
-> ontology.ttl
-> business-instances.ttl
-> contract-instances.ttl
-> provenance.ttl
-> findings.ttl
```

并在 RDF4J 中使用 contexts / named graphs：

```text
urn:workspace:{workspaceId}:schema:{runId}
urn:workspace:{workspaceId}:instances:{runId}
urn:workspace:{workspaceId}:provenance:{runId}
urn:workspace:{workspaceId}:findings:{runId}
```

#### AskService

职责从“固定模板 + LLM 生成 SPARQL”升级为：

```text
读取 active workspace
读取 active schema summary
读取 canonical object model
读取 query policy
生成受控 SPARQL
返回答案 + 使用的对象/证据/来源
```

问题必须带上下文：

```json
{
  "workspaceId": "cim_contract_business_knowledge",
  "scope": {
    "contractNo": "CGHT20230135",
    "projectId": "PRJ_CIM_2023"
  },
  "question": "哪些付款节点还没有完成回款？"
}
```

#### GovernanceService

职责从“默认映射图 + RuleFinding”升级为：

```text
读取 active publish manifest
读取 findings graph
读取 provenance graph
提供影响分析
提供风险处置
提供发布审计
```

### 前端整合方案

整合后的控制台不应按“技术模块”堆菜单，而应按平台工作流组织。

#### 建议一级导航

```text
工作台
数据接入
对象模型
实体归并
发布中心
知识图谱
语义问答
风险治理
系统审计
```

#### 工作台

定位：

```text
业务域总览 + 当前 active run 状态 + 待处理任务。
```

应展示：

```text
当前 workspace
当前 active publish run
对象数量
数据源数量
待确认抽取
待归并实体
待处理风险
最近发布
图谱健康
```

#### 数据接入

统一结构化和非结构化接入：

```text
MySQL 数据源
合同文档源
未来 API / CSV / Excel
```

合同上传不应是孤立页面，而是数据接入的一种任务：

```text
Source Type = Contract Documents
Upload Batch
Extraction Run
Review Queue
Confirmed Facts
```

#### 对象模型

定位：

```text
维护 canonical object model。
```

必须显示：

```text
对象类型
字段
关系
来源映射
term/fact 分类
是否参与发布
是否需要人工确认
是否可作为实体归并键
```

#### 实体归并

新增页面。

核心能力：

```text
查看候选匹配
确认同一实体
拆分错误合并
查看 source object -> canonical object 映射
解释为什么匹配
```

第一批重点：

```text
Contract_CON_MAIN
ProcurementContract_CGHT20230135
ContractBundle_CB_CGHT20230135
```

#### 发布中心

发布中心需要从“生成文件”升级为“发布检查清单”：

```text
模型校验
映射校验
草稿事实校验
实体归并校验
风险阻断校验
图谱预览
发布 manifest
激活 / 回滚
```

发布前必须给出：

```text
会发布哪些 sources？
会新增/修改多少 canonical objects？
有哪些未归并实体？
有哪些高风险 findings？
哪些合同文件仍是 Draft？
```

#### 业务关系图谱

从“对象关系图编辑器”收束为“当前发布版本的关系体检页”：

```text
按 workspace/run 过滤
按对象类型过滤
按 source 过滤
按合同号/项目过滤
显示 provenance
显示 model / schema / runtime 来源
显示模型定义但无实例的关系
显示运行出现但模型未接住的关系
```

需要编辑对象和关系时，回到对象模型页修改 draft；需要修正合同事实时，回到合同接入页修改 draft；需要让修改进入正式图谱时，必须经过发布中心。

#### 语义问答

问答页必须显示：

```text
当前 workspace
当前 active run
使用的对象模型版本
生成的 SPARQL
引用证据
结果来自合同文本还是业务系统
```

对于合同类问题，推荐默认带上下文：

```text
合同号
项目
客户
时间范围
```

#### 风险治理

统一展示：

```text
规则命中
合同复核提醒
抽取低置信度
实体归并冲突
合同条款和履约事实偏差
SLA 风险
付款逾期风险
```

每条风险必须有：

```text
影响对象
证据
来源
严重等级
状态
负责人
处置记录
关联发布版本
```

### 当前代码的最短整合路径

不建议一开始大重构。最短路径是用 4 个小步把旁路先接到主干。

#### 第一步：让合同实例进入 workspace/run 目录

当前：

```text
output/contract-instances.ttl
```

改为发布时生成：

```text
output/publish/{workspaceId}/{runId}/contract-instances.ttl
```

短期可以保留全局文件兼容旧接口，但运行图谱加载必须优先读取 active run 下的合同实例。

涉及：

```text
ContractIntakeService
PublishService
SemanticGraphService
platform_publish_runs.json
```

验收：

```text
切换 workspace 后，不会自动混入其他 workspace 的合同实例。
```

#### 第二步：新增 canonical entity mapping

先用文件实现：

```text
data/workspaces/{workspaceId}/entity-resolution.json
```

第一批只做合同：

```json
{
  "Contract_CON_MAIN": "Contract_CGHT20230135",
  "ProcurementContract_CGHT20230135": "Contract_CGHT20230135",
  "ContractBundle_CB_CGHT20230135": "Contract_CGHT20230135"
}
```

发布时生成桥接三元组：

```text
bm:Contract_CON_MAIN bm:sameCanonicalEntity bm:Contract_CGHT20230135 .
bm:ProcurementContract_CGHT20230135 bm:sameCanonicalEntity bm:Contract_CGHT20230135 .
bm:ContractBundle_CB_CGHT20230135 bm:hasBusinessContract bm:Contract_CGHT20230135 .
```

验收：

```text
SPARQL 以 CGHT20230135 查询时，同时能拿到合同文件、CIM 业务合同、付款节点、发票和补充协议。
```

#### 第三步：拆分 PaymentTerm 和 PaymentMilestone

短期不用全量迁移，只需要先做到：

```text
合同抽取生成 PaymentTerm。
CIM 业务库继续生成 PaymentMilestone。
二者通过 contractNo + sequence / triggerCondition 建候选关系。
```

新增关系：

```text
PaymentMilestone --implements--> PaymentTerm
AcceptanceFact --triggers--> PaymentTerm
Invoice --bills--> PaymentMilestone
```

验收：

```text
问答“合同约定付款条件是什么”查询 PaymentTerm。
问答“哪些付款节点未回款”查询 PaymentMilestone + Invoice + PaymentEvidence。
问答“差异在哪里”比较 PaymentTerm 与 PaymentMilestone。
```

#### 第四步：风险中心读取 findings，而不是蓝图

短期整合三类 findings：

```text
RuleFinding
ContractReviewWarning
ContractVerificationCheck
```

统一成前端展示模型：

```json
{
  "findingId": "...",
  "findingType": "contract_review",
  "severity": "high",
  "status": "open",
  "objectType": "Contract",
  "objectId": "Contract_CGHT20230135",
  "evidence": "...",
  "source": "contract_intake",
  "workspaceId": "...",
  "runId": "..."
}
```

验收：

```text
规则风险页面能看到真实发现、来源证据和处置状态。
```

### 推荐实施路线

#### 阶段 0：统一定义，不改大架构

目标：

```text
把平台主线和 canonical model 固定下来。
```

任务：

```text
1. 固定 ContractBundle / Contract / ContractDocument / PaymentTerm / PaymentMilestone 边界。
2. 固定 contractNo -> canonical Contract ID 规则。
3. 固定 source object -> canonical object mapping 文件格式。
4. 固定 publish manifest 格式。
5. 更新问答模板，让合同问题使用 canonical Contract 上下文。
```

验收：

```text
报告、README、配置和样例 SPARQL 对同一模型不再自相矛盾。
```

#### 阶段 1：合同旁路并入发布链路

目标：

```text
合同接入不再直接写全局运行图谱。
```

任务：

```text
1. ContractIntakeService 按 workspaceId 存储 extraction。
2. PublishService 生成 run 内 contract-instances.ttl。
3. SemanticGraphService 加载 manifest，而不是固定加载 output/contract-instances.ttl。
4. Graph current 返回 manifest 中的所有图谱文件。
```

验收：

```text
active workspace 的发布版本是唯一运行事实面。
```

#### 阶段 2：实体归并和语义桥接

目标：

```text
让业务系统合同与合同文件抽取结果指向同一个 canonical Contract。
```

任务：

```text
1. 新增 entity-resolution.json。
2. 生成 sameCanonicalEntity / hasBusinessContract 桥接三元组。
3. 前端新增实体归并候选视图。
4. AskService 查询 canonical Contract。
```

验收：

```text
合同号 CGHT20230135 的查询能跨 PDF、MySQL、发票、工单返回统一结果。
```

#### 阶段 3：Term / Fact 分层

目标：

```text
解决同名类语义冲突。
```

任务：

```text
1. 合同付款节点改为 PaymentTerm。
2. 合同交付节点改为 DeliveryTerm。
3. 业务履约节点保留 PaymentMilestone / DeliveryMilestone。
4. 增加 implements / triggers / bills / settles 等关系。
```

验收：

```text
问答能区分“合同怎么约定”和“实际做到哪里”。
```

#### 阶段 4：统一风险治理

目标：

```text
风险中心成为平台闭环，而不是规则蓝图页面。
```

任务：

```text
1. 合并 RuleFinding、ContractReviewWarning、ContractVerificationCheck。
2. 增加 finding 状态流转。
3. 增加处置记录和审计事件。
4. 发布时输出 findings.ttl / findings.json。
```

验收：

```text
风险能从发现、证据、责任对象、处置到审计形成闭环。
```

#### 阶段 5：应用层重新对齐

目标：

```text
所有页面围绕 active workspace/run 工作。
```

任务：

```text
1. Dashboard 只读 active run summary。
2. Governance 只读 active run graph/provenance/findings。
3. GraphView 支持 source/provenance/finding overlay。
4. ContractView 读取 canonical ContractBundle API，不再只拼 extraction JSON。
5. SPARQL Lab 挂到导航，或从文案中去掉可见入口承诺。
```

验收：

```text
用户切换业务域后，所有页面解释同一个业务域、同一个发布版本、同一套对象模型。
```

### 整合后的端到端样例

以 CIM 合同为例，完整平台应这样运行。

#### 1. 接入结构化业务库

```text
选择或创建业务域：cim_contract_business_knowledge
注册 MySQL 数据源：cim_demo_mysql
选择表：customers / projects / contracts / payment_milestones / invoices / service_tickets
系统识别：表、字段、主键、外键、样例数据、字段画像
生成候选：Customer / Project / Contract / PaymentMilestone / Invoice / ServiceTicket
人工确认：对象模型、字段映射、关系映射、规则配置
保存为本体模型草稿
```

#### 2. 接入合同文件

```text
上传主合同、补充协议、售后协议
合同文档适配器抽取：
ContractDocument
ContractBundle
PaymentTerm
DeliveryTerm
WarrantyTerm
ServiceLevelTerm
ClauseChange

人工确认：
文件类型
合同组
主合同 / 补充协议 / 售后协议关系
条款覆盖关系
付款、交付、质保、SLA 条款

保存为合同事实草稿，状态为待发布
```

#### 3. 实体归并

```text
Contract_CON_MAIN
ProcurementContract_CGHT20230135
ContractBundle_CB_CGHT20230135
-> Contract_CGHT20230135
```

#### 4. 发布

```text
PublishService 读取：
已确认的对象模型 / 本体模型草稿
已确认的字段映射和关系映射
已确认的合同事实草稿
已确认的实体归并映射
已启用的规则模型

发布时执行：
从 MySQL 提取 Foundry 对象事实
从合同草稿生成合同对象事实
执行规则生成风险发现
应用实体归并关系

生成：
ontology.ttl
business-instances.ttl
contract-instances.ttl
provenance.ttl
findings.ttl
manifest.json
```

#### 5. 查询与治理

问题：

```text
CIM项目有哪些付款节点还没有完成回款？列出合同约定、触发条件、发票状态、回款状态和差异证据。
```

平台查询路径：

```text
Project_CIM
-> Contract_CGHT20230135
-> PaymentTerm
-> PaymentMilestone
-> Invoice
-> PaymentEvidence
-> AcceptanceFact
-> Finding
-> ContractDocument evidence
```

返回结果应包含：

```text
合同约定付款条件
业务付款节点状态
发票状态
验收触发事实
未回款金额
差异原因
证据文件
风险状态
```

这才是完整平台，而不是“合同图谱能查、业务图谱也能查，但两边没有真正对齐”。

### 最小可交付版本

如果只做一个最小整合版本，建议范围控制为：

```text
1. 一个 workspace：cim_contract_business_knowledge
2. 一个 canonical Contract：Contract_CGHT20230135
3. 两类 source：cim_demo_mysql + contract documents
4. 一次 publish run：包含 business + contract + provenance + findings
5. 一个整合问答：付款节点未回款分析
6. 一个整合图谱：Customer -> Project -> Contract -> Document/PaymentTerm/PaymentMilestone/Invoice
7. 一个风险中心：合同复核 + 付款偏差 + 规则发现
```

验收标准：

```text
用户从工作台进入 CIM 项目，
看到同一个合同号下的合同文件、补充协议、付款条款、付款履约、发票、工单和风险；
在问答页提问时，答案能同时引用合同条款和业务履约事实；
在图谱页查看时，节点之间不是靠名字相似并排展示，而是通过 canonical entity 和明确关系连接。
```

## 2. 项目内容介绍

### 2.1 平台要解决什么

企业本体平台的核心不是把数据“画成图”，而是把业务对象、关系、规则、证据和问答统一到一个可治理的语义层中。

当前项目已经覆盖两类业务内容：

1. 采购供应链对象平台  
   包括采购订单、供应商、物料、交付、审批、质检、规则风险和语义查询。

2. 合同知识层  
   包括主合同、补充协议、验收单、技术协议、售后/维保协议、合同组、文件关系、付款节点、交付节点、服务承诺和当前有效条款。

### 2.2 现有核心对象

采购供应链对象来自 `config/ontology_mapping.yaml` 的 `objects`：

```text
PurchaseOrder
Material
Supplier
Delivery
Approval
QCReport
Rule
RuleFinding
```

合同对象来自 `config/ontology_mapping.yaml` 的 `document_objects` 和 `ContractIntakeService` 的 RDF 生成逻辑：

```text
ContractBundle
ContractDocument
ContractDocumentRelation
EffectiveContractTerm
ProcurementContract
ContractLine
PaymentMilestone
DeliveryMilestone
ServiceLevelCommitment
ContractChangeEvent
ContractClauseFact
ContractRiskFinding
ContractReviewWarning
ContractVerificationCheck
```

当前还未完整平台化但下一步必须补齐的对象：

```text
ContractClause
ContractObligation
ClauseChange
AcceptanceFact
PaymentEvidence
WorkOrderEvent
Invoice
```

### 2.3 当前数据规模

`output/foundry_v2_summary.json` 显示当前 Foundry 风格对象层已经生成：

```text
对象总数：2795
Raw 原始快照：2795
质量发现：208
RuleFinding：208
RDF 业务实例文件：output/business-instances.ttl
合同 RDF 准备快照：output/contract-instances.ttl
正式发布合同 RDF：output/publish/{workspaceId}/{runId}/contract-instances.ttl
```

对象分布：

```text
PurchaseOrder：500
Material：120
Supplier：50
Delivery：441
Approval：1243
QCReport：441
```

规则命中分布：

```text
Q_CERT_EXPIRED：16
R005：41
R002：12
R001：90
R008：49
```

## 3. 系统架构

### 3.1 总体链路

```text
config/ontology_mapping.yaml
config/decision_models.yaml
config/contract_extraction_schema.yaml
        |
        v
scripts/foundry_object_etl.py
        -> MongoDB foundry_v2.objects / raw_snapshots / quality_findings
scripts/rule_engine.py
        -> MongoDB foundry_v2.rule_findings
scripts/generate_ontology_v2.py
        -> ontology/business-mock-ontology-v2.owl / .ttl
scripts/rdf_export.py
        -> output/business-instances.ttl
ContractIntakeService
        -> 合同事实草稿 / 待发布准备快照
PublishService
        -> output/publish/{workspaceId}/{runId}/business-instances.ttl
        -> output/publish/{workspaceId}/{runId}/contract-instances.ttl
Spring Boot + RDF4J
        -> /api/sparql / /api/ask / /api/contracts/* / /api/graphs/business
React Console
        -> /console/
```

### 3.2 技术栈

后端：

```text
Java 17
Spring Boot 3.2.5
RDF4J 4.3.12 memory repository
Apache PDFBox 3.0.3
SnakeYAML
MySQL Connector/J
```

前端：

```text
React 19
Vite 7
TypeScript 5.9
Ant Design 6
@xyflow/react
```

数据与脚本：

```text
MySQL business_mock
MongoDB foundry_v2
Python 3
rdflib
pymongo
pymysql
```

LLM：

```text
CodingModelClient
默认配置：百炼 / qwen3.6-plus
配置文件：config/model_setting.json
API Key：DASHSCOPE_API_KEY 或 BAILIAN_API_KEY
```

## 4. 后端实现内容

### 4.1 控制器层

主要 API 模块：

```text
/api/health
/api/sparql
/api/ask
/api/ontology/schema
/api/model-settings
/api/graphs/current
/api/graphs/business
/api/graphs/reload
/api/workspaces/*
/api/data-sources/*
/api/governance/*
/api/contracts/*
```

合同接入接口位于 `ContractIntakeController`：

```text
GET    /api/contracts/schema
PUT    /api/contracts/schema
POST   /api/contracts/uploads
GET    /api/contracts/extractions
GET    /api/contracts/extractions/{id}
PUT    /api/contracts/extractions/{id}
DELETE /api/contracts/extractions/{id}
POST   /api/contracts/extractions/{id}/intelligence
POST   /api/contracts/extractions/{id}/intelligence/cancel
POST   /api/contracts/extractions/{id}/confirm
POST   /api/contracts/extractions/{id}/review/resolve
POST   /api/contracts/extractions/{id}/review/reopen
POST   /api/contracts/relations/{relationId}/confirm
POST   /api/contracts/relations/{relationId}/reject
POST   /api/contracts/sync
GET    /api/contracts/business-context
POST   /api/contracts/business-context/customers
POST   /api/contracts/business-context/projects
POST   /api/contracts/business-context/bundles
```

### 4.2 工作空间与发布

`WorkspaceService` 负责业务域草稿：

```text
创建业务域
更新业务域
删除未发布业务域
保存对象模型
保存字典
保存规则
从表生成对象模型草稿
标记发布版本
```

`PublishService` 负责从草稿发布到运行图谱：

```text
1. 读取业务域 Draft
2. 校验数据源、对象、主键和字段映射
3. 写出发布目录
4. 写出 ontology_mapping.yaml
5. 写出 decision_models.yaml
6. 运行 foundry_object_etl.py
7. 运行 rule_engine.py
8. 运行 generate_ontology_v2.py
9. 运行 rdf_export.py
10. 调用 SemanticGraphService.reload
11. 保存 PublishRun
12. 更新 Workspace 运行状态
13. 记录审计日志
```

当前发布产物位于：

```text
output/publish/{workspaceId}/{runId}/
```

### 4.3 数据源接入

`PlatformDataSourceService` 已支持本地 MySQL 控制面：

```text
保存数据源
测试连接
读取表列表
读取字段结构
读取样例数据
读取表画像
发布时按 workspaceId 选择数据源
```

当前只支持 MySQL，后续如接入 CSV、Excel、API、Oracle、SQL Server，需要扩展 `type` 和连接适配器。

### 4.4 RDF4J 运行图谱

`Rdf4jConfig` 启动时优先恢复当前 active workspace 的 lastPublishRunId：

```text
output/publish/{workspaceId}/{runId}/ontology.ttl
output/publish/{workspaceId}/{runId}/business-instances.ttl
output/publish/{workspaceId}/{runId}/contract-instances.ttl
```

`SemanticGraphService` 支持：

```text
启动恢复当前图谱
激活已发布版本
刷新默认图谱
按 graph manifest 加载本次 run 的 RDF 文件
清理 Ontology schema / SPARQL validator / Ask cache
返回 currentGraph 信息
```

`BusinessGraphService` 提供 `/api/graphs/business`，用于把 workspace 对象模型、ontology schema 和 RDF4J 运行实例关系统一诊断成业务关系体检视图。

当前运行模式仍是单个 RDF4J memory repository 的 active graph。它可以激活不同发布版本，并且不会再自动混入全局 `output/contract-instances.ttl`；但它还不是严格的多 workspace named graph 隔离。

### 4.5 SPARQL 与语义问答

`SparqlService` 做确定性查询：

```text
校验 SPARQL
强制 LIMIT
最大 LIMIT 500
只返回 SELECT 结果表
```

`AskService` 做中文问题到 SPARQL 的转换与总结：

```text
优先命中内置模板
未命中则使用 CodingModelClient 生成 SELECT SPARQL
使用 SparqlValidator 校验
执行 RDF4J 查询
补充 count 查询
调用模型生成中文业务总结
缓存问答结果
```

LLM 在这里的角色是“问题理解和答案组织”，不是事实来源。事实必须来自 RDF 图谱、本体白名单和已确认的对象关系。

## 5. 合同接入实现内容

### 5.1 合同文件输入

当前支持：

```text
PDF 文本层
TXT / TEXT UTF-8 文本
单文件最大 50MB
```

当前不支持：

```text
扫描件 OCR
图片 PDF 自动识别
Word / Excel 合同文件
复杂表格结构恢复
```

合同上传文件存放：

```text
data/contracts/uploads/
```

抽取结果存放：

```text
data/contracts/extractions/
```

目录索引：

```text
data/contracts/contract_catalog.json
```

业务上下文：

```text
data/contracts/business_context.json
```

合同 RDF 准备快照：

```text
output/contract-instances.ttl
```

### 5.2 抽取 Schema

合同规则抽取配置：

```text
config/contract_extraction_schema.yaml
```

当前 Schema 包含：

```text
fields：合同编号、原合同编号、项目名称、甲乙方、金额、日期、质保、银行信息等
lineItems：合同明细行识别
paymentMilestones：付款节点识别
serviceLevelCommitments：SLA / 服务承诺识别
linking：供应商和物料/模块链接配置
sync：缺失业务对象生成策略
```

控制台可以编辑 Schema，但修改后不会自动重抽历史草稿；需要重新上传或手动智能重析。

### 5.3 LLM 智能解析

`LlmContractExtractionService` 要求模型只输出 JSON，结构包括：

```text
document
coreFields
changeEvents
clauseFacts
lineItems
paymentMilestones
risks
reviewWarnings
```

文件类型限定为：

```text
MainContract
SupplementalAgreement
ChangeAgreement
TechnicalAgreement
AcceptanceDocument
ServiceAgreement
Other
```

关系类型限定为：

```text
amends
accepts
extendsServiceOf
definesTechnicalScopeOf
none
```

当前策略是“规则抽取先生成草稿，LLM 作为增强解析”。上传默认不强制执行 LLM，用户可在前端点击“智能重析”，并支持取消运行中的解析任务。

### 5.4 文件类型识别

后端根据文件名、合同名称和正文关键词识别：

```text
补充协议 / 补充合同 -> SupplementalAgreement
变更协议 / 变更单 / 合同变更 -> ChangeAgreement
技术协议 / 技术附件 / 技术规格 / 技术方案 -> TechnicalAgreement
验收单 / 验收报告 / 验收确认 -> AcceptanceDocument
售后 / 维保协议 / 维护协议 / 服务协议 / 服务期限 -> ServiceAgreement
其他默认 -> MainContract
```

LLM 如果成功且置信度达到阈值，会覆盖或补充规则识别结果。

### 5.5 合同组与文件关系

合同组以 `ContractBundle` 表示，核心字段：

```text
bundleId
bundleName
customerName
projectName
primaryContractNo
currentStatus
totalEffectiveAmount
effectiveDeliveryDate
```

合同文件以 `ContractDocument` 表示，核心字段：

```text
documentId
documentType
documentName
sourceFileName
contractNo
originalContractNo
primaryContractNo
customerName
supplierName
projectName
signingDate
status
```

文件关系以 `ContractDocumentRelation` 表示，核心字段：

```text
relationId
relationType
sourceDocument
targetDocument
bundleId
confidence
evidence
status
confirmedBy
confirmedAt
```

关系类型：

```text
SupplementalAgreement / ChangeAgreement -> amends
AcceptanceDocument -> accepts
ServiceAgreement -> extendsServiceOf
TechnicalAgreement -> definesTechnicalScopeOf
```

候选关系评分因子：

```text
原合同编号匹配：0.50
合同组主合同号匹配：0.35
项目名称一致：0.20
客户一致：0.15
供应商一致：0.15
合同组编号一致：0.10
```

得分低于 0.25 的候选关系会被丢弃。候选关系必须人工确认后，才作为已确认关系写入 RDF。

### 5.6 当前有效条款

当前 `EffectiveContractTerm` 已支持 3 类关键值：

```text
effective_amount
delivery_due_date
warranty_months
```

合成优先级：

```text
ChangeAgreement / SupplementalAgreement：300
TechnicalAgreement：250
ServiceAgreement：220
MainContract：100
其他：50
ServiceAgreement 对 warranty_months 特例优先级：400
```

同优先级时，按签署日期、确认时间、更新时间、上传时间较新的文件覆盖旧值。

注意：合同事实进入正式 RDF 的条件应拆成两层：抽取记录先从 Draft 变为 Confirmed / PendingPublish，发布中心再把待发布事实写入本次 run 的 `contract-instances.ttl`。某个文件即使已经有 confirmed relation，只要抽取记录本身仍是 Draft，就不应进入正式运行图谱。

## 6. 前端实现内容

### 6.1 控制台工程

前端工程位于：

```text
console/
```

入口：

```text
http://localhost:5173/console/     # Vite 开发模式
http://localhost:8080/console/     # Spring Boot 静态资源模式
```

主要模块：

```text
语义查询
工作台
数据源接入
对象模型
业务关系网络
规则风险
合同接入
发布中心
```

`AppShell` 提供：

```text
业务域选择
服务健康状态
当前 Graph 版本
全局刷新
侧边导航
```

### 6.2 工作台

`WorkbenchView` 已从简单入口升级为业务层级视图：

```text
客户
-> 项目
-> 合同档案 / 合同组
-> 合同文件
-> 待确认关系和复核状态
```

它支持：

```text
创建/编辑/删除客户
创建/编辑/删除项目
创建/编辑/删除合同档案
查看合同组下文件数量、状态、待确认关系
跳转合同接入模块
```

### 6.3 合同接入页面

`ContractIntakeView` 当前具备：

```text
合同组摘要
合同文件链
PDF/TXT 上传
抽取 Schema 编辑
后端同步
草稿字段编辑
智能重析与终止
确认草稿并同步
删除抽取记录
候选关系确认/驳回
复核项处理/撤回
总览 / 变更条款 / 业务数据 / 复核风险 / 明细付款 / 原文证据页签
```

文件链排序：

```text
主合同
补充协议 / 变更协议
验收单
售后/维保协议
技术协议
其他
```

当前还缺：

```text
合同关系图
关系边证据面板
合同组级当前有效条款专页
批量候选关系审核队列
多文件差异对比
```

## 7. 当前真实合同样例

当前 `data/contracts/contract_catalog.json` 中有 3 条合同文件记录。

### 7.1 主合同

```text
文件：软件采购合同_CIM项目.pdf
抽取 ID：20260519152621-软件采购合同_CIM项目
状态：Confirmed
文件类型：MainContract
合同编号：CGHT20230135
合同组：CB_CGHT20230135
客户：合肥视涯显示科技有限公司
供应商：北京珂阳科技有限公司
项目：CIM项目软件
含税总额：4695800.00
约定交付：2024-12-31
质保：12 个月
```

### 7.2 补充协议

```text
文件：补充协议_CIM项目.pdf
抽取 ID：20260519192725-补充协议_CIM项目
状态：Confirmed
文件类型：SupplementalAgreement
协议编号：CGHT20230135-BCXY-001
关联原合同：CGHT20230135
关系：amends -> 软件采购合同
关系状态：Confirmed
置信度：0.98
```

补充协议已经把当前有效值更新为：

```text
当前有效含税总额：5857560
当前有效交付日期：2025-02-28
当前有效质保：24 个月
```

对应 RDF 中已有：

```text
EffectiveContractTerm_CB_CGHT20230135_effective_amount
EffectiveContractTerm_CB_CGHT20230135_delivery_due_date
EffectiveContractTerm_CB_CGHT20230135_warranty_months
```

### 7.3 售后协议

```text
文件：售后协议_CIM项目.pdf
抽取 ID：20260520093411-售后协议_CIM项目
状态：Draft
文件类型：ServiceAgreement
协议编号：CGHT20230135-SHXY-001
关联原合同：CGHT20230135
关系：extendsServiceOf -> 软件采购合同
关系状态：Confirmed
```

重要状态说明：售后协议的文件关系已经确认，但抽取记录本身仍是 `Draft`，所以发布中心不应把这份售后协议写入本次 run 的 `contract-instances.ttl`。下一步如果要让售后协议参与 RDF 和当前有效质保/SLA，需要先确认该草稿，再发布新的 run。

## 8. 当前可操作流程

### 8.1 启动服务

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp

cd service
../tools/apache-maven-3.9.9/bin/mvn -q -DskipTests package
cd ..

cd console
npm run build
cd ..

./start_service.sh
```

健康检查：

```bash
curl -s http://localhost:8080/api/health
```

控制台：

```text
http://localhost:8080/console/
```

### 8.2 复跑基础对象链路

```bash
.venv/bin/python scripts/foundry_object_etl.py --as-of 2026-05-11
.venv/bin/python scripts/rule_engine.py --as-of 2026-05-11
.venv/bin/python scripts/generate_ontology_v2.py
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
```

只重跑 RDF：

```bash
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
```

### 8.3 使用控制台接入合同

推荐真实接入顺序：

```text
1. 主合同
2. 技术协议 / 技术附件
3. 补充协议 / 变更协议
4. 验收单 / 验收报告
5. 售后协议 / 维保协议
6. 付款凭证 / 发票 / 工单事实
```

每份非主合同文件都要完成：

```text
确认抽取字段
确认文件类型
确认合同组
确认候选关系
确认草稿并同步
SPARQL 或 RDF 校验
```

### 8.4 使用 API 接入合同

```bash
BASE="http://localhost:8080"
FILE="/absolute/path/to/真实合同文件.pdf"

curl -s -F "file=@${FILE}" "$BASE/api/contracts/uploads" > /tmp/contract-upload.json

ID="$(node -e 'const fs=require("fs"); const r=JSON.parse(fs.readFileSync("/tmp/contract-upload.json","utf8")); console.log(r.id)')"
ID_ENC="$(node -e 'console.log(encodeURIComponent(process.argv[1]))' "$ID")"

curl -s -X POST \
  -H 'Content-Type: application/json' \
  -d '{}' \
  "$BASE/api/contracts/extractions/$ID_ENC/confirm"

curl -s -X POST "$BASE/api/contracts/sync"
```

确认候选关系：

```bash
REL_ID="$(node -e 'const fs=require("fs"); const r=JSON.parse(fs.readFileSync("/tmp/contract-upload.json","utf8")); console.log((r.relationCandidates||[])[0]?.relationId || "")')"
REL_ID_ENC="$(node -e 'console.log(encodeURIComponent(process.argv[1]))' "$REL_ID")"

curl -s -X POST \
  -H 'Content-Type: application/json' \
  -d '{}' \
  "$BASE/api/contracts/relations/$REL_ID_ENC/confirm"
```

### 8.5 SPARQL 校验

查询合同组文件：

```bash
curl -s -X POST http://localhost:8080/api/sparql \
  -H 'Content-Type: application/json' \
  --data-binary @- <<'JSON'
{
  "limit": 50,
  "query": "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>\nPREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>\nSELECT ?bundle ?doc ?name ?type ?contractNo WHERE {\n  ?bundle a bm:ContractBundle ; bm:hasBundleId \"CB_CGHT20230135\" ; bm:hasDocument ?doc .\n  OPTIONAL { ?doc rdfs:label ?name . }\n  OPTIONAL { ?doc bm:hasDocumentType ?type . }\n  OPTIONAL { ?doc bm:hasContractNo ?contractNo . }\n}\nORDER BY ?type ?name"
}
JSON
```

查询已确认文件关系：

```bash
curl -s -X POST http://localhost:8080/api/sparql \
  -H 'Content-Type: application/json' \
  --data-binary @- <<'JSON'
{
  "limit": 50,
  "query": "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>\nPREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>\nSELECT ?relation ?type ?status ?sourceName ?targetName ?evidence WHERE {\n  ?relation a bm:ContractDocumentRelation ;\n    bm:hasRelationType ?type ;\n    bm:hasRelationStatus ?status ;\n    bm:hasSourceContractDocument ?source ;\n    bm:hasTargetContractDocument ?target .\n  OPTIONAL { ?source rdfs:label ?sourceName . }\n  OPTIONAL { ?target rdfs:label ?targetName . }\n  OPTIONAL { ?relation bm:hasEvidence ?evidence . }\n}\nORDER BY ?type ?sourceName"
}
JSON
```

查询当前有效条款：

```bash
curl -s -X POST http://localhost:8080/api/sparql \
  -H 'Content-Type: application/json' \
  --data-binary @- <<'JSON'
{
  "limit": 50,
  "query": "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>\nSELECT ?termType ?currentValue ?evidence WHERE {\n  ?bundle a bm:ContractBundle ; bm:hasBundleId \"CB_CGHT20230135\" ; bm:hasEffectiveTerm ?term .\n  ?term bm:hasTermType ?termType ; bm:hasCurrentValue ?currentValue .\n  OPTIONAL { ?term bm:hasEvidence ?evidence . }\n}\nORDER BY ?termType"
}
JSON
```

## 9. 当前短板与风险

### 9.1 合同知识层仍偏文件级

当前已完成：

```text
合同组
合同文件
文件关系
关键当前有效条款
变更事件
条款事实
风险与复核提醒
```

但还没完成：

```text
ContractClause 独立对象
ContractObligation 独立对象
ClauseChange 与原条款绑定
changeEvents -> ContractClause / ClauseChange
验收单 -> ContractLine / DeliveryMilestone
付款节点 -> AcceptanceFact / PaymentEvidence
售后协议 -> SLA / WorkOrderEvent
```

### 9.2 当前有效视图还不完整

当前只稳定合成：

```text
金额
交付日期
质保月数
```

还缺：

```text
当前有效付款节点
当前有效模块范围
当前有效 SLA
完整证据链
多份补充协议冲突处理
当前有效合同视图 API
当前有效合同视图页面
```

### 9.3 运行图谱还不是强隔离

当前 RDF4J 是单 active repository。发布激活时已经按 active run manifest 加载本次发布的业务 RDF、合同 RDF 和 ontology 文件，不再全局自动混入 `output/contract-instances.ttl`。

但这仍然不是严格的 named graph 或 workspace repository 强隔离。后续如果要同时在线查询多个业务域、做跨版本对比或按租户权限隔离，仍应升级为 named graph 或 workspace-scoped repository。

### 9.4 平台状态仍是本地文件

当前平台状态分散在：

```text
config/platform_workspaces.json
config/platform_data_sources.json
config/platform_publish_runs.json
config/governance_audit.jsonl
config/ontology_mapping.yaml
config/decision_models.yaml
config/contract_extraction_schema.yaml
data/contracts/
```

这适合 MVP，但不适合多人协作、权限控制、版本追溯和生产治理。

### 9.5 数据一致性细节需要修正

已观察到的细节：

```text
部分已确认抽取记录中 extracted.document.status 仍为 Draft，行级 status 才是 Confirmed。
售后协议 relation 已 Confirmed，但抽取记录 status 仍为 Draft，所以不会进入 RDF。
ContractDocumentRelation 目前主要连接到主合同文件，还没有连接到具体条款、明细或交付节点。
LLM 抽取结果依赖文本层质量，扫描件会失败或变成空文本。
```

## 10. 下一步操作

### P0：把现有合同样例闭环补完整

1. 在控制台确认 `售后协议_CIM项目.pdf` 草稿。  
   目标：让 ServiceAgreement 进入 RDF，并参与 `warranty_months` 或 SLA 相关有效条款。

2. 重新发布当前业务域。  
   目标：`output/publish/{workspaceId}/{runId}/contract-instances.ttl` 中出现 `ServiceAgreement` 对应的 `ContractDocument`、`extendsServiceOf` 和 `ServiceLevelCommitment`。

3. 修正确认状态一致性。  
   目标：确认抽取记录时，同步更新 `extracted.document.status = Confirmed`。

4. 为当前合同组增加回归查询脚本。  
   目标：一键校验合同组、主合同、补充协议、售后协议、关系和有效条款是否存在。

### P0：新增合同组详情 API

建议接口：

```text
GET /api/contracts/bundles
GET /api/contracts/bundles/{bundleId}
GET /api/contracts/bundles/{bundleId}/documents
GET /api/contracts/bundles/{bundleId}/relations
GET /api/contracts/bundles/{bundleId}/effective-terms
GET /api/contracts/bundles/{bundleId}/evidence-chain
```

目标是让前端不再从所有 extraction 中临时拼合同组视图，而是读取稳定的合同组聚合模型。

### P0：关系证据面板和候选关系队列

需要实现：

```text
候选关系列表
按合同组筛选
按关系类型筛选
按置信度排序
批量确认/驳回
关系证据结构化对比
确认前后差异预览
跨合同组冲突提醒
缺失主合同提醒
```

前端目标形态：

```text
左侧：合同组 / 文件链
中间：合同关系图
右侧：关系证据、字段对比、确认记录
底部：当前有效条款、付款节点、验收事实、SLA
```

### P0：条款级知识层

新增或实装：

```text
ContractClause
ContractObligation
ClauseChange
```

关系：

```text
ContractClause --belongsToDocument--> ContractDocument
ContractObligation --comesFrom--> ContractClause
ClauseChange --modifies--> ContractClause
ClauseChange --produces--> EffectiveContractTerm
```

目标：

```text
补充协议不仅能说“amends 主合同”，还要能说“修改了第几条、原值是什么、新值是什么、影响哪个付款节点或交付节点”。
```

### P0：验收单与付款节点联动

新增：

```text
AcceptanceFact
PaymentEvidence
```

关系：

```text
AcceptanceDocument --accepts--> ContractLine / DeliveryMilestone
PaymentMilestone --requires--> AcceptanceFact / PaymentEvidence
PaymentEvidence --satisfies--> PaymentMilestone
```

验收问题示例：

```text
RTD/AQM 是否已经验收？
验收单是否满足第 7 个付款节点？
付款节点条件满足后是否已有付款凭证？
```

### P0：当前有效合同视图

当前有效视图应从 3 个字段升级为完整对象：

```text
当前有效金额
当前有效交付日期
当前有效质保
当前有效付款节点
当前有效模块范围
当前有效 SLA
当前有效验收条件
当前有效违约责任
证据链
```

推荐算法：

```text
1. 以主合同为 baseline。
2. 只读取 Confirmed 文件和 Confirmed 关系。
3. 按 documentType 优先级、签署日期、生效日期排序。
4. 将 ClauseChange / EffectiveContractTerm 逐步覆盖。
5. 记录每次覆盖的 sourceDocument、sourceClause、evidence。
6. 对同字段冲突生成 ReviewWarning。
```

### P1：合同规则配置器

规则不应硬编码某份合同的日期或金额，而应引用对象字段：

```text
EffectiveContractTerm[delivery_due_date].currentValue < AcceptanceFact.acceptanceDate
PaymentMilestone.requiresAcceptance 已满足 AND PaymentEvidence 不存在
WorkOrderEvent.responseHours > ServiceLevelCommitment.responseHours
```

前端需要：

```text
对象字段选择器
跨对象路径选择
日期/金额/枚举/状态比较
规则证据字段配置
规则预览
发布后接入 rule_engine
```

### P1：数据源到对象模型向导

建议补齐：

```text
源表画像
主键候选
字段类型建议
枚举候选
表到对象生成
关系推荐
字段映射自动填充
```

已有接口基础：

```text
GET  /api/data-sources/{id}/tables/{table}/profile
POST /api/workspaces/{workspaceId}/objects/from-table
```

建议新增：

```text
POST /api/workspaces/{workspaceId}/relations/suggest
```

### P1：多业务域运行隔离

可选方案：

```text
方案 A：RDF4J named graph
方案 B：workspaceId -> 独立 Repository
方案 C：查询请求必须携带 workspaceId，上层路由到 active graph
```

推荐先做方案 A 或 C，保证 SPARQL、Ask、合同查询都能带业务域上下文。

### P2：平台状态迁移到 MongoDB

建议集合：

```text
platform.workspaces
platform.data_sources
platform.object_model_drafts
platform.contract_bundles
platform.contract_documents
platform.contract_document_relations
platform.extraction_drafts
platform.rule_drafts
platform.publish_runs
platform.audit_logs
```

迁移目标：

```text
服务重启后所有平台状态从 MongoDB 恢复。
多人协作时有稳定版本记录。
后续可加权限、审批和审计。
```

## 11. 验收标准

### 11.1 当前已基本达成

```text
主合同上传并确认
补充协议上传并确认
二者进入同一 ContractBundle
生成 amends 候选关系
人工确认关系
RDF 中存在 ContractDocumentRelation
RDF 中存在 EffectiveContractTerm
SPARQL 可查合同组、文件、关系、当前有效条款
```

### 11.2 下一阶段验收标准

验收单闭环：

```text
上传验收单
-> 识别 AcceptanceDocument
-> 关联同一 ContractBundle
-> 生成 accepts 候选关系
-> 绑定到 ContractLine / DeliveryMilestone
-> 生成 AcceptanceFact
-> 判断 PaymentMilestone 是否满足
```

售后协议闭环：

```text
上传并确认售后协议
-> 识别 ServiceAgreement
-> 确认 extendsServiceOf
-> 生成 ServiceLevelCommitment
-> 生成 SLA 类 EffectiveContractTerm
-> 后续 WorkOrderEvent 可与 SLA 比较
```

多补充协议闭环：

```text
上传多份补充协议
-> 都进入同一合同组
-> 按签署日期/生效日期/确认状态计算覆盖
-> 当前有效合同视图展示每次变更证据链
-> 冲突字段进入复核队列
```

## 12. 最终判断

本项目的方向是正确的：它已经从“语义搜索 Demo”走向了“企业对象平台 + RDF 图谱 + 规则 + 问答 + 合同知识层”的本体平台。

但当前最需要优先解决的不是继续堆更多页面，也不是单独把合同接入做成附件管理系统，而是先把平台主线收束：

```text
统一对象契约
统一实体 ID
统一发布生命周期
统一 workspace 上下文
统一问答、图谱、规则和治理的事实来源
```

在这条主线明确以后，再把合同知识层的关键语义关系做深：

```text
主合同是基准约束
补充协议修改约束
技术协议定义技术范围
验收单证明履约事实
付款凭证证明资金履约
售后协议延续服务责任
工单事实检验 SLA
当前有效合同视图用于查询、监控和风险判断
```

因此，下一阶段的核心判断是：

```text
先把三条链路收束成一个平台，
再把合同知识层做深。
```

完成“canonical contract model + entity resolution + workspace publish run + 条款级变更 + 验收/付款/SLA 事实联动 + 当前有效视图 API + 关系证据面板”后，本项目才会从“多个能跑的语义功能片段”升级为“能管理企业合同知识、业务事实和责任链”的企业本体平台。
