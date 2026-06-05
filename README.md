# 晶圆厂 MES OCAP 语义产品

本项目当前收束为一个 **晶圆厂 MES OCAP（Out of Control Action Plan）语义 MVP**。核心体验不是把整套 MES 数据库可视化，而是围绕一个 OCAP 异常处置问题，展示可复核的业务链条：

```text
异常事件 EVT_FOC20260300154 违反 OCAP 触发规则
触发规则对应 MEAS_RECIPE_WHOLE_LOT_GOF 的 OCAP 计划
系统推出并解释：FOC20260300154 触发该 OCAP 计划
```

同时，知识图谱展示不等同于完整本体图。完整本体用于定义类、关系、约束和值域；图谱页面按问题裁剪为触发链、动作执行链、处置证据链和升级责任链，避免把所有 OCAP 对象一次性铺开。

## 架构选择

```text
React + Ant Design 工作台
Spring Boot 服务
RDF4J 内嵌三元组仓库
MySQL ocap_mock 原始事实库
YAML 作为 OCAP 本体与工作台配置人工源
OWL / TTL / SHACL / ABox 标准产物
物化优先推理 + SPARQL Path 审计
LLM 负责意图、查询生成和解释边界，不直接判断事实
```

## 产品边界

- `OCAP本体模型`：维护异常、触发规则、OCAP计划、case、动作、处置、证据和责任角色。
- `知识图谱`：按局部链条展示实例事实，而不是展示完整本体和全量实例大网。
- `OCAP查询解释`：围绕 “FOC20260300154 为什么触发 MEAS_RECIPE_WHOLE_LOT_GOF 的 OCAP 计划？” 输出结论、显式事实、推理事实和证据路径。
- `标准导出`：导出 OWL、TTL、SHACL、ABox 和质量报告，可用 Protégé 审查。
- `工作台配置`：数据源、Mapping、RDF/推理作业保留在 workbench 配置层，不进入 OCAP 领域本体。

## 主要文件

```text
docs/ocap-ontology-modification-plan.md
ontology/domain/ocap-mvp-v1.yaml
ontology/workbench/ocap-semantic-workbench-v1.yaml
ontology/instances/ocap-mysql-facts.ttl
ontology/workbench/ocap-semantic-workbench-v1.yaml 中的 MySQL/JDBC 逻辑源
ontology/ocap-ontology-v1.owl
ontology/ocap-ontology-v1.ttl
ontology/ocap-ontology-v1.shacl.ttl
ontology/ocap-quality-report.json
```

## 后端接口

```text
GET /api/health
GET /api/workspaces
GET /api/ontology/active
GET /api/ontology/quality
GET /api/ontology/schema
GET /api/ontology/instances
GET /api/ontology/exports/{domain|owl|ttl|shacl|abox|quality}
GET /api/graphs/business

GET /api/workbench/overview
GET /api/workbench/data-sources
GET /api/workbench/mappings
GET /api/workbench/reasoning
GET /api/workbench/query?question=...
GET /api/workbench/exports
```

## 本体生成

```bash
.venv/bin/python scripts/generate_ontology_v2.py
```

当前生成结果应显示：

```text
competency questions: 4/4 passed
```

## 构建与启动

```bash
cd console
npm install
npm run build

cd ..
./tools/apache-maven-3.9.9/bin/mvn -f service/pom.xml test
./start_service.sh
```

浏览器访问：

```text
http://localhost:8080
```
