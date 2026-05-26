import { BranchesOutlined, CheckCircleOutlined, DatabaseOutlined, ExperimentOutlined, PlusOutlined, TableOutlined } from '@ant-design/icons'
import { Alert, Button, Drawer, Form, Input, InputNumber, Space, Table, Tag, Typography, message } from 'antd'
import { useEffect, useState } from 'react'
import { api } from '../api/client'
import type {
  DataSource,
  JsonMap,
  OntologyObjectCandidate,
  OntologyRelationCandidate,
  OntologySuggestion,
  SourceTable,
  TableProfile,
  TableSample,
  TableSchema,
  Workspace,
} from '../types'
import { propertyTypeFromColumn, workspaceIsEditable } from '../utils/model'

interface DataSourceViewProps {
  workspace: Workspace | null
  sources: DataSource[]
  selectedSource: DataSource | null
  onSelectSource: (id: string) => void
  onRefreshSources: () => Promise<unknown>
  onRefreshWorkspaces: () => Promise<unknown>
  onNavigate: (key: string) => void
}

export function DataSourceView({
  workspace,
  sources,
  selectedSource,
  onSelectSource,
  onRefreshSources,
  onRefreshWorkspaces,
  onNavigate,
}: DataSourceViewProps) {
  const [form] = Form.useForm()
  const [tables, setTables] = useState<SourceTable[]>([])
  const [selectedTable, setSelectedTable] = useState<string>('')
  const [schema, setSchema] = useState<TableSchema | null>(null)
  const [profile, setProfile] = useState<TableProfile | null>(null)
  const [sample, setSample] = useState<TableSample | null>(null)
  const [ontologySuggestion, setOntologySuggestion] = useState<OntologySuggestion | null>(null)
  const [selectedObjectIds, setSelectedObjectIds] = useState<string[]>([])
  const [selectedRelationIds, setSelectedRelationIds] = useState<string[]>([])
  const [suggestionOpen, setSuggestionOpen] = useState(false)
  const [busy, setBusy] = useState('')
  const editable = workspaceIsEditable(workspace)

  useEffect(() => {
    form.setFieldsValue({
      id: selectedSource?.id || '',
      displayName: selectedSource?.displayName || '',
      type: selectedSource?.type || 'mysql',
      workspaceId: selectedSource?.workspaceId || workspace?.id || '',
      host: selectedSource?.host || 'localhost',
      port: selectedSource?.port || 3306,
      database: selectedSource?.database || '',
      user: selectedSource?.user || 'root',
      jdbcUrl: selectedSource?.jdbcUrlConfigured ? '已保存自定义 JDBC URL，留空沿用' : '',
      description: selectedSource?.description || '',
    })
  }, [form, selectedSource, workspace?.id])

  async function saveDataSource(values: JsonMap) {
    setBusy('save-source')
    try {
      const payload = { ...values }
      if (!payload.password) delete payload.password
      if (typeof payload.jdbcUrl === 'string' && payload.jdbcUrl.startsWith('已保存')) delete payload.jdbcUrl
      const saved = await api.saveDataSource(payload as Partial<DataSource>)
      message.success(`已保存数据源 ${saved.displayName || saved.id}`)
      await onRefreshSources()
      onSelectSource(saved.id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '保存数据源失败')
    } finally {
      setBusy('')
    }
  }

  async function testConnection() {
    if (!selectedSource) return
    setBusy('test-source')
    try {
      const result = await api.testDataSource(selectedSource.id)
      message[result.status === 'ok' ? 'success' : 'warning'](String(result.message || result.status || '测试完成'))
    } catch (error) {
      message.error(error instanceof Error ? error.message : '测试连接失败')
    } finally {
      setBusy('')
    }
  }

  async function loadTables() {
    if (!selectedSource) return
    setBusy('load-tables')
    try {
      const result = await api.tables(selectedSource.id)
      setTables(result.tables || [])
    } catch (error) {
      message.error(error instanceof Error ? error.message : '读取源表失败')
    } finally {
      setBusy('')
    }
  }

  async function selectTable(table: string) {
    if (!selectedSource) return
    setSelectedTable(table)
    setProfile(null)
    setBusy('load-table-detail')
    try {
      const [nextSchema, nextSample] = await Promise.all([
        api.tableSchema(selectedSource.id, table),
        api.tableSample(selectedSource.id, table, 20),
      ])
      setSchema(nextSchema)
      setSample(nextSample)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '读取源表详情失败')
    } finally {
      setBusy('')
    }
  }

  async function loadProfile() {
    if (!selectedSource || !selectedTable) return
    setBusy('profile')
    try {
      setProfile(await api.tableProfile(selectedSource.id, selectedTable))
    } catch (error) {
      message.error(error instanceof Error ? error.message : '字段画像失败')
    } finally {
      setBusy('')
    }
  }

  async function generateObject() {
    if (!workspace || !selectedSource || !selectedTable) return
    if (!editable) {
      message.warning('请选择可编辑的草稿业务域。')
      return
    }
    const primaryKey =
      profile?.primaryKeyCandidates?.[0] ||
      schema?.columns.find((column) => column.key === 'PRI')?.name ||
      schema?.columns[0]?.name ||
      ''
    setBusy('generate-object')
    try {
      await api.createObjectFromTable(workspace.id, {
        dataSourceId: selectedSource.id,
        table: selectedTable,
        primaryKey,
      })
      message.success(`已从 ${selectedTable} 生成对象模型草稿`)
      await onRefreshWorkspaces()
      onNavigate('model')
    } catch (error) {
      message.error(error instanceof Error ? error.message : '生成对象模型失败')
    } finally {
      setBusy('')
    }
  }

  async function generateOntologySuggestions() {
    if (!workspace || !selectedSource) return
    if (!editable) {
      message.warning('请选择可编辑的草稿业务域。')
      return
    }
    setBusy('ontology-suggestion')
    try {
      const suggestion = await api.suggestOntology(workspace.id, {
        dataSourceId: selectedSource.id,
        tables: tables.map((table) => table.name),
      })
      setOntologySuggestion(suggestion)
      setSelectedObjectIds(suggestion.objectCandidates.map((candidate) => candidate.objectId))
      setSelectedRelationIds(suggestion.relationCandidates.map((candidate) => candidate.relationId))
      setSuggestionOpen(true)
      message.success(`已生成 ${suggestion.objectCandidates.length} 个对象候选`)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '生成对象候选失败')
    } finally {
      setBusy('')
    }
  }

  async function applyOntologySuggestions() {
    if (!workspace || !selectedSource || !ontologySuggestion) return
    const selectedObjectSet = new Set(selectedObjectIds)
    const selectedRelationSet = new Set(selectedRelationIds)
    const relationRows = ontologySuggestion.relationCandidates.filter(
      (relation) =>
        selectedRelationSet.has(relation.relationId) &&
        selectedObjectSet.has(relation.sourceObject) &&
        selectedObjectSet.has(relation.targetObject),
    )
    const relationsBySource = relationRows.reduce<Record<string, string[]>>((result, relation) => {
      result[relation.sourceObject] = [...(result[relation.sourceObject] || []), relation.raw]
      return result
    }, {})
    const objects = ontologySuggestion.objectCandidates
      .filter((candidate) => selectedObjectSet.has(candidate.objectId))
      .map((candidate) => ({
        ...candidate,
        relations: relationsBySource[candidate.objectId] || [],
      }))
    if (!objects.length) {
      message.warning('请至少选择一个对象候选。')
      return
    }
    setBusy('apply-ontology-suggestion')
    try {
      await api.applyOntologySuggestions(workspace.id, {
        dataSourceId: selectedSource.id,
        objects,
      })
      message.success(`已应用 ${objects.length} 个对象候选，可在对象模型继续编辑校验`)
      setSuggestionOpen(false)
      await onRefreshWorkspaces()
      onNavigate('model')
    } catch (error) {
      message.error(error instanceof Error ? error.message : '应用对象候选失败')
    } finally {
      setBusy('')
    }
  }

  return (
    <div className="data-source-workflow">
      <section className="source-command-bar">
        <div>
          <Typography.Title level={3}>数据源接入</Typography.Title>
          <Typography.Text>
            {workspace?.displayName || '当前业务域'} · {selectedSource?.displayName || selectedSource?.id || '未选择数据源'}
          </Typography.Text>
        </div>
        <div className="source-flow-steps">
          <span className={selectedSource ? 'ready' : ''}>连接</span>
          <span className={tables.length ? 'ready' : ''}>探查</span>
          <span className={selectedTable ? 'ready' : ''}>选表</span>
          <span className={schema ? 'ready' : ''}>建模</span>
          <span className={ontologySuggestion ? 'ready' : ''}>候选审核</span>
        </div>
      </section>

      <section className="source-workflow-shell">
        <aside className="source-workflow-rail">
          <div className="source-rail-section">
            <div className="source-rail-head">
              <strong>数据源</strong>
              <Tag>{sources.length}</Tag>
            </div>
            <div className="source-nav-list">
              {sources.length ? (
                sources.map((source) => (
                  <button
                    key={source.id}
                    type="button"
                    className={source.id === selectedSource?.id ? 'source-nav-item selected-list-item' : 'source-nav-item'}
                    onClick={() => onSelectSource(source.id)}
                  >
                    <span className="source-nav-icon"><DatabaseOutlined /></span>
                    <span className="source-nav-copy">
                      <strong>{source.displayName || source.id}</strong>
                      <small>{`${source.host || '-'}:${source.port || '-'} / ${source.database || '-'}`}</small>
                    </span>
                    <Tag color={source.passwordConfigured ? 'green' : 'default'}>{source.status || 'configured'}</Tag>
                  </button>
                ))
              ) : (
                <div className="empty-panel compact">当前业务域尚未绑定数据源</div>
              )}
            </div>
          </div>

          <div className="source-rail-section">
            <div className="source-rail-head">
              <strong>源表</strong>
              <Tag color={tables.length ? 'blue' : 'default'}>{tables.length}</Tag>
            </div>
            <div className="source-nav-list">
              {tables.length ? (
                tables.map((table) => (
                  <button
                    key={table.name}
                    type="button"
                    className={table.name === selectedTable ? 'source-nav-item selected-list-item' : 'source-nav-item'}
                    onClick={() => selectTable(table.name)}
                  >
                    <span className="source-nav-icon"><TableOutlined /></span>
                    <span className="source-nav-copy">
                      <strong>{table.name}</strong>
                      <small>{`${table.type || 'TABLE'} · ${table.estimatedRows ?? '-'} 行`}</small>
                    </span>
                    <Tag color="blue">Schema</Tag>
                  </button>
                ))
              ) : (
                <div className="empty-panel compact">点击“读取源表”后展示</div>
              )}
            </div>
          </div>
        </aside>

        <main className="source-workflow-main">
          <section className="source-connection-panel">
            <div className="source-section-head">
              <div>
                <span className="eyebrow">Connection</span>
                <Typography.Title level={4}>连接信息</Typography.Title>
              </div>
              <Space wrap>
                <Tag color={selectedSource?.passwordConfigured ? 'success' : 'default'} icon={selectedSource ? <CheckCircleOutlined /> : undefined}>
                  {selectedSource ? selectedSource.status || 'configured' : '未保存'}
                </Tag>
                <Tag color="blue">MySQL</Tag>
              </Space>
            </div>
            <Form form={form} layout="vertical" onFinish={saveDataSource} disabled={busy === 'save-source'}>
              <div className="source-form-grid">
                <Form.Item name="id" label="数据源 ID" rules={[{ required: true }]}>
                  <Input placeholder="business_mock_mysql" />
                </Form.Item>
                <Form.Item name="displayName" label="显示名称">
                  <Input placeholder="business_mock MySQL" />
                </Form.Item>
                <Form.Item name="workspaceId" label="业务域">
                  <Input placeholder={workspace?.id || 'workspace'} />
                </Form.Item>
                <Form.Item name="type" label="类型">
                  <Input disabled />
                </Form.Item>
                <Form.Item name="host" label="主机" rules={[{ required: true }]}>
                  <Input />
                </Form.Item>
                <Form.Item name="port" label="端口">
                  <InputNumber className="wide-input" min={1} max={65535} />
                </Form.Item>
                <Form.Item name="database" label="数据库" rules={[{ required: true }]}>
                  <Input />
                </Form.Item>
                <Form.Item name="user" label="用户" rules={[{ required: true }]}>
                  <Input />
                </Form.Item>
                <Form.Item name="password" label="密码">
                  <Input.Password placeholder="留空沿用已保存密码" />
                </Form.Item>
                <Form.Item name="jdbcUrl" label="JDBC URL">
                  <Input placeholder="可选" />
                </Form.Item>
                <Form.Item className="source-form-span" name="description" label="说明">
                  <Input.TextArea rows={2} />
                </Form.Item>
              </div>
              <Space wrap>
                <Button type="primary" htmlType="submit" icon={<PlusOutlined />} loading={busy === 'save-source'}>
                  保存数据源
                </Button>
                <Button icon={<ExperimentOutlined />} onClick={testConnection} loading={busy === 'test-source'} disabled={!selectedSource}>
                  测试连接
                </Button>
                <Button icon={<TableOutlined />} onClick={loadTables} loading={busy === 'load-tables'} disabled={!selectedSource}>
                  读取源表
                </Button>
                <Button
                  icon={<BranchesOutlined />}
                  onClick={generateOntologySuggestions}
                  loading={busy === 'ontology-suggestion'}
                  disabled={!selectedSource || !editable}
                >
                  初始化对象候选
                </Button>
              </Space>
            </Form>
          </section>

          <section className="source-table-panel">
            <div className="source-section-head">
              <div>
                <span className="eyebrow">Table</span>
                <Typography.Title level={4}>{selectedTable || '源表详情'}</Typography.Title>
              </div>
              <Space wrap>
                <Tag>{schema?.columns.length || 0} 字段</Tag>
                <Tag>{sample?.rowCount ?? 0} 样例行</Tag>
                <Button onClick={loadProfile} disabled={!selectedTable} loading={busy === 'profile'}>
                  字段画像
                </Button>
                <Button type="primary" onClick={generateObject} disabled={!selectedTable} loading={busy === 'generate-object'}>
                  生成对象模型
                </Button>
              </Space>
            </div>

            <div className="source-table-stack">
              <div className="source-table-section">
                <Typography.Title level={5}>字段结构</Typography.Title>
                <Table
                  size="small"
                  rowKey="name"
                  pagination={{ pageSize: 8 }}
                  dataSource={schema?.columns || []}
                  columns={[
                    { title: '字段', dataIndex: 'name' },
                    { title: '类型', render: (_, row) => row.columnType || row.dataType },
                    { title: '键', dataIndex: 'key' },
                    { title: '建议类型', dataIndex: 'suggestedSemanticType' },
                    { title: '发布类型', render: (_, row) => propertyTypeFromColumn(row) },
                  ]}
                />
              </div>

              <div className="source-table-section">
                <Typography.Title level={5}>字段画像</Typography.Title>
                <Table
                  size="small"
                  rowKey="name"
                  pagination={{ pageSize: 6 }}
                  dataSource={profile?.columns || []}
                  columns={[
                    { title: '字段', dataIndex: 'name' },
                    { title: '空值率', render: (_, row) => `${Math.round(Number(row.nullRate || 0) * 10000) / 100}%` },
                    { title: '唯一值', dataIndex: 'distinctCount' },
                    { title: '主键候选', render: (_, row) => (row.primaryKeyCandidate ? <Tag color="green">是</Tag> : '-') },
                    { title: '枚举候选', render: (_, row) => (row.enumCandidate ? <Tag color="gold">是</Tag> : '-') },
                  ]}
                />
              </div>

              <div className="source-table-section">
                <Typography.Title level={5}>样例数据</Typography.Title>
                <Table
                  size="small"
                  pagination={{ pageSize: 5 }}
                  dataSource={(sample?.rows || []).map((row, index) => ({ key: index, ...row }))}
                  columns={Object.keys(sample?.rows?.[0] || {}).map((key) => ({ title: key, dataIndex: key, ellipsis: true }))}
                  scroll={{ x: true }}
                />
              </div>
            </div>
          </section>
        </main>
      </section>

      <Drawer
        title="对象初始化候选审核"
        width="min(1180px, 96vw)"
        open={suggestionOpen}
        onClose={() => setSuggestionOpen(false)}
        extra={
          <Space wrap>
            <Tag color="blue">{ontologySuggestion?.objectCandidates.length || 0} 类候选</Tag>
            <Tag color="geekblue">{ontologySuggestion?.relationCandidates.length || 0} 关系候选</Tag>
            <Button onClick={() => setSuggestionOpen(false)}>稍后处理</Button>
            <Button
              type="primary"
              onClick={applyOntologySuggestions}
              loading={busy === 'apply-ontology-suggestion'}
              disabled={!ontologySuggestion || !selectedObjectIds.length}
            >
              应用到对象模型
            </Button>
          </Space>
        }
      >
        {ontologySuggestion ? (
          <div className="ontology-suggestion-review">
            <Alert
              type="info"
              showIcon
              message="当前是规则识别候选，不是 LLM 自动落库"
              description={(ontologySuggestion.recognitionNotes || []).join(' ')}
            />
            {(ontologySuggestion.warnings || []).length ? (
              <Alert
                className="ontology-warning"
                type="warning"
                showIcon
                message="识别提醒"
                description={ontologySuggestion.warnings?.join('；')}
              />
            ) : null}

            <div className="ontology-suggestion-summary">
              <div>
                <span>数据源</span>
                <strong>{selectedSource?.displayName || selectedSource?.id}</strong>
              </div>
              <div>
                <span>识别方式</span>
                <strong>{String(ontologySuggestion.summary?.method || '数据库元信息 + 命名规则')}</strong>
              </div>
              <div>
                <span>LLM</span>
                <strong>{ontologySuggestion.summary?.llmUsed ? '已启用' : '未调用'}</strong>
              </div>
              <div>
                <span>待确认</span>
                <strong>{`${selectedObjectIds.length} 类 / ${selectedRelationIds.length} 关系`}</strong>
              </div>
            </div>

            <section className="ontology-review-section">
              <div className="source-section-head">
                <div>
                  <span className="eyebrow">Class Candidates</span>
                  <Typography.Title level={4}>对象候选</Typography.Title>
                </div>
              </div>
              <Table<OntologyObjectCandidate>
                size="small"
                rowKey="objectId"
                pagination={{ pageSize: 8 }}
                dataSource={ontologySuggestion.objectCandidates}
                rowSelection={{
                  selectedRowKeys: selectedObjectIds,
                  onChange: (keys) => setSelectedObjectIds(keys.map(String)),
                }}
                expandable={{
                  expandedRowRender: (candidate) => (
                    <div className="ontology-candidate-detail">
                      <div>
                        <strong>数据属性</strong>
                        <pre>{candidate.properties.join('\n') || '无'}</pre>
                      </div>
                      <div>
                        <strong>对象关系</strong>
                        <pre>{candidate.relations.join('\n') || '暂无，等待关系候选确认'}</pre>
                      </div>
                    </div>
                  ),
                }}
                columns={[
                  { title: '对象', dataIndex: 'objectId' },
                  { title: '来源表', dataIndex: 'sourceTable' },
                  { title: '主键', dataIndex: 'primaryKey' },
                  { title: '属性', render: (_, row) => row.propertyCount || row.properties.length },
                  { title: '状态', render: (_, row) => <Tag color={row.status === 'replace_existing' ? 'orange' : 'green'}>{row.status === 'replace_existing' ? '覆盖已有' : '新增'}</Tag> },
                  { title: '置信度', render: (_, row) => <Tag>{formatConfidence(row.confidence)}</Tag> },
                  { title: '证据', dataIndex: 'evidence', ellipsis: true },
                ]}
              />
            </section>

            <section className="ontology-review-section">
              <div className="source-section-head">
                <div>
                  <span className="eyebrow">Relation Candidates</span>
                  <Typography.Title level={4}>对象关系候选</Typography.Title>
                </div>
              </div>
              <Table<OntologyRelationCandidate>
                size="small"
                rowKey="relationId"
                pagination={{ pageSize: 8 }}
                dataSource={ontologySuggestion.relationCandidates}
                rowSelection={{
                  selectedRowKeys: selectedRelationIds,
                  onChange: (keys) => setSelectedRelationIds(keys.map(String)),
                  getCheckboxProps: (row) => ({
                    disabled: !selectedObjectIds.includes(row.sourceObject) || !selectedObjectIds.includes(row.targetObject),
                  }),
                }}
                columns={[
                  { title: '来源类', dataIndex: 'sourceObject' },
                  { title: '关系', render: (_, row) => `${row.relationName} / ${row.rdfProperty}` },
                  { title: '外键字段', dataIndex: 'sourceColumn' },
                  { title: '目标类', dataIndex: 'targetObject' },
                  { title: '方式', render: (_, row) => <Tag color={relationMethodColor(row.method)}>{relationMethodLabel(row.method)}</Tag> },
                  { title: '置信度', render: (_, row) => <Tag>{formatConfidence(row.confidence)}</Tag> },
                  { title: '证据', dataIndex: 'evidence', ellipsis: true },
                ]}
              />
            </section>
          </div>
        ) : null}
      </Drawer>
    </div>
  )
}

function formatConfidence(value?: number) {
  return `${Math.round(Number(value || 0) * 100)}%`
}

function relationMethodLabel(method?: string) {
  if (method === 'foreign_key') return '数据库外键'
  if (method === 'foreign_key_name') return '主键同名'
  if (method === 'field_name_match') return '字段名匹配'
  return method || '规则'
}

function relationMethodColor(method?: string) {
  if (method === 'foreign_key') return 'green'
  if (method === 'foreign_key_name') return 'blue'
  if (method === 'field_name_match') return 'gold'
  return 'default'
}
