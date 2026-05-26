import {
  ApartmentOutlined,
  CheckCircleOutlined,
  DatabaseOutlined,
  EyeOutlined,
  FileTextOutlined,
  RocketOutlined,
} from '@ant-design/icons'
import { Alert, Button, Card, Collapse, Descriptions, Space, Table, Tag, Timeline, message } from 'antd'
import { useState } from 'react'
import type { ReactNode } from 'react'
import { api } from '../api/client'
import type { DataSource, DraftCheck, JsonMap, PublishRun, Workspace } from '../types'
import { workspaceIsEditable } from '../utils/model'

interface PublishCenterViewProps {
  workspace: Workspace | null
  dataSource: DataSource | null
  publishRuns: PublishRun[]
  onRefresh: () => Promise<unknown>
}

export function PublishCenterView({ workspace, dataSource, publishRuns, onRefresh }: PublishCenterViewProps) {
  const [busy, setBusy] = useState('')
  const [check, setCheck] = useState<DraftCheck | null>(null)
  const [lastRun, setLastRun] = useState<PublishRun | null>(publishRuns[0] || null)
  const editable = workspaceIsEditable(workspace)
  const modelDraft = mapValue(check?.modelDraft)
  const foundryPreview = mapValue(check?.foundryPreview)
  const contractPreview = mapValue(check?.contractPreview)
  const rdfPreview = mapValue(check?.rdfPreview)
  const publishPlan = mapValue(check?.publishPlan)
  const modelRows = listOfMaps(modelDraft.objects || check?.objects)
  const foundryRows = listOfMaps(foundryPreview.objects || check?.objects)
  const contractRows = listOfMaps(contractPreview.rows)
  const artifactRows = listOfMaps(rdfPreview.artifacts)
  const valueRows = publishValueRows(check, modelDraft, foundryPreview, contractPreview, rdfPreview)

  function payload(): JsonMap {
    return {
      dataSourceId: dataSource?.id || '',
      asOf: new Date().toISOString().slice(0, 10),
    }
  }

  async function validate() {
    if (!workspace) return
    setBusy('validate')
    try {
      setCheck(await api.validateDraft(workspace.id, payload()))
      message.success('Draft 校验完成')
    } catch (error) {
      message.error(error instanceof Error ? error.message : 'Draft 校验失败')
    } finally {
      setBusy('')
    }
  }

  async function preview() {
    if (!workspace) return
    setBusy('preview')
    try {
      setCheck(await api.previewDraft(workspace.id, payload()))
      message.success('发布预览完成')
    } catch (error) {
      message.error(error instanceof Error ? error.message : '发布预览失败')
    } finally {
      setBusy('')
    }
  }

  async function publish() {
    if (!workspace) return
    setBusy('publish')
    try {
      const run = await api.publishDraft(workspace.id, payload())
      setLastRun(run)
      message.success(`发布成功：${run.runId}`)
      await onRefresh()
    } catch (error) {
      message.error(error instanceof Error ? error.message : '发布失败')
    } finally {
      setBusy('')
    }
  }

  return (
    <div className="view-stack">
      <Card
        title="发布结论"
        className="surface-card"
        extra={<Tag color={editable ? 'gold' : 'default'}>{editable ? 'Draft' : 'Read only'}</Tag>}
      >
        {!editable && <Alert type="warning" showIcon message="当前业务域不是可编辑草稿，不能发布。" className="section-gap" />}
        <Alert
          type={check ? (check.valid ? 'success' : 'error') : 'info'}
          showIcon
          message={decisionTitle(check)}
          description={decisionDescription(check)}
        />

        <div className="publish-summary-grid section-gap">
          <SummaryTile
            icon={<ApartmentOutlined />}
            label="模型"
            value={`${textValue(modelDraft.objectCount || check?.objectCount || 0)} 对象`}
            meta={`${textValue(modelDraft.ruleCount || 0)} 条规则`}
            tone={check && !check.valid ? 'warn' : 'ok'}
          />
          <SummaryTile
            icon={<DatabaseOutlined />}
            label="业务数据"
            value={`${textValue(foundryPreview.estimatedObjects || 0)} 对象`}
            meta={textValue(foundryPreview.mode) || '待预览'}
          />
          <SummaryTile
            icon={<FileTextOutlined />}
            label="合同事实"
            value={`${textValue(contractPreview.includedContracts || 0)} 份`}
            meta={`${textValue(contractPreview.pendingPublishContracts || 0)} 待发布`}
          />
          <SummaryTile
            icon={<RocketOutlined />}
            label="正式图谱"
            value={textValue(rdfPreview.loadMode) || '待刷新'}
            meta={textValue(rdfPreview.contractIncluded) === 'true' ? '业务 + 合同' : '业务 RDF'}
          />
        </div>

        <Space wrap className="section-gap">
          <Button icon={<CheckCircleOutlined />} onClick={validate} loading={busy === 'validate'} disabled={!editable}>
            校验 Draft
          </Button>
          <Button icon={<EyeOutlined />} onClick={preview} loading={busy === 'preview'} disabled={!editable}>
            预览价值
          </Button>
          <Button type="primary" icon={<RocketOutlined />} onClick={publish} loading={busy === 'publish'} disabled={!editable || !check?.valid}>
            发布新运行版本
          </Button>
        </Space>
      </Card>

      <Card title="本次发布的价值" className="surface-card">
        {check ? (
          <Table
            size="small"
            rowKey="key"
            dataSource={valueRows}
            pagination={false}
            columns={[
              { title: '价值', dataIndex: 'name' },
              { title: '发布后得到什么', dataIndex: 'value' },
              { title: '来源', dataIndex: 'source' },
              { title: '状态', dataIndex: 'status', render: (_, row) => <StatusTag status={textValue(row.status)} /> },
            ]}
          />
        ) : (
          <div className="empty-panel">点击“预览价值”后展示这次发布会给查询、图谱和治理带来什么。</div>
        )}
      </Card>

      <Card title="发布日志" className="surface-card">
        {lastRun ? (
          <div className="view-stack tight">
            <Descriptions size="small" column={3} bordered>
              <Descriptions.Item label="当前 Run">{lastRun.runId}</Descriptions.Item>
              <Descriptions.Item label="状态">
                <Tag color={lastRun.status === 'Succeeded' ? 'green' : lastRun.status === 'Failed' ? 'red' : 'gold'}>{lastRun.status}</Tag>
              </Descriptions.Item>
              <Descriptions.Item label="业务日">{lastRun.asOf || '-'}</Descriptions.Item>
              <Descriptions.Item label="运行图谱" span={2}>
                {textValue(lastRun.graph?.versionId || lastRun.runId)}
              </Descriptions.Item>
              <Descriptions.Item label="合同 RDF">{lastRun.artifacts?.['contract-instances.ttl'] ? <Tag color="gold">已生成</Tag> : <Tag>无</Tag>}</Descriptions.Item>
            </Descriptions>
            <Table
              size="small"
              rowKey="runId"
              dataSource={publishRuns}
              pagination={{ pageSize: 6 }}
              columns={[
                { title: 'Run ID', dataIndex: 'runId' },
                { title: '状态', dataIndex: 'status', render: (status) => <Tag color={status === 'Succeeded' ? 'green' : status === 'Failed' ? 'red' : 'default'}>{textValue(status)}</Tag> },
                { title: '完成时间', dataIndex: 'finishedAt' },
                { title: '合同图谱', render: (_, row) => (row.artifacts?.['contract-instances.ttl'] ? <Tag color="gold">已生成</Tag> : <Tag>无</Tag>) },
              ]}
            />
            <Collapse
              ghost
              items={[
                {
                  key: 'technical-receipt',
                  label: '查看技术回执',
                  children: (
                    <div className="view-stack tight">
                      <Descriptions size="small" column={1} bordered>
                        <Descriptions.Item label="Foundry 集合">
                          <CollectionTags collections={mapValue(lastRun.mongoCollections)} />
                        </Descriptions.Item>
                        <Descriptions.Item label="合同图谱">{String(lastRun.artifacts?.['contract-instances.ttl'] || lastRun.graph?.contractInstancesPath || '-')}</Descriptions.Item>
                      </Descriptions>
                      <Timeline
                        items={(lastRun.steps || []).map((step, index) => ({
                          color: Number(step.exitCode) === 0 ? 'green' : 'red',
                          children: `Step ${index + 1}: ${String(step.command || '').split(' ').slice(0, 2).join(' ')}`,
                        }))}
                      />
                    </div>
                  ),
                },
                {
                  key: 'preview-detail',
                  label: '查看本次预览明细',
                  children: check ? (
                    <PreviewDetails
                      modelRows={modelRows}
                      foundryRows={foundryRows}
                      contractRows={contractRows}
                      artifactRows={artifactRows}
                      publishPlan={publishPlan}
                    />
                  ) : (
                    <div className="empty-panel compact">预览后展示。</div>
                  ),
                },
              ]}
            />
          </div>
        ) : (
          <div className="empty-panel">暂无发布运行。</div>
        )}
      </Card>
    </div>
  )
}

function PreviewDetails({
  modelRows,
  foundryRows,
  contractRows,
  artifactRows,
  publishPlan,
}: {
  modelRows: JsonMap[]
  foundryRows: JsonMap[]
  contractRows: JsonMap[]
  artifactRows: JsonMap[]
  publishPlan: JsonMap
}) {
  return (
    <div className="view-stack tight">
      <Table
        size="small"
        rowKey={(row) => `model-${textValue(row.objectType || row.table)}`}
        dataSource={modelRows}
        pagination={modelRows.length > 6 ? { pageSize: 6 } : false}
        columns={[
          { title: '对象', dataIndex: 'objectType' },
          { title: '源表', dataIndex: 'table' },
          { title: '字段', dataIndex: 'mappedFields' },
          { title: '关系', dataIndex: 'relations' },
        ]}
      />
      <Table
        size="small"
        rowKey={(row) => `foundry-${textValue(row.objectType || row.table)}`}
        dataSource={foundryRows}
        pagination={foundryRows.length > 6 ? { pageSize: 6 } : false}
        columns={[
          { title: '业务对象', dataIndex: 'objectType' },
          { title: '预计行数', dataIndex: 'estimatedRows' },
          { title: '源表', dataIndex: 'table' },
        ]}
      />
      <Table
        size="small"
        rowKey={(row) => `contract-${textValue(row.id)}`}
        dataSource={contractRows}
        pagination={contractRows.length > 6 ? { pageSize: 6 } : false}
        columns={[
          { title: '合同文件', dataIndex: 'documentName' },
          { title: '合同号', dataIndex: 'contractNo' },
          { title: '状态', dataIndex: 'publishStatus', render: (value) => <PublishStatusTag status={textValue(value)} /> },
        ]}
      />
      <Table
        size="small"
        rowKey={(row) => `artifact-${textValue(row.name)}`}
        dataSource={artifactRows}
        pagination={false}
        columns={[
          { title: '产物', dataIndex: 'name' },
          { title: '层级', dataIndex: 'layer' },
        ]}
      />
      {listValue(publishPlan.steps).length ? (
        <Timeline items={listValue(publishPlan.steps).map((step, index) => ({ color: 'blue', children: `${index + 1}. ${textValue(step)}` }))} />
      ) : null}
    </div>
  )
}

function decisionTitle(check: DraftCheck | null) {
  if (!check) return '先预览，再发布'
  return check.valid ? '可以发布新的运行版本' : '当前草稿不能发布'
}

function decisionDescription(check: DraftCheck | null) {
  if (!check) return '发布会把模型草稿、业务数据快照和合同事实固化到同一个 run，让图谱查询与证据回查使用同一版本。'
  if (!check.valid) return [...(check.errors || []), ...(check.warnings || [])].join(' / ') || '存在阻断项。'
  return '本次发布将刷新正式图谱，并让合同关系、业务对象和 Foundry 证据层保持同一版本。'
}

function publishValueRows(check: DraftCheck | null, modelDraft: JsonMap, foundryPreview: JsonMap, contractPreview: JsonMap, rdfPreview: JsonMap): JsonMap[] {
  if (!check) return []
  return [
    {
      key: 'query',
      name: '语义查询更可信',
      value: '业务对象、合同事实和图谱路径来自同一个发布版本。',
      source: `${textValue(modelDraft.objectCount || check.objectCount || 0)} 个对象 / ${textValue(contractPreview.includedContracts || 0)} 份合同`,
      status: check.valid ? 'ready' : 'blocked',
    },
    {
      key: 'evidence',
      name: '回答可以回到证据',
      value: 'Foundry 快照会保存对象事实和原始字段来源，问答不只给结论。',
      source: `预计 ${textValue(foundryPreview.estimatedObjects || 0)} 个对象`,
      status: textValue(foundryPreview.status) || 'ready',
    },
    {
      key: 'contract',
      name: '合同关系正式生效',
      value: '主合同、补充协议、条款和文件关系进入运行图谱。',
      source: `${textValue(contractPreview.confirmedRelations || 0)} 条文件关系`,
      status: textValue(contractPreview.status) || 'ready',
    },
    {
      key: 'graph',
      name: '运行版本可追溯',
      value: '发布产物按 run 固化，后续可以知道查询依据来自哪个版本。',
      source: textValue(rdfPreview.loadMode) || 'run_scoped',
      status: textValue(rdfPreview.loadMode) || 'ready',
    },
  ]
}

function SummaryTile({ icon, label, value, meta, tone }: { icon: ReactNode; label: string; value: string; meta?: string; tone?: 'ok' | 'warn' }) {
  return (
    <div className={`metric-tile ${tone ? `metric-tile-${tone}` : ''}`}>
      <Space size={6}>
        {icon}
        <span>{label}</span>
      </Space>
      <strong>{value}</strong>
      {meta && <small>{meta}</small>}
    </div>
  )
}

function StatusTag({ status }: { status?: string }) {
  if (status === 'blocked') return <Tag color="error">阻断</Tag>
  if (status === 'PendingPublish') return <Tag color="gold">待发布</Tag>
  if (status === 'Ready' || status === 'ready') return <Tag color="success">就绪</Tag>
  if (status === 'run_scoped') return <Tag color="geekblue">run scoped</Tag>
  return <Tag color="blue">{status || '就绪'}</Tag>
}

function PublishStatusTag({ status }: { status?: string }) {
  const color = status === 'PendingPublish' ? 'gold' : status === 'Published' ? 'green' : 'default'
  const label = status === 'PendingPublish' ? '待发布' : status === 'Published' ? '已发布' : status || '未发布'
  return <Tag color={color}>{label}</Tag>
}

function CollectionTags({ collections }: { collections: JsonMap }) {
  const entries = Object.entries(collections)
  if (!entries.length) return <span>-</span>
  return (
    <Space wrap>
      {entries.map(([key, value]) => (
        <Tag key={key}>
          {key}: {textValue(value)}
        </Tag>
      ))}
    </Space>
  )
}

function mapValue(value: unknown): JsonMap {
  if (value && typeof value === 'object' && !Array.isArray(value)) {
    return value as JsonMap
  }
  return {}
}

function listOfMaps(value: unknown): JsonMap[] {
  return Array.isArray(value) ? (value.filter((item) => item && typeof item === 'object') as JsonMap[]) : []
}

function listValue(value: unknown): unknown[] {
  return Array.isArray(value) ? value : []
}

function textValue(value: unknown): string {
  if (value === null || value === undefined) return ''
  return String(value)
}
