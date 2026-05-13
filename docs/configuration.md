# 配置说明

这份说明用于帮助协作者 clone 仓库后理解 GitHub 上上传了哪些项目内容、各配置文件的作用、哪些参数需要本地填写，以及如何启动服务。

## 已上传的配置文件

```text
config/ontology_mapping.yaml
config/decision_models.yaml
config/model_setting.json
config/sample_queries.sparql
config/rule_finding_status.json
config/governance_releases.json
config/governance_audit.jsonl
service/src/main/resources/application.yml
.env.example
```

这些文件覆盖了本体映射、规则模型、模型服务默认项、SPARQL 示例、治理状态、审计日志和 Spring Boot 服务默认配置。模型 API Key、数据库密码和个人路径需要协作者在本地环境中自行配置。

## 本地配置和运行产物

```text
.env
.venv/
service/target/
tools/
logs/service.log
logs/service.pid
```

`.env` 用于保存本机密钥和路径覆盖；`.env.example` 是模板。`service/target/`、`.venv/`、`tools/` 和运行日志都是协作者本机生成或维护的运行产物。

## 服务配置

Spring Boot 默认读取：

```text
service/src/main/resources/application.yml
```

关键配置项：

```yaml
server.port: ${SERVER_PORT:8080}
semantic.ontologyPath: ${PROJECT_ROOT:.}/ontology/business-mock-ontology-v2.owl
semantic.instancesPath: ${PROJECT_ROOT:.}/output/business-instances.ttl
model.settingPath: ${MODEL_SETTING_PATH:${PROJECT_ROOT:.}/config/model_setting.json}
admin.ontologyMappingPath: ${ONTOLOGY_MAPPING_PATH:${PROJECT_ROOT:.}/config/ontology_mapping.yaml}
admin.decisionModelsPath: ${DECISION_MODELS_PATH:${PROJECT_ROOT:.}/config/decision_models.yaml}
```

建议在仓库根目录创建 `.env`：

```bash
cp .env.example .env
```

`.env.example` 中的密钥和路径覆盖项默认保持注释；需要使用时再取消注释并填写。不要保留空的路径覆盖变量，否则服务可能把空字符串当成有效配置。

如果使用 `./start_service.sh`，脚本会自动把 `PROJECT_ROOT` 设置为仓库根目录。手动运行 jar 时，可以显式指定：

```bash
export PROJECT_ROOT="$(pwd)"
java -jar service/target/semantic-search-service-0.1.0.jar
```

## 模型配置

模型服务配置在：

```text
config/model_setting.json
```

该文件给出默认模型服务地址、默认模型和温度参数。实际可调用的模型、API Key、必要的 baseUrl 调整，需要协作者按自己的百炼或火山引擎账号在本地 `.env` 或运行环境中配置。

本地 `.env` 可以设置：

```bash
# DASHSCOPE_API_KEY=你的百炼 API Key
BAILIAN_BASE_URL=https://coding.dashscope.aliyuncs.com/v1
BAILIAN_MODEL=qwen3.6-plus

# VOLCENGINE_API_KEY=你的火山引擎 API Key
VOLCENGINE_BASE_URL=https://ark.cn-beijing.volces.com/api/coding/v3
VOLCENGINE_MODEL=ark-code-latest
```

百炼可以使用 `DASHSCOPE_API_KEY` 或 `BAILIAN_API_KEY`；火山引擎可以使用 `VOLCENGINE_API_KEY` 或 `ARK_API_KEY`。

## 数据源配置

ETL 脚本默认读取：

```text
config/ontology_mapping.yaml
```

其中包含 MySQL 和 MongoDB 默认连接：

```yaml
mysql:
  host: localhost
  port: 3306
  user: root
  password: ''
  database: business_mock
mongodb:
  uri: mongodb://localhost:27017
  database: foundry_v2
```

如果协作者本机数据库不同，可以本地修改该文件，或用脚本参数传入另一份映射文件：

```bash
.venv/bin/python scripts/foundry_object_etl.py --config path/to/local_mapping.yaml --as-of 2026-05-11
.venv/bin/python scripts/rdf_export.py --config path/to/local_mapping.yaml --as-of 2026-05-11
.venv/bin/python scripts/rule_engine.py --mapping path/to/local_mapping.yaml --rules config/decision_models.yaml --as-of 2026-05-11
```

数据库账号、密码和连接地址需要按本机环境自行配置。

## 构建与启动

需要 Java 17 和 Maven 3.9+。如果没有系统 Maven，可以自行安装 Maven，或下载到本地 `tools/` 目录。

```bash
cd enterprise_ontology
python3 -m venv .venv
.venv/bin/pip install -r requirements.txt

cd service
mvn -q test
mvn -q -DskipTests package

cd ..
./start_service.sh
```

访问：

```text
http://localhost:8080/
http://localhost:8080/api/health
http://localhost:8080/api/model-settings
```

## 配置完整性结论

仓库已经包含运行 MVP 所需的非敏感配置、本体文件和样例 RDF 实例。协作者需要自行准备的是本机数据库、MongoDB、Java/Maven/Python 环境，以及自然语言问答所需的模型 API Key。
