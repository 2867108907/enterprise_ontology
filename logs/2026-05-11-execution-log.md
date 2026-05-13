# 2026-05-11 执行日志

## 已执行

1. 创建项目目录：

```text
/Users/yuhang/Documents/北京珂阳科技有限公司/Ontology/semantic-search-mvp
```

2. 创建 Python 虚拟环境并安装依赖：

```text
pymysql
pymongo
rdflib
pyyaml
```

3. 新增本体映射配置：

```text
config/ontology_mapping.yaml
```

4. 新增并执行 Foundry v2 ETL：

```text
scripts/foundry_object_etl.py
```

结果：

```text
foundry_v2.objects = 2795
foundry_v2.raw_snapshots = 2795
foundry_v2.quality_findings = 208
```

5. 新增并执行本体 v2 生成脚本：

```text
scripts/generate_ontology_v2.py
```

结果：

```text
ontology/business-mock-ontology-v2.owl
ontology/business-mock-ontology-v2.ttl
```

6. 新增并执行 RDF 导出脚本：

```text
scripts/rdf_export.py
```

结果：

```text
output/business-instances.ttl = 32436 instance triples
后续规则层增强后更新为 35886 instance triples
```

7. 新增 Spring Boot + RDF4J Maven 工程：

```text
service/
```

8. 下载项目本地 Maven 并完成服务构建：

```text
tools/apache-maven-3.9.9
service/target/semantic-search-service-0.1.0.jar
```

9. 启动 Spring Boot 服务并完成接口冒烟测试：

```text
GET /api/health -> ok
POST /api/sparql -> 返回 PO000001、PO000002、PO000003
```

10. 新增自然语言问答能力：

```text
GET /api/ontology/schema
POST /api/ask
前端自然语言问答区域
百炼 OpenAI-compatible Chat Completions 客户端
```

校验结果：

```text
GET /api/ontology/schema -> 正常返回本体白名单
POST /api/ask -> 未配置 DASHSCOPE_API_KEY 时返回明确提示
POST /api/ask -> 使用 Coding Plan endpoint https://coding.dashscope.aliyuncs.com/v1 和 qwen3.6-plus 测试通过
```

11. 新增模型切换与火山引擎 Ark Coding Plan：

```text
provider=bailian -> https://coding.dashscope.aliyuncs.com/v1 / qwen3.6-plus
provider=volcengine -> https://ark.cn-beijing.volces.com/api/coding/v3 / ark-code-latest
前端新增模型提供方下拉框
```

校验结果：

```text
POST /api/ask provider=bailian -> 正常生成 SPARQL 并返回订单号
POST /api/ask provider=volcengine -> 正常生成 SPARQL 并返回订单号
```

12. 新增规则/决策模型层：

```text
config/decision_models.yaml
scripts/rule_engine.py
```

执行结果：

```text
foundry_v2.rule_findings = 208
R001 = 90
R008 = 49
R005 = 41
Q_CERT_EXPIRED = 16
R002 = 12
Blocking = 139
```

13. 扩展本体与 RDF：

```text
新增 Rule 类
新增 RuleFinding 类
新增 triggeredRule / affectsObject / relatedObject
新增 hasRuleCode / hasRuleName / hasSeverity / hasEvidence / hasRecommendation 等属性
output/business-instances.ttl = 35886 instance triples
ontology/business-mock-ontology-v2.ttl = 373 ontology triples
```

14. 更新前端与问答服务：

```text
前端新增“规则/风险”查询入口
POST /api/ask 新增后端问答缓存
提示词增加规则码与领域码映射
规则查询 SPARQL 校验通过
同一自然语言问题二次请求命中缓存
```

校验结果：

```text
GET /api/health -> ok
规则命中总览 -> 返回 R001/R008/R005/Q_CERT_EXPIRED/R002
R008 结算风险查询 -> 返回 PO000013 等订单
POST /api/ask “有哪些结算风险？” -> 返回 R008 规则解释和建议动作
重复 POST /api/ask 同一问题 -> cacheLookup 命中
```

15. 新增模型配置文件：

```text
config/model_setting.yaml
```

配置内容：

```text
defaultProvider = volcengine
bailian -> https://coding.dashscope.aliyuncs.com/v1 / qwen3.6-plus
volcengine -> https://ark.cn-beijing.volces.com/api/coding/v3 / ark-code-latest
```

后端变化：

```text
CodingModelClient 优先读取 model_setting.yaml
新增 GET /api/model-settings
前端模型下拉框从 /api/model-settings 动态加载
真实 API Key 仍通过环境变量注入，不写入项目文件
```

校验结果：

```text
GET /api/model-settings -> defaultProvider=volcengine
bailian.apiKeyConfigured=true
volcengine.apiKeyConfigured=true
```

## 注意

系统 Maven 未安装；本项目使用 `tools/apache-maven-3.9.9` 作为项目本地 Maven。语义查询链路已通过 RDFLib SPARQL 和 Spring Boot/RDF4J 接口双重校验。自然语言问答需要运行时配置模型 API Key，API Key 不写入项目文件。
