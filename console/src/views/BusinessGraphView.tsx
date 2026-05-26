import {
  BranchesOutlined,
  ClusterOutlined,
  DatabaseOutlined,
  NodeIndexOutlined,
  ReloadOutlined,
  WarningOutlined,
} from '@ant-design/icons'
import {
  Background,
  Controls,
  type Edge,
  MiniMap,
  type Node,
  Position,
  ReactFlow,
  useEdgesState,
  useNodesState,
} from '@xyflow/react'
import { Alert, Button, Card, Col, Row, Space, Spin, Statistic, Table, Tag, Typography, message } from 'antd'
import { useEffect, useMemo, useState } from 'react'
import { api } from '../api/client'
import type { JsonMap, Workspace } from '../types'

interface BusinessGraphViewProps {
  workspace: Workspace | null
  onRefreshWorkspaces: () => Promise<unknown>
  navigationContext?: JsonMap | null
}

interface BusinessGraphNode {
  id: string
  label: string
  group: string
  groupLabel: string
  status: string
  instanceCount: number
  configured: boolean
  declared: boolean
  runtime: boolean
  sources: string[]
  sourceTable?: string
}

interface BusinessGraphEdge {
  id: string
  source: string
  target: string
  label: string
  property: string
  status: string
  runtimeCount: number
  configured: boolean
  declared: boolean
  runtime: boolean
  sources: string[]
  sourceColumn?: string
}

interface BusinessGraphGroup {
  id: string
  label: string
  order: number
}

interface BusinessGraphDiagnostic {
  code: string
  severity: string
  message: string
  count: number
  items: string[]
  suggestion: string
}

interface BusinessGraphData {
  workspaceId: string
  workspaceName: string
  runId: string
  graphStatus: string
  summary: JsonMap
  groups: BusinessGraphGroup[]
  nodes: BusinessGraphNode[]
  edges: BusinessGraphEdge[]
  diagnostics: BusinessGraphDiagnostic[]
}

const statusLabels: Record<string, string> = {
  master_data: '主数据',
  contract_knowledge: '合同知识',
  fulfillment: '履约事实',
  governance: '风险治理',
  other: '其他对象',
  schema: '本体声明',
  published_relation: '发布关系',
  structure_relation: '结构关系',
}

const statusColors: Record<string, string> = {
  master_data: 'cyan',
  contract_knowledge: 'blue',
  fulfillment: 'gold',
  governance: 'red',
  other: 'default',
  schema: 'default',
  published_relation: 'processing',
  structure_relation: 'default',
}

const nodeClassByStatus: Record<string, string> = {
  master_data: 'reference',
  contract_knowledge: 'core',
  fulfillment: 'process',
  governance: 'governance',
  other: 'other',
  schema: 'other',
}

export function BusinessGraphView({ workspace, navigationContext }: BusinessGraphViewProps) {
  const [businessGraph, setBusinessGraph] = useState<BusinessGraphData | null>(null)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState('')
  const [nodes, setNodes, onNodesChange] = useNodesState<Node>([])
  const [edges, setEdges, onEdgesChange] = useEdgesState<Edge>([])

  async function loadBusinessGraph() {
    setLoading(true)
    setError('')
    try {
      const response = await api.businessGraph()
      setBusinessGraph(normalizeBusinessGraph(response))
    } catch (err) {
      const nextError = err instanceof Error ? err.message : '加载业务关系图谱失败'
      setError(nextError)
      message.error(nextError)
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void loadBusinessGraph()
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [workspace?.id, workspace?.version])

  useEffect(() => {
    if (!businessGraph) {
      setNodes([])
      setEdges([])
      return
    }
    const positions = layoutNodes(businessGraph.nodes, businessGraph.groups)
    const nodeLookup = new Map(businessGraph.nodes.map((node) => [node.id, node]))
    setNodes(businessGraph.nodes.map((node) => graphNode(node, positions.get(node.id))))
    setEdges(businessGraph.edges.map((edge) => graphEdge(edge, positions, nodeLookup)))
  }, [businessGraph, setEdges, setNodes])

  const summary = businessGraph?.summary || {}
  const diagnostics = businessGraph?.diagnostics || []
  const attentionCount = diagnostics.length
  const issueCount = diagnostics.filter((row) => row.severity !== 'info').length
  const healthLabel = issueCount ? `${issueCount} 类问题` : attentionCount ? `${attentionCount} 项关注` : '关系健康'
  const healthColor = issueCount ? 'warning' : attentionCount ? 'processing' : 'success'
  const graphVersion = textValue(businessGraph?.runId || workspace?.lastPublishRunId || workspace?.version)
  const relationshipRows = useMemo(() => businessGraph?.edges || [], [businessGraph])

  return (
    <div className="view-stack">
      <Card
        title="业务关系图谱"
        className="surface-card graph-card semantic-network-card"
        extra={
          <Space wrap>
            <Tag icon={<DatabaseOutlined />} color="processing">当前发布图谱</Tag>
            <Tag icon={<NodeIndexOutlined />} color={healthColor}>{healthLabel}</Tag>
            <Button size="small" icon={<ReloadOutlined />} onClick={loadBusinessGraph} loading={loading}>
              重载
            </Button>
          </Space>
        }
      >
        <div className="graph-summary semantic-graph-summary">
          <div>
            <strong>{businessGraph?.workspaceName || workspace?.displayName || '当前业务域'} · {graphVersion || '-'}</strong>
            <span>这里展示当前发布对象模型的关系拓扑；未发布的对象映射不会影响本图，发布后才更新。</span>
            <span>RDF 运行实例只用于补充实例数量和诊断；抽取中间结果、变更识别、复核校验和风险发现不作为主模型节点。</span>
          </div>
          <div className="graph-legend">
            {(businessGraph?.groups || []).map((group) => (
              <span key={group.id}><b className={`legend-dot ${nodeClassByStatus[group.id] || 'other'}`} />{group.label}</span>
            ))}
          </div>
        </div>

        <Row gutter={[12, 12]} className="semantic-stat-row">
          <Col xs={12} lg={6}>
            <Statistic title="对象类" value={numberValue(summary.classCount)} prefix={<ClusterOutlined />} />
          </Col>
          <Col xs={12} lg={6}>
            <Statistic title="关系拓扑" value={numberValue(summary.relationCount)} prefix={<BranchesOutlined />} />
          </Col>
          <Col xs={12} lg={6}>
            <Statistic title="实例覆盖" value={numberValue(summary.runtimeRelationCount)} prefix={<NodeIndexOutlined />} />
          </Col>
          <Col xs={12} lg={6}>
            <Statistic title="诊断关注" value={numberValue(attentionCount)} prefix={<WarningOutlined />} />
          </Col>
        </Row>

        {navigationContext && (
              <Alert
                type="info"
                showIcon
                message="当前页展示发布态关系体检"
                description="实例下钻以当前发布图谱为准；画布只展示已发布对象模型关系，分析和治理事实进入诊断或对应业务视图。"
              />
        )}
        {error && <Alert type="error" showIcon message="关系图谱加载失败" description={error} />}

        <Spin spinning={loading}>
          <div className="graph-canvas semantic-graph-canvas">
            <ReactFlow
              nodes={nodes}
              edges={edges}
              onNodesChange={onNodesChange}
              onEdgesChange={onEdgesChange}
              fitView
              fitViewOptions={{ padding: 0.06 }}
              minZoom={0.22}
              maxZoom={1.35}
            >
              <Background />
              <Controls />
              <MiniMap pannable zoomable />
            </ReactFlow>
          </div>
        </Spin>
      </Card>

      <Card title="诊断结果" className="surface-card">
        {diagnostics.length ? (
          <Table
            rowKey="code"
            dataSource={diagnostics}
            pagination={false}
            columns={[
              { title: '级别', dataIndex: 'severity', width: 110, render: (value) => <SeverityTag severity={textValue(value)} /> },
              { title: '问题', dataIndex: 'message' },
              { title: '数量', dataIndex: 'count', width: 90 },
              { title: '示例', dataIndex: 'items', render: (items) => <Typography.Text>{listValue(items).slice(0, 4).join('、') || '-'}</Typography.Text> },
              { title: '建议动作', dataIndex: 'suggestion' },
            ]}
          />
        ) : (
          <Alert type="success" showIcon message="模型、运行图谱和关系实例当前没有发现明显错位。" />
        )}
      </Card>

      <Card title="关系明细" className="surface-card">
        <Table
          rowKey="id"
          dataSource={relationshipRows}
          pagination={{ pageSize: 12 }}
          columns={[
            { title: '源对象类', dataIndex: 'source', width: 190, render: (value) => classDisplay(value, businessGraph) },
            { title: '关系', dataIndex: 'label', width: 220, render: (_, row) => <RelationLabel row={row} /> },
            { title: '目标对象类', dataIndex: 'target', width: 190, render: (value) => classDisplay(value, businessGraph) },
            { title: '实例边', dataIndex: 'runtimeCount', width: 110, sorter: (a, b) => a.runtimeCount - b.runtimeCount },
            { title: '状态', dataIndex: 'status', width: 150, render: (value) => <StatusTag status={textValue(value)} /> },
            { title: '来源', dataIndex: 'sources', render: (sources) => <SourceTags sources={listValue(sources)} /> },
          ]}
        />
      </Card>
    </div>
  )
}

function normalizeBusinessGraph(raw: JsonMap): BusinessGraphData {
  return {
    workspaceId: textValue(raw.workspaceId),
    workspaceName: textValue(raw.workspaceName),
    runId: textValue(raw.runId),
    graphStatus: textValue(raw.graphStatus),
    summary: mapValue(raw.summary),
    groups: listOfMaps(raw.groups).map((row) => ({
      id: textValue(row.id),
      label: textValue(row.label),
      order: numberValue(row.order),
    })),
    nodes: listOfMaps(raw.nodes).map((row) => ({
      id: textValue(row.id),
      label: textValue(row.label || row.id),
      group: textValue(row.group),
      groupLabel: textValue(row.groupLabel),
      status: textValue(row.status),
      instanceCount: numberValue(row.instanceCount),
      configured: Boolean(row.configured),
      declared: Boolean(row.declared),
      runtime: Boolean(row.runtime),
      sources: listValue(row.sources).map(textValue),
      sourceTable: textValue(row.sourceTable),
    })),
    edges: listOfMaps(raw.edges).map((row) => ({
      id: textValue(row.id),
      source: textValue(row.source),
      target: textValue(row.target),
      label: textValue(row.label || row.property),
      property: textValue(row.property),
      status: textValue(row.status),
      runtimeCount: numberValue(row.runtimeCount),
      configured: Boolean(row.configured),
      declared: Boolean(row.declared),
      runtime: Boolean(row.runtime),
      sources: listValue(row.sources).map(textValue),
      sourceColumn: textValue(row.sourceColumn),
    })),
    diagnostics: listOfMaps(raw.diagnostics).map((row) => ({
      code: textValue(row.code),
      severity: textValue(row.severity),
      message: textValue(row.message),
      count: numberValue(row.count),
      items: listValue(row.items).map(textValue),
      suggestion: textValue(row.suggestion),
    })),
  }
}

function layoutNodes(nodes: BusinessGraphNode[], groups: BusinessGraphGroup[]) {
  const fixedPositions = semanticPositions()
  const positions = new Map<string, { x: number; y: number }>()
  const remaining: BusinessGraphNode[] = []
  nodes.forEach((node) => {
    const fixed = fixedPositions[node.id]
    if (fixed) {
      positions.set(node.id, fixed)
    } else {
      remaining.push(node)
    }
  })
  const groupOrder = new Map(groups.map((group, index) => [group.id, group.order || index + 1]))
  remaining
    .sort((a, b) => (groupOrder.get(a.group) || 99) - (groupOrder.get(b.group) || 99) || b.instanceCount - a.instanceCount || a.label.localeCompare(b.label))
    .forEach((node, index) => {
      const column = Math.floor(index / 7)
      const row = index % 7
      positions.set(node.id, { x: 1840 + column * 330, y: 40 + row * 150 })
    })
  return positions
}

function semanticPositions(): Record<string, { x: number; y: number }> {
  return {
    Customer: { x: 40, y: 90 },
    ProductModule: { x: 40, y: 430 },
    Project: { x: 360, y: 90 },
    Contract: { x: 360, y: 280 },
    ContractLine: { x: 680, y: 160 },
    DeliveryMilestone: { x: 1000, y: 30 },
    AcceptanceRecord: { x: 1000, y: 180 },
    PaymentMilestone: { x: 1000, y: 330 },
    Invoice: { x: 1000, y: 480 },
    ModuleRunSnapshot: { x: 1000, y: 630 },
    ServiceTicket: { x: 1000, y: 780 },
  }
}

function graphNode(node: BusinessGraphNode, position = { x: 0, y: 0 }): Node {
  const className = nodeClassByStatus[node.status] || 'other'
  const isLeftRailNode = position.x <= 80
  return {
    id: node.id,
    type: 'default',
    position,
    sourcePosition: Position.Right,
    targetPosition: isLeftRailNode ? Position.Right : Position.Left,
    className: `object-node object-node-${className}`,
    data: {
      label: (
        <div className="graph-node semantic-class-node">
          <i>{node.groupLabel || statusLabels[node.status] || node.status}</i>
          <strong>{node.label}</strong>
          <span>{node.id}</span>
          <em>{node.instanceCount} 实例 · {node.sources.join('/') || '-'}</em>
        </div>
      ),
    },
  }
}

function graphEdge(edge: BusinessGraphEdge, positions: Map<string, { x: number; y: number }>, nodeLookup: Map<string, BusinessGraphNode>): Edge {
  const strong = edge.runtimeCount > 0
  const sourcePosition = positions.get(edge.source)
  const targetPosition = positions.get(edge.target)
  const reverseForCanvas = Boolean(sourcePosition && targetPosition && targetPosition.x < sourcePosition.x)
  const canvasLabel = reverseForCanvas ? firstNonBlank(nodeLookup.get(edge.source)?.label, edge.source) : canvasRelationLabel(edge.label, edge.property)
  return {
    id: edge.id,
    source: reverseForCanvas ? edge.target : edge.source,
    target: reverseForCanvas ? edge.source : edge.target,
    type: 'smoothstep',
    label: `${canvasLabel}${strong ? ` · ${edge.runtimeCount}` : ''}`,
    labelBgPadding: [6, 3],
    labelBgBorderRadius: 4,
    labelBgStyle: { fill: '#ffffff', fillOpacity: 0.92 },
    style: {
      strokeWidth: strong ? 2 : 1.2,
      strokeDasharray: strong ? undefined : '6 4',
      opacity: strong ? 0.92 : 0.62,
    },
    className: strong ? 'relation-edge semantic-runtime-edge' : 'relation-edge semantic-schema-edge',
  }
}

function RelationLabel({ row }: { row: BusinessGraphEdge }) {
  return (
    <Space size={6} wrap>
      <Tag color="blue">{row.label}</Tag>
      {row.sourceColumn && <Typography.Text type="secondary">{row.sourceColumn}</Typography.Text>}
    </Space>
  )
}

function canvasRelationLabel(label: string, property: string) {
  const key = textValue(label || property).replace(/^has/i, '').toLowerCase()
  const labels: Record<string, string> = {
    customer: '所属客户',
    project: '所属项目',
    contract: '所属合同',
    module: '关联模块',
    milestone: '交付节点',
    payment: '付款节点',
    acceptance: '验收记录',
  }
  return labels[key] || firstNonBlank(label, property)
}

function classDisplay(value: unknown, graph: BusinessGraphData | null) {
  const id = textValue(value)
  const node = graph?.nodes.find((item) => item.id === id)
  return (
    <Space size={6} wrap>
      <strong>{node?.label || id}</strong>
      <Typography.Text type="secondary">{id}</Typography.Text>
    </Space>
  )
}

function StatusTag({ status }: { status?: string }) {
  return <Tag color={statusColors[status || ''] || 'default'}>{statusLabels[status || ''] || status || '-'}</Tag>
}

function SeverityTag({ severity }: { severity?: string }) {
  const color = severity === 'warning' ? 'warning' : severity === 'error' ? 'error' : 'processing'
  const label = severity === 'warning' ? '注意' : severity === 'error' ? '错误' : '提示'
  return <Tag color={color}>{label}</Tag>
}

function SourceTags({ sources }: { sources: unknown[] }) {
  if (!sources.length) return <span>-</span>
  return (
    <Space wrap>
      {sources.map((source) => (
        <Tag key={textValue(source)}>{textValue(source)}</Tag>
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

function numberValue(value: unknown): number {
  const parsed = Number(textValue(value))
  return Number.isFinite(parsed) ? parsed : 0
}

function firstNonBlank(...values: unknown[]): string {
  for (const value of values) {
    const text = textValue(value)
    if (text) return text
  }
  return ''
}

function textValue(value: unknown): string {
  if (value === null || value === undefined) return ''
  return String(value)
}
