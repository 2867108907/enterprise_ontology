# 语义检索 MVP 操作日志与复跑手册

> 说明：本文保留本机执行时的历史路径和操作记录。协作者 clone GitHub 仓库后的配置、密钥、路径覆盖和启动方式，请优先阅读 `docs/configuration.md`。

## 1. 本次执行目标

按照企业本体论语义检索设计，完成第一版可落地链路：

```text
MySQL business_mock
-> Foundry v2 对象层
-> 本体 v2
-> RDF 实例三元组
-> SPARQL 校验
-> Spring Boot + RDF4J 服务工程骨架
```

所有新增文件均放在：

```text
/Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp
```

原始 PoC 文件保持不改：

```text
/Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/Ontology模型设计/business-mock-ontology.owl
/Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/Ontology模型设计/foundry_etl.py
```

## 2. 已创建目录

```text
semantic-search-mvp/
  config/
  docs/
  logs/
  ontology/
  output/
  scripts/
  service/
```

## 3. 已创建核心文件

```text
config/ontology_mapping.yaml
config/sample_queries.sparql
requirements.txt

scripts/foundry_object_etl.py
scripts/generate_ontology_v2.py
scripts/rdf_export.py

ontology/business-mock-ontology-v2.owl
ontology/business-mock-ontology-v2.ttl

output/business-instances.ttl
output/foundry_v2_summary.json
output/sample_purchase_order_PO000001.json

docs/unmapped_fields_report.md
docs/quality_report.md
docs/rdf_validation_report.md
docs/operation_manual.md

service/pom.xml
service/src/main/java/com/keyang/ontology/...
service/src/main/resources/application.yml
```

## 4. 环境准备记录

本机状态：

```text
Java 17：已存在
系统 Maven：未安装
项目本地 Maven：已下载到 tools/apache-maven-3.9.9
Gradle：未安装
MySQL business_mock：可连接
MongoDB：可连接
```

为避免污染系统 Python，已在项目目录创建本地虚拟环境：

```bash
python3 -m venv /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/.venv
/Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/.venv/bin/python -m pip install --upgrade pip pymysql pymongo rdflib pyyaml
```

依赖固定在：

```text
requirements.txt
```

## 5. 执行日志

### 5.1 Foundry v2 对象层

执行命令：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp
.venv/bin/python scripts/foundry_object_etl.py --as-of 2026-05-11
```

输出结果：

```json
{
  "runType": "foundry_object_etl",
  "objectCount": 2795,
  "rawSnapshotCount": 2795,
  "qualityFindingCount": 208,
  "dryRun": false
}
```

写入 MongoDB：

```text
foundry_v2.objects
foundry_v2.raw_snapshots
foundry_v2.quality_findings
foundry_v2.etl_runs
```

校验结果：

```text
objects：2795
raw_snapshots：2795
quality_findings：208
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

字段覆盖：

```text
未映射字段：无
```

说明：即使后续新增未映射字段，也会完整保留在对象的 `raw` 中，不会丢失。

### 5.2 本体 v2 生成

执行命令：

```bash
.venv/bin/python scripts/generate_ontology_v2.py
xmllint --noout ontology/business-mock-ontology-v2.owl
```

输出结果：

```text
ontology triples: 373
XML_OK
```

本体 v2 关键变化：

```text
补充 hasPrimarySupplier
补充 hasBackupSupplier
补充 hasContact
补充 cert_iso9001_iso14001
将 hasStatus / hasRating / hasCertification / hasQCDecision 等枚举属性建模为 owl:ObjectProperty
补充 Rule / RuleFinding 类和规则命中属性
```

### 5.3 RDF 实例导出

执行命令：

```bash
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
```

输出结果：

```json
{
  "objects": 2795,
  "ruleFindings": 208,
  "instanceTriples": 35886,
  "ttl": "output/business-instances.ttl",
  "report": "docs/rdf_validation_report.md"
}
```

SPARQL 校验结果：

```text
PurchaseOrder 实例数：500
Material 实例数：120
Supplier 实例数：50
Delivery 实例数：441
Approval 实例数：1243
QCReport 实例数：441
超期交付数：85
A类物料缺备用供应商数：0
认证过期供应商数：16
已结算但无质检通过订单数：49
RuleFinding 实例数：208
Blocking 规则命中数：139
```

### 5.4 Spring Boot + RDF4J 服务工程

已创建 Maven 工程：

```text
service/
```

服务职责：

```text
启动时加载 ontology/business-mock-ontology-v2.owl
启动时加载 output/business-instances.ttl
使用 RDF4J MemoryStore 作为 MVP 查询仓库
暴露 GET /api/health
暴露 POST /api/sparql
限制只允许 SELECT 查询
```

本机没有系统 Maven，因此已将 Maven 3.9.9 下载到项目目录：

```text
tools/apache-maven-3.9.9
```

构建命令：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/service
../tools/apache-maven-3.9.9/bin/mvn -q -DskipTests package
```

本轮已构建通过，并启动服务完成接口冒烟测试。

启动命令：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp/service
java -jar target/semantic-search-service-0.1.0.jar
```

自然语言问答需要配置模型 API Key：

```bash
export DASHSCOPE_API_KEY="你的百炼API Key"
export BAILIAN_BASE_URL="https://coding.dashscope.aliyuncs.com/v1"
export BAILIAN_MODEL="qwen3.6-plus"

export VOLCENGINE_API_KEY="你的火山引擎API Key"
export VOLCENGINE_BASE_URL="https://ark.cn-beijing.volces.com/api/coding/v3"
export VOLCENGINE_MODEL="ark-code-latest"

java -jar target/semantic-search-service-0.1.0.jar
```

模型配置文件：

```text
config/model_setting.json
```

该文件负责配置：

```text
defaultProvider
providers.*.displayName
providers.*.baseUrl
providers.*.model
providers.*.temperature
providers.*.apiKeyEnv
providers.*.fallbackApiKeyEnv
```

真实 API Key 仍通过环境变量注入，不写入配置文件。

说明：

```text
百炼：DASHSCOPE_API_KEY / BAILIAN_API_KEY 二选一即可。
火山：VOLCENGINE_API_KEY / ARK_API_KEY 二选一即可。
模型 ID 请以对应控制台里实际可调用的模型 ID 为准。
百炼 Coding Plan baseUrl 默认使用 https://coding.dashscope.aliyuncs.com/v1
火山 Ark Coding baseUrl 默认使用 https://ark.cn-beijing.volces.com/api/coding/v3
```

示例请求：

```bash
curl -X POST http://localhost:8080/api/sparql \
  -H 'Content-Type: application/json' \
  -d '{
    "limit": 20,
    "query": "PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#> SELECT ?orderId WHERE { ?o a bm:PurchaseOrder ; bm:hasOrderId ?orderId . }"
  }'
```

本轮接口测试结果：

```text
GET /api/health -> {"repository":"rdf4j-memory","status":"ok"}
POST /api/sparql -> 返回 PO000001、PO000002、PO000003
GET /api/ontology/schema -> 返回本体类、属性、枚举白名单
POST /api/ask -> 未配置 Key 时返回明确配置提示
POST /api/ask provider=bailian -> qwen3.6-plus 测试通过
POST /api/ask provider=volcengine -> ark-code-latest 测试通过
```

### 5.5 前端页面

已新增 Spring Boot 静态前端页面：

```text
service/src/main/resources/static/index.html
```

重新构建并启动服务后，浏览器访问：

```text
http://localhost:8080/
```

前端自然语言问答区已支持模型提供方切换：

```text
百炼 Qwen3.6 Plus
火山引擎 Ark Code Latest
```

注意：

```text
/api/health 是后端健康检查接口，只返回 JSON。
/ 是前端页面入口。
```

## 6. 当前产物解释

### 6.1 Foundry v2

Foundry v2 不是 RDF，也不是原始业务库。它是企业本体论项目中的数据提取与治理层。

每个对象结构：

```json
{
  "objectKey": "PurchaseOrder:PO000001",
  "objectType": "PurchaseOrder",
  "properties": {},
  "relations": {},
  "raw": {},
  "source": {},
  "quality": {},
  "ontology": {},
  "fieldLineage": {}
}
```

### 6.2 本体 v2

本体 v2 是语义模型，定义类、属性、枚举和关系。

位置：

```text
ontology/business-mock-ontology-v2.owl
ontology/business-mock-ontology-v2.ttl
```

### 6.3 RDF 实例

RDF 实例从 Foundry v2 对象生成，不直接从 MySQL 表硬拼。

位置：

```text
output/business-instances.ttl
```

## 7. 复跑顺序

完整复跑：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp
.venv/bin/python scripts/foundry_object_etl.py --as-of 2026-05-11
.venv/bin/python scripts/rule_engine.py --as-of 2026-05-11
.venv/bin/python scripts/generate_ontology_v2.py
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
```

只重跑 RDF：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
```

查看 MongoDB 结果：

```bash
mongosh --quiet --eval 'const d=db.getSiblingDB("foundry_v2"); print(d.objects.countDocuments()); print(d.raw_snapshots.countDocuments()); print(d.quality_findings.countDocuments()); print(d.rule_findings.countDocuments());'
```

## 8. 下一步建议

```text
1. 将 RDF4J MemoryStore 升级为可持久化仓库或独立 RDF4J Server。
2. 增加可编辑本体类、关系、属性和规则配置的管理界面。
3. 增加增量 ETL、水位记录和数据源接入任务页面。
4. 引入全文/向量检索作为 SPARQL 的召回补充。
5. 为规则命中增加人工处置状态、闭环记录和审计报表。
```

## 9. 设计原则确认

```text
MySQL 保存原始事实。
Foundry v2 保存可信业务对象，并保证 raw 零丢失。
Ontology v2 定义企业语义。
RDF 实例表达可查询语义关系。
RDF4J/SPARQL 负责确定性查询。
LLM 后续只负责自然语言到 SPARQL 的受控转换。
```

## 10. 规则层增强记录

本轮新增可配置规则层，模拟 4Paradigm 类产品中的“规则/决策模型”能力。

新增文件：

```text
config/decision_models.yaml
scripts/rule_engine.py
docs/rule_findings_report.md
output/rule_findings_summary.json
```

执行顺序：

```bash
cd /Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp
.venv/bin/python scripts/rule_engine.py --as-of 2026-05-11
.venv/bin/python scripts/generate_ontology_v2.py
.venv/bin/python scripts/rdf_export.py --as-of 2026-05-11
cd service
../tools/apache-maven-3.9.9/bin/mvn -q -DskipTests package
```

当前结果：

```text
RuleFinding：208
Blocking：139
RDF 实例三元组：35886
本体 v2 三元组：373
```

规则命中分布：

```text
R001 A类物料供应商资质合规：90
R008 结算前置条件校验：49
R005 交付短缺索赔触发：41
Q_CERT_EXPIRED 供应商认证过期：16
R002 质检时序合规：12
```

前端变化：

```text
左侧新增“规则/风险”入口：
- 规则命中总览
- Blocking 风险
- 结算风险 R008
- 认证过期命中
```

后端变化：

```text
POST /api/ask 增加问答缓存。
自然语言转 SPARQL 提示词增加规则码与领域码映射。
结果总结提示词增加规则命中解释要求。
```

## 11. 模型配置文件增强记录

新增文件：

```text
config/model_setting.json
```

后端读取顺序：

```text
优先读取 MODEL_SETTING_PATH 指向的文件。
默认读取 config/model_setting.json。
如果文件不存在或格式错误，回退到 application.yml 中的模型配置。
```

新增接口：

```bash
curl -s http://localhost:8080/api/model-settings
```

接口只返回非敏感配置和 `apiKeyConfigured` 状态，不返回真实 API Key。
