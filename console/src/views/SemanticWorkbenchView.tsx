import { ExperimentOutlined, PlayCircleOutlined, SyncOutlined } from '@ant-design/icons'
import {
  Alert,
  Button,
  Card,
  Checkbox,
  Collapse,
  Empty,
  Form,
  Input,
  Modal,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  Typography,
} from 'antd'
import type { ColumnsType } from 'antd/es/table'
import { useEffect, useRef, useState } from 'react'
import { api } from '../api/client'
import type { JsonMap } from '../types'

type WorkbenchSection = 'overview' | 'datasource' | 'mapping' | 'reasoning' | 'query' | 'exports'
type WorkbenchJobKind = 'rdf-preview' | 'rdf-run' | 'inference-preview' | 'inference-run'
type WorkbenchEditKind = 'datasource' | 'mapping' | 'reasoning'

interface SemanticWorkbenchViewProps {
  section: WorkbenchSection
  onNavigate?: (key: string) => void
}

const sectionMeta: Record<WorkbenchSection, { title: string; description: string }> = {
  overview: {
    title: 'OCAP异常处置闭环',
    description: '围绕 AbnormalEvent -> OCAPTriggerRule -> OCAPPlan，验证触发、动作、处置、证据和解释边界。',
  },
  datasource: {
    title: '数据源管理',
    description: '源数据独立于本体模型管理，当前接入本机 MySQL ocap_mock，并保留 JDBC / API 扩展配置。',
  },
  mapping: {
    title: 'Mapping 编辑',
    description: '配置类映射、属性映射、关系映射、IRI 模板、Join 条件、转换策略和 RDF 预览。',
  },
  reasoning: {
    title: 'OCAP链路推理',
    description: '先做触发链物化推理，图谱展示按触发链、动作链、处置证据链和升级责任链裁剪。',
  },
  query: {
    title: '查询与解释',
    description: '自然语言转查询意图和 SPARQL，事实来自 RDF/规则/证据，LLM 只负责编排和解释。',
  },
  exports: {
    title: '标准导出',
    description: '导出 OWL、TTL、SHACL、ABox、Mapping DSL、R2RML 和 RML，兼容 Protégé 与语义网工具链。',
  },
}

export function SemanticWorkbenchView({ section, onNavigate }: SemanticWorkbenchViewProps) {
  const [data, setData] = useState<JsonMap | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const defaultQuestion = ''
  const [jobResult, setJobResult] = useState<JsonMap | null>(null)
  const [editor, setEditor] = useState<{ kind: WorkbenchEditKind; record?: JsonMap } | null>(null)
  const [form] = Form.useForm()
  const requestSeq = useRef(0)

  const meta = sectionMeta[section]

  async function load(nextQuestion = defaultQuestion) {
    const requestId = requestSeq.current + 1
    requestSeq.current = requestId
    setLoading(true)
    setError('')
    try {
      const response = await requestSection(section, nextQuestion)
      if (requestId === requestSeq.current) {
        setData(response)
      }
    } catch (err) {
      if (requestId === requestSeq.current) {
        setError(err instanceof Error ? err.message : '工作台数据加载失败')
      }
    } finally {
      if (requestId === requestSeq.current) {
        setLoading(false)
      }
    }
  }

  async function runJob(kind: WorkbenchJobKind) {
    setLoading(true)
    setError('')
    try {
      const response = kind === 'rdf-preview'
        ? await api.workbenchRdfPreview()
        : kind === 'rdf-run'
          ? await api.runWorkbenchRdfJob()
          : kind === 'inference-preview'
            ? await api.workbenchInferencePreview()
            : await api.runWorkbenchInferenceJob()
      setJobResult(response)
      await load()
    } catch (err) {
      setError(err instanceof Error ? err.message : '工作台作业执行失败')
    } finally {
      setLoading(false)
    }
  }

  function openEditor(kind: WorkbenchEditKind, record?: JsonMap) {
    setEditor({ kind, record })
    form.setFieldsValue(editorValues(kind, record))
  }

  async function saveEditor() {
    if (!editor) return
    setLoading(true)
    setError('')
    try {
      const values = await form.validateFields()
      const payload = payloadForEditor(editor.kind, values) as JsonMap
      const id = text(payload.id || editor.record?.id)
      const response = editor.kind === 'datasource'
        ? await api.saveWorkbenchDataSource(id, payload)
        : editor.kind === 'mapping'
          ? await api.saveWorkbenchMappingRule(id, payload)
          : await api.saveWorkbenchReasoningRule(id, payload)
      setJobResult(response)
      setEditor(null)
      await load()
    } catch (err) {
      setError(err instanceof Error ? err.message : '配置保存失败')
    } finally {
      setLoading(false)
    }
  }

  async function deleteConfig(kind: WorkbenchEditKind, id: string) {
    setLoading(true)
    setError('')
    try {
      const response = kind === 'datasource'
        ? await api.deleteWorkbenchDataSource(id)
        : kind === 'mapping'
          ? await api.deleteWorkbenchMappingRule(id)
          : await api.deleteWorkbenchReasoningRule(id)
      setJobResult(response)
      await load()
    } catch (err) {
      setError(err instanceof Error ? err.message : '配置删除失败')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    setData(null)
    setJobResult(null)
    void load()
  }, [section])

  return (
    <div className={`view-stack ${section === 'query' ? 'trace-product-stack' : ''}`}>
      {section === 'query' ? null : (
        <Card className="workbench-hero">
          <div>
            <Typography.Text className="ontology-kicker">ocap-ontology-modification-plan.md</Typography.Text>
            <Typography.Title level={3}>{meta.title}</Typography.Title>
            <Typography.Paragraph>{meta.description}</Typography.Paragraph>
          </div>
          <Space wrap>
            <Tag color="processing">{String(data?.version || 'workbench')}</Tag>
            <Button onClick={() => load()} loading={loading}>刷新</Button>
          </Space>
        </Card>
      )}

      {error ? <Alert type="error" message={error} showIcon /> : null}
      {jobResult ? <JobResultAlert result={jobResult} /> : null}

      {section === 'overview' ? <OverviewPanel data={data} loading={loading} onNavigate={onNavigate} /> : null}
      {section === 'datasource' ? <DataSourcePanel data={data} loading={loading} onEdit={openEditor} onDelete={deleteConfig} /> : null}
      {section === 'mapping' ? <MappingPanel data={data} loading={loading} onRunJob={runJob} onEdit={openEditor} onDelete={deleteConfig} /> : null}
      {section === 'reasoning' ? <ReasoningPanel data={data} loading={loading} onRunJob={runJob} onEdit={openEditor} onDelete={deleteConfig} /> : null}
      {section === 'query' ? (
        <QueryPanel
          data={data}
          loading={loading}
        />
      ) : null}
      {section === 'exports' ? <ExportsPanel data={data} loading={loading} /> : null}
      <ConfigEditorModal
        editor={editor}
        form={form}
        loading={loading}
        data={data}
        onCancel={() => setEditor(null)}
        onSave={saveEditor}
      />
    </div>
  )
}

function OverviewPanel({ data, loading, onNavigate }: PanelProps) {
  const summary = mapValue(data?.summary)
  const modules = listValue(data?.modules)
  const dataFlow = listValue(data?.dataFlow).map((item) => String(item))
  const method = mapValue(data?.method)
  const quality = mapValue(data?.quality)
  const artifacts = listValue(data?.artifacts) as JsonMap[]
  const defaultChain = mapValue(data?.defaultChain)
  const coreModules = modules
    .filter((item) => ['ontology', 'datasource', 'mapping', 'rdf', 'reasoning', 'query', 'llm'].includes(text(mapValue(item).id)))
    .map((item) => mapValue(item))
  const moduleById = new Map(coreModules.map((item) => [text(item.id), item]))
  const flowModuleIds = ['datasource', 'mapping', 'rdf', 'reasoning', 'query', 'llm']
  const flowRows = dataFlow.map((label, index) => {
    const module = moduleById.get(flowModuleIds[index]) || {}
    return { label, module, moduleId: flowModuleIds[index] || '' }
  })
  const boundaries = listValue(method.boundaries).map(String)
  const standardArtifacts = artifacts.filter((artifact) => ['owl', 'ttl', 'shacl', 'abox'].includes(text(artifact.id)))
  const qualityStatus = text(quality.status || summary.qualityStatus)
  return (
    <div className={`overview-product ${loading ? 'is-loading' : ''}`}>
      <section className="overview-question-panel">
        <div>
          <Typography.Text className="ontology-kicker">最小业务场景</Typography.Text>
          <Typography.Title level={3}>
            {text(defaultChain.source) && text(defaultChain.target)
              ? `${text(defaultChain.source)} 为什么触发 ${text(defaultChain.target)}？`
              : '异常事件为什么触发OCAP计划？'}
          </Typography.Title>
          <Typography.Paragraph>
            {text(summary.businessScenario) || 'AbnormalEvent -> OCAPTriggerRule -> OCAPPlan'}
          </Typography.Paragraph>
        </div>
        <div className="overview-impact-line" aria-label="impact proof">
          <span>{text(defaultChain.sourceLabel || defaultChain.sourceId) || 'AbnormalEvent'}</span>
          <em>{text(defaultChain.firstPredicate) || 'eventViolatesRule'}</em>
          <span>{text(defaultChain.bridgeLabel || defaultChain.bridgeId) || 'OCAPTriggerRule'}</span>
          <em>{text(defaultChain.secondPredicate) || 'ruleHandledByPlan'}</em>
          <span>{text(defaultChain.targetLabel || defaultChain.targetId) || 'OCAPPlan'}</span>
        </div>
        <div className="overview-question-actions">
          <Button type="primary" onClick={() => onNavigate?.('query')}>查看解释</Button>
          <Button onClick={() => onNavigate?.('graph')}>查看图谱</Button>
        </div>
      </section>

      <section className="overview-path-workbench">
        <div className="overview-flow-panel">
          <div className="overview-section-heading">
            <div>
              <Typography.Text className="ontology-kicker">物化语义路线</Typography.Text>
              <Typography.Title level={4}>{text(method.name) || 'materialized-first semantic layer'}</Typography.Title>
            </div>
            {statusTag(qualityStatus)}
          </div>
          <div className="overview-flow-list">
            {flowRows.map((row, index) => (
              <button
                type="button"
                className="overview-flow-row"
                key={`${row.label}-${index}`}
                onClick={() => onNavigate?.(moduleTarget(row.moduleId))}
              >
                <span className="overview-flow-index">{index + 1}</span>
                <div>
                  <strong>{row.label}</strong>
                  <small>{text(row.module.evidence || row.module.label || row.moduleId)}</small>
                </div>
                {statusTag(row.module.status || 'ready')}
              </button>
            ))}
          </div>
        </div>

        <aside className="overview-proof-rail">
          <div className="overview-proof-card">
            <span>显式事实</span>
            <strong>{text(defaultChain.source) || 'source'} {text(defaultChain.firstPredicate) || 'relation'} {text(defaultChain.bridge) || 'bridge'}</strong>
            <small>{'OCAP RDF explicit fact'}</small>
          </div>
          <div className="overview-proof-card">
            <span>显式事实</span>
            <strong>{text(defaultChain.bridge) || 'bridge'} {text(defaultChain.secondPredicate) || 'relation'} {text(defaultChain.target) || 'target'}</strong>
            <small>{'OCAP RDF explicit fact'}</small>
          </div>
          <div className="overview-proof-card inferred">
            <span>推理事实</span>
            <strong>{text(defaultChain.source) || 'source'} {text(defaultChain.predicate) || 'inferred'} {text(defaultChain.target) || 'target'}</strong>
            <small>Rule / source-bridge-target 推出 source-target</small>
          </div>
        </aside>
      </section>

      <section className="overview-governance-strip">
        <div>
          <span>LLM 边界</span>
          <strong>{boundaries.join(' / ') || 'LLM 只做意图、查询生成和解释编排。'}</strong>
        </div>
        <div>
          <span>标准工件</span>
          <strong>{standardArtifacts.map((artifact) => text(artifact.label)).join(' / ') || 'OWL / TTL / SHACL / ABox'}</strong>
        </div>
        <div>
          <span>源配置</span>
          <strong>{compactPath(text(summary.workbenchSource || data?.sourceReport))}</strong>
        </div>
      </section>
    </div>
  )
}

function DataSourcePanel({ data, loading, onEdit, onDelete }: PanelProps) {
  const dataSources = listValue(data?.dataSources) as JsonMap[]
  const [selectedSourceId, setSelectedSourceId] = useState('')
  const selectedSource = dataSources.find((source) => text(source.id) === selectedSourceId) || dataSources[0] || {}
  const columns = listValue(selectedSource.columns).map(String)
  const sampleRows = listValue(selectedSource.sampleRows) as JsonMap[]
  const sampleRow = sampleRows[0] || {}
  const mappingReferences = listValue(selectedSource.mappingReferences) as JsonMap[]
  const relationMappings = mappingReferences.filter((rule) => text(rule.type).includes('relation'))
  const classMappings = mappingReferences.filter((rule) => text(rule.type).includes('class'))
  const stableKeyColumns = columns.filter((column) => column === 'site' || column.endsWith('_no') || column.endsWith('_id'))
  const conversionCount = mappingReferences.reduce((sum, rule) =>
    sum + Number(rule.dictionaryConversionCount || 0) + Number(rule.unitConversionCount || 0), 0)
  const adapters = listValue(data?.supportedAdapters)
  return (
    <Card
      className="source-workbench"
      title="数据源接入工作台"
      loading={loading}
      extra={<Button type="primary" onClick={() => onEdit?.('datasource')}>新增数据源</Button>}
    >
      <div className="source-studio-grid">
        <aside className="source-rail" aria-label="MES data sources">
          {dataSources.map((source) => {
            const isSelected = text(source.id) === text(selectedSource.id)
            return (
              <button
                className={`source-chip ${isSelected ? 'is-selected' : ''}`}
                type="button"
                key={text(source.id)}
                onClick={() => setSelectedSourceId(text(source.id))}
              >
                <span>{text(source.label)}</span>
                <small>{text(source.type)} / {text(source.status)}</small>
              </button>
            )
          })}
        </aside>
        <main className="source-detail-panel">
          {dataSources.length ? (
            <>
              <div className="rule-title-row">
                <div>
                  <Typography.Text className="ontology-kicker">源连接</Typography.Text>
                  <Typography.Title level={4}>{text(selectedSource.label)}</Typography.Title>
                </div>
                <Space>
                  {statusTag(selectedSource.status)}
                  <Button size="small" onClick={() => onEdit?.('datasource', selectedSource)}>编辑</Button>
                  <Popconfirm title="删除这个数据源？" onConfirm={() => onDelete?.('datasource', text(selectedSource.id))}>
                    <Button size="small" danger>删除</Button>
                  </Popconfirm>
                </Space>
              </div>
              <div className="source-contract-strip">
                <section>
                  <span>源契约</span>
                  <strong>{text(selectedSource.connectionTarget || selectedSource.jdbcUrl || selectedSource.productionProfile || selectedSource.samplePath)}</strong>
                  <small>{text(selectedSource.productionProfile)}</small>
                </section>
                <section>
                  <span>稳定业务键</span>
                  <strong>{stableKeyColumns.join(' / ') || '-'}</strong>
                  <small>用于 IRI 模板与 join 条件，不依赖数据库行号。</small>
                </section>
                <section>
                  <span>语义入口</span>
                  <strong>{mappingReferences.length} 条 Mapping 消费</strong>
                  <small>{classMappings.length} 类映射 / {relationMappings.length} 关系映射</small>
                </section>
              </div>
              <div className="source-flow">
                <div className="flow-node">
                  <span>Source</span>
                  <strong>{compactPath(text(selectedSource.connectionTarget || selectedSource.samplePathAbsolute || selectedSource.samplePath))}</strong>
                  <code>{text(selectedSource.id)}</code>
                </div>
                <div className="flow-arrow">{'->'}</div>
                <div className="flow-node">
                  <span>Adapter</span>
                  <strong>{text(selectedSource.type)}</strong>
                  <code>{text(selectedSource.id)}</code>
                </div>
                <div className="flow-arrow">{'->'}</div>
                <div className="flow-node">
                  <span>Production</span>
                  <strong>{text(selectedSource.productionProfile)}</strong>
                  <code>{text(selectedSource.individualId)}</code>
                </div>
              </div>
              <div className="source-columns">
                {columns.map((column) => (
                  <div className="source-column" key={column}>
                    <span>{columnRole(column)}</span>
                    <strong>{column}</strong>
                    <small>{text(sampleRow[column]) || '-'}</small>
                  </div>
                ))}
              </div>
              <div className="source-mapping-lanes">
                <div className="source-section-heading">
                  <Typography.Text className="ontology-kicker">Mapping 消费关系</Typography.Text>
                  <strong>源数据进入语义层的路径</strong>
                </div>
                {mappingReferences.map((rule) => (
                  <div className="source-mapping-row" key={text(rule.id)}>
                    <div className="source-mapping-head">
                      <Tag>{text(rule.type)}</Tag>
                      <strong>{text(rule.label || rule.id)}</strong>
                    </div>
                    <div className="source-mapping-contract">
                      <section>
                        <span>目标语义</span>
                        <code>{text(rule.targetPattern)}</code>
                      </section>
                      <section>
                        <span>{text(rule.joinCondition) ? 'Join 条件' : 'IRI 模板'}</span>
                        <code>{text(rule.joinCondition || rule.iriTemplate)}</code>
                      </section>
                    </div>
                  </div>
                ))}
                {!mappingReferences.length ? <Empty description="这个数据源还没有被 Mapping 使用" /> : null}
              </div>
            </>
          ) : <Empty description="还没有数据源" />}
        </main>
        <aside className="source-readiness-panel">
          <Typography.Text className="ontology-kicker">Mapping 前置条件</Typography.Text>
          <div className="source-readiness-card">
            <span>事实记录</span>
            <strong>{text(selectedSource.rowCount || sampleRows.length || 0)}</strong>
            <small>来自源库查询，用于 RDF 预览和字段口径确认</small>
          </div>
          <div className="source-readiness-card">
            <span>字段身份</span>
            <strong>{stableKeyColumns.join(' / ') || '-'}</strong>
            <small>进入 IRI 模板和 join 条件前需要稳定业务键</small>
          </div>
          <div className="source-readiness-card">
            <span>Mapping 消费</span>
            <strong>{mappingReferences.length}</strong>
            <small>{mappingReferences.map((rule) => text(rule.id)).join(' / ') || '尚未进入语义层'}</small>
          </div>
          <div className="source-readiness-card">
            <span>转换治理</span>
            <strong>{conversionCount} 条</strong>
            <small>字典转换和单位转换必须在 Mapping 层显式声明。</small>
          </div>
          <div className="adapter-list">
            {adapters.map((adapter) => <Tag key={String(adapter)}>{String(adapter)}</Tag>)}
          </div>
          <Alert type="info" showIcon message="产品边界" description={text(data?.reportRequirement)} />
        </aside>
      </div>
    </Card>
  )
}

function MappingPanel({ data, loading, onRunJob, onEdit, onDelete }: PanelProps) {
  const project = mapValue(data?.mappingProject)
  const dataSources = listValue(data?.dataSources) as JsonMap[]
  const rules = listValue(data?.mappingRules) as JsonMap[]
  const preview = listValue(data?.rdfPreview) as JsonMap[]
  const validation = listValue(data?.validation) as JsonMap[]
  const [selectedRuleId, setSelectedRuleId] = useState('')
  const selectedRule = rules.find((rule) => text(rule.id) === selectedRuleId) || rules[0] || {}
  const selectedSource = dataSources.find((source) => text(source.id) === text(selectedRule.dataSourceId)) || {}
  const sourceColumns = listValue(selectedSource.columns).map(String)
  const sourceSample = (listValue(selectedSource.sampleRows) as JsonMap[])[0] || {}
  const transforms = listValue(selectedRule.transforms)
  const dictionaryConversions = listValue(selectedRule.dictionaryConversions)
  const unitConversions = listValue(selectedRule.unitConversions)
  const selectedValidation = validation.find((row) => text(row.ruleId) === text(selectedRule.id)) || {}
  const selectedPreview = preview.filter((row) => {
    const origin = text(row.origin)
    return origin === text(selectedRule.id) || origin === text(selectedRule.type)
  })
  const previewRows = selectedPreview.length ? selectedPreview : preview.slice(0, 5)
  return (
    <Card
      className="mapping-workbench"
      title="数据到语义的 Mapping 工作台"
      loading={loading}
      extra={(
        <Space wrap>
          <Button onClick={() => onEdit?.('mapping')}>新增 Mapping</Button>
          <Button onClick={() => onRunJob?.('rdf-preview')} loading={loading}>预览 RDF</Button>
          <Button type="primary" onClick={() => onRunJob?.('rdf-run')} loading={loading}>运行 RDF 作业</Button>
        </Space>
      )}
    >
      <div className="mapping-brief">
        <div>
          <Typography.Text className="ontology-kicker">Mapping Project</Typography.Text>
          <Typography.Title level={4}>{text(project.label)}</Typography.Title>
          <Typography.Text>{text(project.version || project.id)} / {text(project.ontologyVersion)} / {text(project.materializationGraph)}</Typography.Text>
        </div>
        <Space wrap>{listValue(data?.exportProfiles).map((item) => <Tag key={String(item)}>{String(item)}</Tag>)}</Space>
      </div>
      <div className="mapping-studio-grid">
        <div className="rule-rail" aria-label="Mapping rules">
          {rules.map((rule) => {
            const isSelected = text(rule.id) === text(selectedRule.id)
            return (
              <button
                className={`rule-chip ${isSelected ? 'is-selected' : ''}`}
                type="button"
                key={text(rule.id)}
                onClick={() => setSelectedRuleId(text(rule.id))}
              >
                <span>{text(rule.label)}</span>
                <small>{text(rule.type)} / {text(rule.dataSourceId)}</small>
              </button>
            )
          })}
        </div>
        <div className="mapping-rule-detail">
          {rules.length ? (
            <>
              <div className="rule-title-row">
                <div>
                  <Typography.Text className="ontology-kicker">语义映射</Typography.Text>
                  <Typography.Title level={4}>{text(selectedRule.label)}</Typography.Title>
                </div>
                <Space>
                  {statusTag(selectedRule.type)}
                  <Button size="small" onClick={() => onEdit?.('mapping', selectedRule)}>编辑</Button>
                  <Popconfirm title="删除这条配置？" onConfirm={() => onDelete?.('mapping', text(selectedRule.id))}>
                    <Button size="small" danger>删除</Button>
                  </Popconfirm>
                </Space>
              </div>
              <div className="mapping-contract-grid">
                <section>
                  <span>源结构浏览</span>
                  <strong>{text(selectedSource.label || selectedRule.sourceEntity)}</strong>
                  <div className="mapping-field-strip">
                    {sourceColumns.map((column) => (
                      <code key={column}>{column}: {text(sourceSample[column]) || '-'}</code>
                    ))}
                  </div>
                </section>
                <section>
                  <span>实例 IRI 与 Join</span>
                  <strong>{text(selectedRule.iriTemplate)}</strong>
                  <small>{text(selectedRule.joinCondition || 'class mapping does not require join')}</small>
                </section>
                <section>
                  <span>字典转换</span>
                  <strong>{dictionaryConversions.length} 条口径规则</strong>
                  <ul className="compact-list">{dictionaryConversions.map((item) => <li key={String(item)}>{String(item)}</li>)}</ul>
                </section>
                <section>
                  <span>单位转换</span>
                  <strong>{unitConversions.length} 条单位规则</strong>
                  <ul className="compact-list">{unitConversions.map((item) => <li key={String(item)}>{String(item)}</li>)}</ul>
                </section>
              </div>
              <div className="mapping-flow">
                <div className="flow-node">
                  <span>Source</span>
                  <strong>{text(selectedRule.sourceEntity)}</strong>
                  <code>{text(selectedRule.dataSourceId)} / {text(selectedSource.type)}</code>
                </div>
                <div className="flow-arrow">{'->'}</div>
                <div className="flow-node">
                  <span>IRI</span>
                  <strong>{text(selectedRule.iriTemplate)}</strong>
                  <code>stable business key</code>
                </div>
                <div className="flow-arrow">{'->'}</div>
                <div className="flow-node">
                  <span>Ontology Target</span>
                  <strong>{text(selectedRule.targetPattern)}</strong>
                  <code>{text(selectedRule.joinCondition || 'no join')}</code>
                </div>
              </div>
              <div className="source-query-box">
                <Typography.Text strong>源查询 / API 结构</Typography.Text>
                <pre className="sparql-box">{text(selectedRule.sourceQuery)}</pre>
              </div>
              <div className="evidence-list">
                {transforms.map((item) => (
                  <div className="evidence-row" key={String(item)}>
                    <Tag color="processing">转换</Tag>
                    <Typography.Text>{String(item)}</Typography.Text>
                  </div>
                ))}
              </div>
            </>
          ) : <Empty description="还没有 Mapping 规则" />}
        </div>
        <div className="mapping-proof-panel">
          <Typography.Text className="ontology-kicker">RDF 预演与校验</Typography.Text>
          <div className="validation-strip">
            {statusTag(selectedValidation.status || 'not checked')}
            <Typography.Text>{listValue(selectedValidation.checks).join(' / ') || '选择规则后查看校验结果'}</Typography.Text>
          </div>
          <div className="triple-list">
            {previewRows.map((row) => (
              <div className="triple-row" key={`${text(row.subject)}-${text(row.predicate)}-${text(row.object)}-${text(row.origin)}`}>
                <strong>{text(row.subject)}</strong>
                <span>{text(row.predicate)}</span>
                <strong>{text(row.object)}</strong>
                <Tag>{text(row.origin)}</Tag>
              </div>
            ))}
          </div>
        </div>
      </div>
    </Card>
  )
}

function ReasoningPanel({ data, loading, onRunJob, onEdit, onDelete }: PanelProps) {
  const rules = listValue(data?.reasoningRules) as JsonMap[]
  const previewFacts = listValue(data?.previewFacts) as JsonMap[]
  const previewFact = previewFacts[0] || {}
  const facts = listValue(data?.materializedFacts) as JsonMap[]
  const audit = mapValue(data?.queryTimeAudit)
  const traceability = mapValue(data?.traceability)
  const engineRoadmap = listValue(data?.engineRoadmap)
  const [selectedRuleId, setSelectedRuleId] = useState('')
  const selectedRule = rules.find((rule) => text(rule.id) === selectedRuleId) || rules[0] || {}
  const rulePremises = listValue(selectedRule.premise)
  const ruleConditions = listValue(selectedRule.conditions)
  const ruleTestCases = listValue(selectedRule.testCases)
  const timeWindow = text(selectedRule.timeWindow || traceability.ruleTimeWindow)
  const materializationMode = selectedRule.materialization === false ? 'query-time audit' : 'materialized first'
  return (
    <Card
      className="reasoning-workbench"
      title="OCAP链路规则工作台"
      loading={loading}
      extra={(
        <Space wrap>
          <Button onClick={() => onEdit?.('reasoning')}>新增规则</Button>
          <Button onClick={() => onRunJob?.('inference-preview')} loading={loading}>预览推理</Button>
          <Button type="primary" onClick={() => onRunJob?.('inference-run')} loading={loading}>运行推理作业</Button>
        </Space>
      )}
    >
      <div className="reasoning-studio-grid">
        <div className="rule-rail" aria-label="Reasoning rules">
          {rules.map((rule) => {
            const isSelected = text(rule.id) === text(selectedRule.id)
            return (
              <button
                className={`rule-chip ${isSelected ? 'is-selected' : ''}`}
                type="button"
                key={text(rule.id)}
                onClick={() => setSelectedRuleId(text(rule.id))}
              >
                <span>{text(rule.label)}</span>
                <small>{text(rule.type)} / {text(rule.version)}</small>
              </button>
            )
          })}
        </div>
        <div className="reasoning-proof-main">
          {previewFacts.length ? (
            <>
              <div className="rule-title-row">
                <div>
                  <Typography.Text className="ontology-kicker">推理结论</Typography.Text>
                  <Typography.Title level={4}>
                    {text(previewFact.sourceLabel || previewFact.materialLabel)} 触发 {text(previewFact.targetLabel || previewFact.productLabel)}
                  </Typography.Title>
                </div>
                <Space>
                  {statusTag(selectedRule.status)}
                  <Button size="small" onClick={() => onEdit?.('reasoning', selectedRule)}>编辑</Button>
                  <Popconfirm title="删除这条配置？" onConfirm={() => onDelete?.('reasoning', text(selectedRule.id))}>
                    <Button size="small" danger>删除</Button>
                  </Popconfirm>
                </Space>
              </div>
              <div className="semantic-chain compact">
                <span className="semantic-node">{text(previewFact.source || previewFact.material)}</span>
                <span className="semantic-edge">{text(previewFact.firstPredicate) || 'eventViolatesRule'}</span>
                <span className="semantic-node">{text(previewFact.bridge || previewFact.workOrder)}</span>
                <span className="semantic-edge">{text(previewFact.secondPredicate) || 'ruleHandledByPlan'}</span>
                <span className="semantic-node">{text(previewFact.target || previewFact.product)}</span>
              </div>
              <div className="rule-contract-grid">
                <section>
                  <span>关系链规则</span>
                  <strong>{text(selectedRule.conclusion)}</strong>
                  <ul className="compact-list">{rulePremises.map((item) => <li key={String(item)}>{String(item)}</li>)}</ul>
                </section>
                <section>
                  <span>条件规则</span>
                  <strong>{ruleConditions.length} 个适用条件</strong>
                  <ul className="compact-list">{ruleConditions.map((item) => <li key={String(item)}>{String(item)}</li>)}</ul>
                </section>
                <section>
                  <span>时间窗口</span>
                  <strong>{timeWindow || '-'}</strong>
                  <small>复杂窗口后续交给 Jena Rules / SHACL Rules 或企业图谱引擎。</small>
                </section>
                <section>
                  <span>规则测试</span>
                  <strong>{ruleTestCases.length} 个验证用例</strong>
                  <ul className="compact-list">{ruleTestCases.map((item) => <li key={String(item)}>{String(item)}</li>)}</ul>
                </section>
              </div>
              <div className="proof-stack">
                <div>
                  <Typography.Text className="ontology-kicker">显式前提</Typography.Text>
                  {listValue(previewFact.explicitFacts).map((fact) => (
                    <div className="evidence-row" key={String(fact)}>
                      <Tag color="processing">显式</Tag>
                      <Typography.Text>{String(fact)}</Typography.Text>
                    </div>
                  ))}
                </div>
                <div>
                  <Typography.Text className="ontology-kicker">推理事实</Typography.Text>
                  {facts.map((fact) => (
                    <div className="evidence-row" key={`${text(fact.source || fact.material)}-${text(fact.target || fact.product)}`}>
                      <Tag color="success">推理</Tag>
                      <Typography.Text>{text(fact.sourceLabel || fact.materialLabel)} {predicateFromConclusion(text(selectedRule.conclusion))} {text(fact.targetLabel || fact.productLabel)}</Typography.Text>
                    </div>
                  ))}
                </div>
              </div>
              <Alert type="info" showIcon message="证据路径" description={text(previewFact.evidencePath)} />
            </>
          ) : <Empty description="当前规则没有生成可证明的推理预览" />}
        </div>
        <div className="trace-panel">
          <Typography.Text className="ontology-kicker">版本与查询时审计</Typography.Text>
          <div className="trace-list">
            <div><span>事实来源</span><strong>{statusTag(previewFact.factOrigin)}</strong></div>
            <div><span>规则</span><strong>{text(selectedRule.id)}</strong></div>
            <div><span>启停</span><strong>{statusTag(selectedRule.status)}</strong></div>
            <div><span>本体版本</span><strong>{text(traceability.ontologyVersion)}</strong></div>
            <div><span>Mapping 版本</span><strong>{text(traceability.mappingVersion)}</strong></div>
            <div><span>规则版本</span><strong>{text(traceability.ruleVersion)}</strong></div>
            <div><span>数据范围</span><strong>{text(traceability.dataRange)}</strong></div>
            <div><span>规则模式</span><strong>{materializationMode}</strong></div>
            <div><span>查询审计</span><strong>{text(audit.method)}</strong></div>
            <div><span>审计路径</span><strong>{text(audit.path)}</strong></div>
          </div>
          <div className="engine-roadmap">
            {engineRoadmap.map((item) => <Tag key={String(item)}>{String(item)}</Tag>)}
          </div>
        </div>
      </div>
    </Card>
  )
}

function QueryPanel({ data, loading }: PanelProps) {
  const results = listValue(data?.results) as JsonMap[]
  const explanation = mapValue(data?.explanation)
  const queryPlan = mapValue(data?.queryPlan)
  const recognizedEntities = mapValue(data?.recognizedEntities)
  const factBreakdown = mapValue(data?.factBreakdown)
  const explicitFacts = listValue(factBreakdown.explicitFacts) as JsonMap[]
  const inferredFacts = listValue(factBreakdown.inferredFacts) as JsonMap[]
  const evidencePath = listValue(data?.evidencePath) as JsonMap[]
  const ruleEvidence = mapValue(data?.ruleEvidence)
  const traceability = mapValue(data?.traceability)
  const [sparqlDraft, setSparqlDraft] = useState('')
  const [chainInput, setChainInput] = useState(emptyChainInput())
  const [submittedChainInput, setSubmittedChainInput] = useState(chainInput)
  const [chainResult, setChainResult] = useState<JsonMap | null>(null)
  const [chainLoading, setChainLoading] = useState(false)
  const [chainError, setChainError] = useState('')
  const [lastRunAt, setLastRunAt] = useState('')
  useEffect(() => {
    setSparqlDraft(text(data?.generatedSparql || queryPlan.generatedSparql))
  }, [data?.generatedSparql, queryPlan.generatedSparql])
  useEffect(() => {
    const nextInput = chainInputFromData(data, queryPlan, recognizedEntities, results)
    setChainInput(nextInput)
    void runChain(nextInput)
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [data?.generatedAt])

  async function runChain(nextInput = chainInput) {
    const submittedInput = {
      material: text(nextInput.material).trim(),
      workOrder: text(nextInput.workOrder).trim(),
      product: text(nextInput.product).trim(),
    }
    setSubmittedChainInput(submittedInput)
    setChainLoading(true)
    setChainError('')
    try {
      const response = await api.workbenchReasoningChains(submittedInput)
      setChainResult(response)
      setLastRunAt(new Date().toLocaleTimeString('zh-CN', { hour12: false }))
    } catch (err) {
      setChainResult(null)
      setChainError(err instanceof Error ? err.message : '推理链路运行失败')
    } finally {
      setChainLoading(false)
    }
  }

  const liveProofs = listValue(chainResult?.proofs) as JsonMap[]
  const liveProof = mapValue(liveProofs[0])
  const liveExplanation = mapValue(chainResult?.explanation)
  const liveTraceability = mapValue(chainResult?.traceability)
  const resultInput = chainResult ? submittedChainInput : chainInput
  const liveExplicitFacts = listValue(liveProof.explicitFacts) as JsonMap[]
  const liveInferredFact = mapValue(liveProof.inferredFact)
  const liveInferredFacts = text(liveInferredFact.triple) ? [liveInferredFact] : []
  const hasLiveProof = liveProofs.length > 0
  const hasResult = chainResult ? hasLiveProof : results.length > 0
  const sourceClass = text(queryPlan.sourceClass || liveProof.sourceClass || 'AbnormalEvent')
  const bridgeClass = text(queryPlan.bridgeClass || liveProof.bridgeClass || 'OCAPTriggerRule')
  const targetClass = text(queryPlan.targetClass || liveProof.targetClass || 'OCAPPlan')
  const material = hasLiveProof
    ? text(liveProof.sourceLabel || liveProof.materialLabel)
    : chainResult
      ? inputEntityLabel(resultInput.material, sourceClass, sourceClass)
      : text(recognizedEntities.source || queryPlan.source || inputEntityLabel(resultInput.material, sourceClass, sourceClass))
  const product = hasLiveProof
    ? text(liveProof.targetLabel || liveProof.productLabel)
    : chainResult
      ? inputEntityLabel(resultInput.product, targetClass, targetClass)
      : text(recognizedEntities.target || queryPlan.target || inputEntityLabel(resultInput.product, targetClass, targetClass))
  const workOrder = hasLiveProof
    ? text(liveProof.bridgeLabel || liveProof.workOrderLabel)
    : chainResult
      ? inputEntityLabel(resultInput.workOrder, bridgeClass, bridgeClass)
      : text(results[0]?.bridgeLabel || results[0]?.bridge || inputEntityLabel(resultInput.workOrder, bridgeClass, bridgeClass))
  const answer = text(liveExplanation.answer || explanation.answer) || '输入 source/bridge/target，系统会返回可复核的OCAP链路结论。'
  const factPolicy = text(liveExplanation.factPolicy || explanation.factPolicy || data?.llmBoundary || queryPlan.editablePolicy)
  const displayExplicitFacts = chainResult ? liveExplicitFacts : explicitFacts
  const displayInferredFacts = chainResult ? liveInferredFacts : inferredFacts
  const displayTraceability = Object.keys(liveTraceability).length ? liveTraceability : traceability
  const displayRuleEvidence = mapValue(liveProof.rule || chainResult?.ruleEvidence || ruleEvidence)
  const liveEvidencePath = listValue(liveProof.evidencePath) as JsonMap[]
  const requestedProofSteps = [
        { kind: 'requested', label: material, edge: sourceClass },
        { kind: 'requested', label: workOrder, edge: bridgeClass },
        { kind: 'requested', label: product, edge: targetClass },
        { kind: 'missing', label: '未形成推理边', edge: 'source -> target' },
  ]
  const proofSteps = liveEvidencePath.length
    ? liveEvidencePath
    : chainResult
    ? requestedProofSteps
    : evidencePath.length
    ? evidencePath
    : [
        { kind: 'explicit', label: material, edge: sourceClass },
        { kind: 'explicit', label: product, edge: targetClass },
      ]
  const toolCalls = listValue(data?.toolCalls)
  const currentInputKey = chainInputKey(chainInput)
  const submittedInputKey = chainInputKey(submittedChainInput)
  const isDirty = Boolean(chainResult) && currentInputKey !== submittedInputKey
  const runState = chainLoading ? '运行中' : chainError ? '异常' : isDirty ? '待运行' : hasResult ? '已证明' : chainResult ? '未证明' : '待运行'
  const resultSummary = mapValue(chainResult?.summary)
  const proofCount = Number(resultSummary.matchedProofCount || displayInferredFacts.length || 0)
  const verdictTitle = hasResult ? `${material} 触发 ${product}` : `${material} 暂未证明触发 ${product}`
  const quickCases = chainCasesFromData(data, chainResult, chainInput)

  function applyCase(nextInput: { material: string; workOrder: string; product: string }) {
    setChainInput(nextInput)
    void runChain(nextInput)
  }

  return (
    <div className={`trace-product ${loading ? 'is-loading' : ''}`}>
      <section className="trace-studio-header">
        <div className="trace-panel-heading">
          <Typography.Text className="ontology-kicker">OCAP Proof Studio</Typography.Text>
          <Typography.Title level={3}>OCAP链路推理</Typography.Title>
        </div>
        <div className="trace-header-status">
          <div>
            <span>运行状态</span>
            {statusTag(runState)}
          </div>
          <div>
            <span>证明数</span>
            <strong>{proofCount}</strong>
          </div>
          <div>
            <span>最近运行</span>
            <strong>{lastRunAt || '-'}</strong>
          </div>
        </div>
      </section>

      <section className="trace-command-panel">
        <div className="trace-field-stack">
          <label className="trace-chain-field">
            <span><b>S</b> {sourceClass}</span>
            <Input
              value={chainInput.material}
              onChange={(event) => setChainInput((current) => ({ ...current, material: event.target.value }))}
              placeholder="异常事件编码"
            />
          </label>
          <label className="trace-chain-field">
            <span><b>B</b> {bridgeClass}</span>
            <Input
              value={chainInput.workOrder}
              onChange={(event) => setChainInput((current) => ({ ...current, workOrder: event.target.value }))}
              placeholder="触发规则编码"
            />
          </label>
          <label className="trace-chain-field">
            <span><b>T</b> {targetClass}</span>
            <Input
              value={chainInput.product}
              onChange={(event) => setChainInput((current) => ({ ...current, product: event.target.value }))}
              placeholder="OCAP计划编码"
            />
          </label>
        </div>
        <Button
          type="primary"
          icon={chainLoading ? <SyncOutlined spin /> : <PlayCircleOutlined />}
          loading={chainLoading}
          onClick={() => void runChain()}
        >
          运行推理链路
        </Button>
        {isDirty ? <div className="trace-stale-note">输入已改变，当前结论仍是上一次运行结果。</div> : null}
        {chainError ? <Alert type="error" showIcon message={chainError} /> : null}
      </section>

      <section className="trace-case-strip">
        <span>可验证链路</span>
        {quickCases.length ? quickCases.map((item) => (
          <button type="button" key={`${item.material}-${item.workOrder}-${item.product}`} onClick={() => applyCase(item)}>
            <ExperimentOutlined />
            <strong>{item.label}</strong>
            <small>{item.material} / {item.workOrder} / {item.product}</small>
          </button>
        )) : <small>当前源数据还没有形成可验证链路</small>}
      </section>

      <section className="trace-workbench">
        <main className="trace-proof-console">
          <div className="trace-console-toolbar">
            <div>
              <Typography.Text className="ontology-kicker">Live Proof</Typography.Text>
              <strong>{'source-bridge + bridge-target => source-target'}</strong>
            </div>
            <div className="trace-console-stats">
              <span>{proofCount} 条证明</span>
              <span>{text(displayTraceability.executionMode) || 'live-chain-proof'}</span>
            </div>
          </div>
          <div className={`trace-verdict ${hasResult ? 'proved' : 'unproved'} ${isDirty ? 'is-stale' : ''}`}>
            <span>{hasResult ? '结论成立' : '结论未成立'}</span>
            <Typography.Title level={3}>{verdictTitle}</Typography.Title>
            <p>{answer}</p>
          </div>
          <div className="trace-impact-chain trace-canvas" aria-label="impact chain">
            <span>{sourceClass}<br /><strong>{material}</strong></span>
            <em>violates</em>
            <span>{bridgeClass}<br /><strong>{workOrder}</strong></span>
            <em>handled by</em>
            <span>{targetClass}<br /><strong>{product}</strong></span>
          </div>
          {factPolicy ? <p className="trace-policy-note">{factPolicy}</p> : null}
        </main>

        <aside className="trace-rule-panel">
          <div className="trace-panel-heading">
            <Typography.Text className="ontology-kicker">Inspector</Typography.Text>
            <Typography.Title level={4}>规则与边界</Typography.Title>
          </div>
          <div>
            <span>规则</span>
            <strong>{text(displayRuleEvidence.label || displayRuleEvidence.ruleLabel || displayRuleEvidence.id || displayRuleEvidence.ruleId) || '推理规则'}</strong>
          </div>
          <div>
            <span>边界</span>
            <strong>只有 source-bridge 与 bridge-target 显式事实同时成立，才推出 source-target</strong>
          </div>
          <div>
            <span>事实来源</span>
            <strong>{chainResult ? '当前源数据 + Mapping + Rule' : text(queryPlan.executionTarget || 'RDF4J materialized facts')}</strong>
          </div>
          <div>
            <span>推理模式</span>
            <strong>物化优先 + 查询时证明</strong>
          </div>
        </aside>
      </section>

      <section className="trace-proof-section">
        <div className="trace-section-title">
          <div>
            <Typography.Text className="ontology-kicker">证据链</Typography.Text>
            <Typography.Title level={4}>每一步都能落到事实或规则</Typography.Title>
          </div>
          <Tag color={hasResult ? 'success' : 'default'}>
            {displayExplicitFacts.length} 显式 / {displayInferredFacts.length} 推理
          </Tag>
        </div>
        <div className="trace-proof-path">
          {proofSteps.map((step, index) => (
            <div className={`trace-proof-step ${text(step.kind)}`} key={`${text(step.label)}-${index}`}>
              <span>{index + 1}</span>
              <strong>{text(step.label)}</strong>
              <small>{text(step.edge)}</small>
            </div>
          ))}
        </div>
        <div className="trace-fact-list">
          {[...displayExplicitFacts, ...displayInferredFacts].map((fact, index) => (
            <div className={`trace-fact-row ${text(fact.origin)}`} key={`${text(fact.triple)}-${index}`}>
              <Tag color={text(fact.origin) === 'inferred' ? 'success' : 'processing'}>
                {text(fact.origin) === 'inferred' ? '推理' : '显式'}
              </Tag>
              <strong>{text(fact.triple)}</strong>
              <span>{text(fact.source)}</span>
            </div>
          ))}
          {!displayExplicitFacts.length && !displayInferredFacts.length ? (
            <div className="trace-no-facts">
              <strong>暂无可证明事实</strong>
              <span>当前 A/B/C 没有形成可展示的显式事实或推理事实。</span>
            </div>
          ) : null}
        </div>
      </section>

      <section className="trace-version-strip">
        <div><small>Ontology</small><strong>{text(displayTraceability.ontologyVersion) || '-'}</strong></div>
        <div><small>Mapping</small><strong>{text(displayTraceability.mappingVersion) || '-'}</strong></div>
        <div><small>Rule</small><strong>{text(displayTraceability.ruleVersion) || '-'}</strong></div>
        <div><small>RDF Job</small><strong>{text(displayTraceability.rdfJobId) || '-'}</strong></div>
      </section>

      <Collapse
        className="trace-technical-collapse"
        bordered={false}
        items={[
          {
            key: 'sparql',
            label: '展开调试信息：SPARQL 与工具调用',
            children: (
              <div className="trace-technical-grid">
                <Input.TextArea
                  className="sparql-editor"
                  value={sparqlDraft}
                  rows={12}
                  onChange={(event) => setSparqlDraft(event.target.value)}
                />
                <div className="trace-tool-list">
                  {toolCalls.map((item, index) => (
                    <div key={`${String(item)}-${index}`}>
                      <span>{index + 1}</span>
                      <strong>{String(item)}</strong>
                    </div>
                  ))}
                </div>
              </div>
            ),
          },
          {
            key: 'rule',
            label: '展开调试信息：推理规则',
            children: (
              <div className="trace-rule-detail">
                <div>
                  <span>规则</span>
                  <strong>{text(displayRuleEvidence.label || displayRuleEvidence.ruleLabel || displayRuleEvidence.id || displayRuleEvidence.ruleId)}</strong>
                </div>
                <div>
                  <span>结论</span>
                  <strong>{text(displayRuleEvidence.conclusion)}</strong>
                </div>
                <div>
                  <span>前提</span>
                  <strong>{listValue(displayRuleEvidence.premise).join(' + ') || '-'}</strong>
                </div>
                <div>
                  <span>时间窗口</span>
                  <strong>{text(displayRuleEvidence.timeWindow) || '-'}</strong>
                </div>
              </div>
            ),
          },
        ]}
      />
    </div>
  )
}

function chainInputFromData(
  data: JsonMap | null,
  queryPlan: JsonMap,
  recognizedEntities: JsonMap,
  results: JsonMap[],
) {
  const defaultChain = mapValue(data?.defaultChain)
  const firstResult = results[0] || {}
  return {
    material: text(defaultChain.source || defaultChain.material) || shortCode(text(recognizedEntities.source || queryPlan.source || firstResult.source || firstResult.material), text(queryPlan.sourceClass || 'AbnormalEvent')),
    workOrder: text(defaultChain.bridge || defaultChain.workOrder) || shortCode(text(firstResult.bridge || firstResult.workOrder), text(queryPlan.bridgeClass || 'OCAPTriggerRule')),
    product: text(defaultChain.target || defaultChain.product) || shortCode(text(recognizedEntities.target || queryPlan.target || firstResult.target || firstResult.product), text(queryPlan.targetClass || 'OCAPPlan')),
  }
}

function emptyChainInput() {
  return { material: '', workOrder: '', product: '' }
}

function chainCasesFromData(data: JsonMap | null, chainResult: JsonMap | null, chainInput: { material: string; workOrder: string; product: string }) {
  const configuredCases = listValue(data?.chainCases).map((item) => mapValue(item))
  if (configuredCases.length) {
    return configuredCases.map((item, index) => ({
      label: text(item.label) || `链路 ${index + 1}`,
      material: text(item.source || item.material),
      workOrder: text(item.bridge || item.workOrder),
      product: text(item.target || item.product),
    })).filter((item) => item.material || item.workOrder || item.product)
  }
  const proofs = listValue(chainResult?.proofs).map((item) => mapValue(item))
  if (proofs.length) {
    return proofs.map((proof, index) => ({
      label: `链路 ${index + 1}`,
      material: text(proof.sourceCode || proof.materialCode || proof.source || proof.material),
      workOrder: text(proof.bridgeCode || proof.workOrderCode || proof.bridge || proof.workOrder),
      product: text(proof.targetCode || proof.productCode || proof.target || proof.product),
    }))
  }
  return chainInput.material || chainInput.workOrder || chainInput.product
    ? [{ label: '当前输入', ...chainInput }]
    : []
}

function shortCode(value: string, prefix: string) {
  const token = value.trim()
  if (!token || token === 'any') return ''
  if (token.startsWith(prefix)) return token.slice(prefix.length) || token
  const compact = token.replace(/[^A-Za-z0-9]/g, '')
  return compact.startsWith(prefix) ? compact.slice(prefix.length) || compact : compact
}

function chainInputKey(value: { material?: string; workOrder?: string; product?: string }) {
  return [value.material, value.workOrder, value.product].map((item) => text(item).trim().toUpperCase()).join('|')
}

function predicateFromConclusion(value: string) {
  const parts = value.trim().split(/\s+/)
  return parts.length >= 3 ? parts[1] : 'inferred'
}

function inputEntityLabel(value: string, label: string, prefix: string) {
  const raw = text(value).trim()
  if (!raw || raw === 'any') return 'any'
  return `${label} ${shortCode(raw, prefix) || raw}`
}

function ExportsPanel({ data, loading }: PanelProps) {
  const artifacts = listValue(data?.artifacts) as JsonMap[]
  const mappingArtifacts = listValue(data?.mappingArtifacts) as JsonMap[]
  const standardTargets = listValue(data?.standardTargets)
  const primaryArtifacts = artifacts.filter((artifact) => ['owl', 'ttl', 'shacl', 'abox'].includes(text(artifact.id)))
  const supportArtifacts = artifacts.filter((artifact) => !['owl', 'ttl', 'shacl', 'abox'].includes(text(artifact.id)))
  const qualityArtifact = supportArtifacts.find((artifact) => text(artifact.id) === 'quality')
  return (
    <Card className="export-workbench" title="语义交付包" loading={loading}>
      <div className="export-release-grid">
        <section className="export-release-brief">
          <Typography.Text className="ontology-kicker">Release Manifest</Typography.Text>
          <Typography.Title level={4}>晶圆厂 MES OCAP 语义层 v1</Typography.Title>
          <Typography.Paragraph>
            交付可被专家审查、工具链加载、RDF 作业复现的 OCAP 标准工件；LLM 不在这里生成事实，只消费这些可验证资产。
          </Typography.Paragraph>
          <div className="release-route">
            <span>Domain YAML</span>
            <em>{'->'}</em>
            <span>OWL / TTL / SHACL</span>
            <em>{'->'}</em>
            <span>ABox + Mapping 标准</span>
          </div>
          <div className="release-check-list">
            <div>
              <span>兼容审查</span>
              <strong>{text(data?.protegeCompatibility)}</strong>
            </div>
            <div>
              <span>质量报告</span>
              <strong>{text(qualityArtifact?.exists) === 'false' ? 'missing' : 'ready'}</strong>
            </div>
            <div>
              <span>交付目标</span>
              <strong>{standardTargets.length}</strong>
            </div>
          </div>
        </section>

        <section className="export-standard-panel">
          <div className="export-panel-heading">
            <div>
              <Typography.Text className="ontology-kicker">标准工件</Typography.Text>
              <Typography.Title level={4}>Protégé / RDF / SHACL 可审查包</Typography.Title>
            </div>
            {statusTag(primaryArtifacts.every((artifact) => artifact.exists !== false) ? 'ready' : 'missing')}
          </div>
          <div className="release-manifest-list">
            {primaryArtifacts.map((artifact) => (
              <ExportArtifactRow
                artifact={artifact}
                key={text(artifact.id)}
                kind={artifactKind(text(artifact.id))}
                href={text(artifact.exportUrl)}
              />
            ))}
          </div>
        </section>

        <section className="export-mapping-panel">
          <div className="export-panel-heading">
            <div>
              <Typography.Text className="ontology-kicker">Mapping 标准</Typography.Text>
              <Typography.Title level={4}>DSL / R2RML / RML</Typography.Title>
            </div>
          </div>
          <div className="release-manifest-list mapping">
            {mappingArtifacts.map((artifact) => (
              <ExportArtifactRow
                artifact={artifact}
                key={text(artifact.id)}
                kind={text(artifact.format)}
                href={text(artifact.downloadUrl)}
                previewHref={text(artifact.previewUrl)}
              />
            ))}
          </div>
        </section>
      </div>
      <div className="export-boundary-strip">
        <div>
          <span>Protégé 兼容</span>
          <strong>{text(data?.protegeCompatibility)}</strong>
        </div>
        <div>
          <span>事实边界</span>
          <strong>OWL/TTL/SHACL 定义 OCAP 语义模型；ABox 承载业务事实与物化推理事实；Mapping 工件定义数据如何进入语义层。</strong>
        </div>
        <div>
          <span>辅助工件</span>
          <strong>{supportArtifacts.map((artifact) => text(artifact.label)).join(' / ') || '-'}</strong>
        </div>
      </div>
    </Card>
  )
}

function ExportArtifactRow({
  artifact,
  kind,
  href,
  previewHref,
}: {
  artifact: JsonMap
  kind: string
  href: string
  previewHref?: string
}) {
  const exists = artifact.exists !== false
  return (
    <div className={`release-artifact-row ${exists ? '' : 'is-missing'}`}>
      <Tag>{kind || 'Artifact'}</Tag>
      <div>
        <strong>{text(artifact.label || artifact.artifact || artifact.id)}</strong>
        <small>{text(artifact.description) || compactPath(text(artifact.path))}</small>
      </div>
      <Space>
        {statusTag(exists ? 'ready' : 'missing')}
        {previewHref ? <a href={previewHref} target="_blank" rel="noreferrer">预览</a> : null}
        {href ? <a href={href}>下载</a> : null}
      </Space>
    </div>
  )
}

async function requestSection(section: WorkbenchSection, question: string) {
  switch (section) {
    case 'overview':
      return api.workbenchOverview()
    case 'datasource':
      return api.workbenchDataSources()
    case 'mapping':
      return api.workbenchMappings()
    case 'reasoning':
      return api.workbenchReasoning()
    case 'query':
      return api.workbenchQuery(question)
    case 'exports':
      return api.workbenchExports()
  }
}

function evidenceKind(value: unknown) {
  const item = text(value)
  if (item.startsWith('显式事实')) return '显式'
  if (item.startsWith('推理事实')) return '推理'
  if (item.startsWith('规则')) return '规则'
  if (item.startsWith('证据路径')) return '路径'
  return '证据'
}

function artifactKind(id: string) {
  if (id === 'owl') return 'OWL'
  if (id === 'ttl') return 'RDF'
  if (id === 'shacl') return 'SHACL'
  if (id === 'abox') return 'ABox'
  if (id === 'domain') return 'Domain'
  return 'Artifact'
}

function columnRole(column: string) {
  if (column === 'site') return 'site key'
  if (column.endsWith('_no') || column.endsWith('_id')) return 'business key'
  if (column.includes('time')) return 'time'
  if (column === 'quantity') return 'quantity'
  if (column === 'uom') return 'unit'
  if (column === 'status') return 'status'
  return 'field'
}

function compactPath(value: string) {
  if (!value) return '-'
  const parts = value.split('/')
  return parts.length > 3 ? parts.slice(-3).join('/') : value
}

function evidenceColor(value: unknown) {
  const kind = evidenceKind(value)
  if (kind === '显式') return 'processing'
  if (kind === '推理') return 'success'
  if (kind === '规则') return 'warning'
  return 'default'
}

function columnsFromRows(rows: JsonMap[]): ColumnsType<JsonMap> {
  if (!rows.length) return []
  return Object.keys(rows[0]).map((key) => ({ title: key, dataIndex: key }))
}

function statusTag(value: unknown) {
  const textValue = text(value)
  const color = textValue.includes('pass') || textValue.includes('completed') || textValue.includes('enabled') || textValue.includes('connected') || textValue.includes('已证明')
    ? 'success'
    : textValue.includes('fail') || textValue.includes('未证明')
      ? 'error'
      : 'processing'
  return <Tag color={color}>{textValue || '-'}</Tag>
}

function JobResultAlert({ result }: { result: JsonMap }) {
  const summary = mapValue(result.summary)
  const mode = text(result.mode)
  const status = text(result.status || 'ready')
  const details = Object.entries(summary)
    .map(([key, value]) => `${key}: ${text(value)}`)
    .join(' / ')
  return (
    <Alert
      type={status === 'completed' || mode.includes('preview') ? 'success' : 'info'}
      showIcon
      message={`作业结果：${mode || status}`}
      description={details || text(result.outputPath)}
    />
  )
}

function RowActions({
  kind,
  row,
  onEdit,
  onDelete,
}: {
  kind: WorkbenchEditKind
  row: JsonMap
  onEdit?: (kind: WorkbenchEditKind, row?: JsonMap) => void
  onDelete?: (kind: WorkbenchEditKind, id: string) => void
}) {
  const id = text(row.id)
  return (
    <Space>
      <Button size="small" onClick={() => onEdit?.(kind, row)}>编辑</Button>
      <Popconfirm title="删除这条配置？" onConfirm={() => onDelete?.(kind, id)}>
        <Button size="small" danger>删除</Button>
      </Popconfirm>
    </Space>
  )
}

function ConfigEditorModal({
  editor,
  form,
  loading,
  onCancel,
  onSave,
}: {
  editor: { kind: WorkbenchEditKind; record?: JsonMap } | null
  form: any
  loading: boolean
  data: JsonMap | null
  onCancel: () => void
  onSave: () => void
}) {
  const kind = editor?.kind
  return (
    <Modal
      title={editorTitle(kind, editor?.record)}
      open={Boolean(editor)}
      onCancel={onCancel}
      onOk={onSave}
      confirmLoading={loading}
      width={760}
      destroyOnHidden
    >
      <Form form={form} layout="vertical">
        {kind === 'datasource' ? <DataSourceFields /> : null}
        {kind === 'mapping' ? <MappingFields /> : null}
        {kind === 'reasoning' ? <ReasoningFields /> : null}
      </Form>
    </Modal>
  )
}

function DataSourceFields() {
  return (
    <>
      <Form.Item name="id" label="数据源 ID" rules={[{ required: true }]}>
        <Input placeholder="source_table_or_api" />
      </Form.Item>
      <Form.Item name="individualId" label="本体个体 ID">
        <Input placeholder="DataSourceOcapAbnormalEvent" />
      </Form.Item>
      <Form.Item name="label" label="名称" rules={[{ required: true }]}>
        <Input placeholder="OCAP Case Bundle" />
      </Form.Item>
      <Form.Item name="type" label="类型" rules={[{ required: true }]}>
        <Select options={['MySQL/JDBC', 'JDBC', 'REST API', 'Kafka', 'CSV'].map((value) => ({ value, label: value }))} />
      </Form.Item>
      <Form.Item name="jdbcUrl" label="JDBC URL">
        <Input placeholder="jdbc:mysql://localhost:3306/ocap_mock" />
      </Form.Item>
      <Form.Item name="username" label="用户名">
        <Input placeholder="root" />
      </Form.Item>
      <Form.Item name="password" label="密码">
        <Input.Password placeholder="留空表示无密码" />
      </Form.Item>
      <Form.Item name="samplePath" label="文件路径">
        <Input placeholder="仅文件型数据源需要填写" />
      </Form.Item>
      <Form.Item name="productionProfile" label="生产配置">
        <Input placeholder="jdbc:mysql://localhost:3306/ocap_mock" />
      </Form.Item>
      <Form.Item name="sourceQuery" label="源查询">
        <Input.TextArea rows={5} placeholder="SELECT ... FROM ocap_cases ..." />
      </Form.Item>
      <Form.Item name="status" label="状态">
        <Input placeholder="connected" />
      </Form.Item>
      <Form.Item name="columns" label="字段列表">
        <Input.TextArea rows={3} placeholder="site&#10;wo_no&#10;start_time" />
      </Form.Item>
    </>
  )
}

function MappingFields() {
  return (
    <>
      <Form.Item name="id" label="Mapping ID" rules={[{ required: true }]}>
        <Input placeholder="MappingRelationRule" />
      </Form.Item>
      <Form.Item name="label" label="名称" rules={[{ required: true }]}>
        <Input placeholder="投料关系映射" />
      </Form.Item>
      <Form.Item name="type" label="类型" rules={[{ required: true }]}>
        <Select options={['class-mapping', 'property-mapping', 'relation-mapping'].map((value) => ({ value, label: value }))} />
      </Form.Item>
      <Form.Item name="dataSourceId" label="数据源 ID" rules={[{ required: true }]}>
        <Input placeholder="source_entity" />
      </Form.Item>
      <Form.Item name="sourceEntity" label="源实体" rules={[{ required: true }]}>
        <Input placeholder="source_entity" />
      </Form.Item>
      <Form.Item name="sourceQuery" label="源查询" rules={[{ required: true }]}>
        <Input.TextArea rows={2} />
      </Form.Item>
      <Form.Item name="iriTemplate" label="IRI 模板" rules={[{ required: true }]}>
        <Input />
      </Form.Item>
      <Form.Item name="targetPattern" label="目标模式" rules={[{ required: true }]}>
        <Input.TextArea rows={2} />
      </Form.Item>
      <Form.Item name="joinCondition" label="Join 条件">
        <Input />
      </Form.Item>
      <Form.Item name="transforms" label="转换策略">
        <Input.TextArea rows={3} />
      </Form.Item>
      <Form.Item name="dictionaryConversions" label="字典转换" rules={[{ required: true }]}>
        <Input.TextArea rows={3} placeholder="uom: KG, kg, kilogram -> kg" />
      </Form.Item>
      <Form.Item name="unitConversions" label="单位转换" rules={[{ required: true }]}>
        <Input.TextArea rows={3} placeholder="quantity: convert g to kg when source uom is gram" />
      </Form.Item>
    </>
  )
}

function ReasoningFields() {
  return (
    <>
      <Form.Item name="id" label="规则 ID" rules={[{ required: true }]}>
        <Input placeholder="RuleRelationChain" />
      </Form.Item>
      <Form.Item name="label" label="名称" rules={[{ required: true }]}>
        <Input placeholder="关系链推理规则" />
      </Form.Item>
      <Form.Item name="type" label="类型" rules={[{ required: true }]}>
        <Select options={['fixed-relation-chain', 'SPARQL property path', 'Jena Rule', 'SHACL Rule'].map((value) => ({ value, label: value }))} />
      </Form.Item>
      <Form.Item name="status" label="状态">
        <Select options={['enabled', 'disabled', 'draft'].map((value) => ({ value, label: value }))} />
      </Form.Item>
      <Form.Item name="version" label="版本">
        <Input placeholder="v1" />
      </Form.Item>
      <Form.Item name="premise" label="前提">
        <Input.TextArea rows={3} />
      </Form.Item>
      <Form.Item name="conditions" label="条件规则" rules={[{ required: true }]}>
        <Input.TextArea rows={3} placeholder="AbnormalEvent must have event_id and severity" />
      </Form.Item>
      <Form.Item name="timeWindow" label="时间窗口" rules={[{ required: true }]}>
        <Input.TextArea rows={2} placeholder="same work order; output after feeding" />
      </Form.Item>
      <Form.Item name="testCases" label="规则验证用例" rules={[{ required: true }]}>
        <Input.TextArea rows={3} placeholder="A + B + C => SourceClass inferredPredicate TargetClass" />
      </Form.Item>
      <Form.Item name="conclusion" label="结论" rules={[{ required: true }]}>
        <Input placeholder="SourceClass inferredPredicate TargetClass" />
      </Form.Item>
      <Form.Item name="sparqlPath" label="SPARQL Path">
        <Input />
      </Form.Item>
      <Form.Item name="materialization" valuePropName="checked">
        <Checkbox>物化推理结果</Checkbox>
      </Form.Item>
    </>
  )
}

function editorTitle(kind?: WorkbenchEditKind, record?: JsonMap) {
  const action = record ? '编辑' : '新增'
  if (kind === 'datasource') return `${action}数据源`
  if (kind === 'mapping') return `${action}Mapping规则`
  if (kind === 'reasoning') return `${action}推理规则`
  return '编辑配置'
}

function editorValues(kind: WorkbenchEditKind, record?: JsonMap) {
  const row = record || {}
  if (kind === 'datasource') {
    return {
      ...row,
      columns: listValue(row.columns).join('\n'),
    }
  }
  if (kind === 'mapping') {
    return {
      ...row,
      transforms: listValue(row.transforms).join('\n'),
      dictionaryConversions: listValue(row.dictionaryConversions).join('\n'),
      unitConversions: listValue(row.unitConversions).join('\n'),
    }
  }
  return {
    ...row,
    premise: listValue(row.premise).join('\n'),
    conditions: listValue(row.conditions).join('\n'),
    testCases: listValue(row.testCases).join('\n'),
    materialization: row.materialization !== false,
  }
}

function payloadForEditor(kind: WorkbenchEditKind, values: JsonMap) {
  if (kind === 'datasource') {
    return {
      ...values,
      columns: splitLines(values.columns),
    }
  }
  if (kind === 'mapping') {
    return {
      ...values,
      transforms: splitLines(values.transforms),
      dictionaryConversions: splitLines(values.dictionaryConversions),
      unitConversions: splitLines(values.unitConversions),
    }
  }
  return {
    ...values,
    premise: splitLines(values.premise),
    conditions: splitLines(values.conditions),
    testCases: splitLines(values.testCases),
    materialization: Boolean(values.materialization),
  }
}

function splitLines(value: unknown) {
  return text(value)
    .split(/[\n,]/)
    .map((item) => item.trim())
    .filter(Boolean)
}

function moduleTarget(moduleId: string) {
  if (moduleId === 'ontology') return 'model'
  if (moduleId === 'datasource') return 'datasource'
  if (moduleId === 'mapping' || moduleId === 'rdf') return 'mapping'
  if (moduleId === 'reasoning') return 'reasoning'
  if (moduleId === 'query' || moduleId === 'llm') return 'query'
  if (moduleId === 'export') return 'exports'
  return 'overview'
}

interface PanelProps {
  data: JsonMap | null
  loading: boolean
  onRunJob?: (kind: WorkbenchJobKind) => void
  onEdit?: (kind: WorkbenchEditKind, row?: JsonMap) => void
  onDelete?: (kind: WorkbenchEditKind, id: string) => void
  onNavigate?: (key: string) => void
}

function listValue(value: unknown): unknown[] {
  return Array.isArray(value) ? value : []
}

function mapValue(value: unknown): JsonMap {
  return value && typeof value === 'object' && !Array.isArray(value) ? value as JsonMap : {}
}

function text(value: unknown): string {
  if (value === null || value === undefined) return ''
  return String(value)
}
