import {
  AlertOutlined,
  ApiOutlined,
  AppstoreOutlined,
  BranchesOutlined,
  DatabaseOutlined,
  FileTextOutlined,
  MessageOutlined,
  NodeIndexOutlined,
  ReloadOutlined,
  RocketOutlined,
} from '@ant-design/icons'
import { Badge, Button, Layout, Menu, Select, Space, Tag, Typography } from 'antd'
import type { ReactNode } from 'react'
import type { JsonMap, Workspace, WorkspaceCatalog } from '../types'
import { workspaceChipLabel, workspaceIsRuntime } from '../utils/model'

const { Header, Sider, Content } = Layout

const navItems = [
  { key: 'workbench', icon: <AppstoreOutlined />, label: '对象工作台' },
  { key: 'ask', icon: <MessageOutlined />, label: '综合查询' },
  { key: 'datasource', icon: <DatabaseOutlined />, label: '数据源接入' },
  { key: 'model', icon: <NodeIndexOutlined />, label: '对象模型' },
  { key: 'graph', icon: <BranchesOutlined />, label: '业务关系图谱' },
  { key: 'rules', icon: <AlertOutlined />, label: '规则风险' },
  { key: 'contracts', icon: <FileTextOutlined />, label: '合同接入' },
  { key: 'publish', icon: <RocketOutlined />, label: '发布中心' },
]

interface AppShellProps {
  activeKey: string
  onNavigate: (key: string) => void
  workspaceCatalog: WorkspaceCatalog | null
  selectedWorkspace: Workspace | null
  graph: JsonMap | null
  health: JsonMap | null
  loading: boolean
  onRefresh: () => void
  onWorkspaceChange: (workspaceId: string) => void
  askLoading?: boolean
  askQuestion?: string
  askAnswerReady?: boolean
  askError?: string
  onOpenAsk?: () => void
  children: ReactNode
}

export function AppShell({
  activeKey,
  onNavigate,
  workspaceCatalog,
  selectedWorkspace,
  graph,
  health,
  loading,
  onRefresh,
  onWorkspaceChange,
  askLoading = false,
  askQuestion = '',
  askAnswerReady = false,
  askError = '',
  onOpenAsk,
  children,
}: AppShellProps) {
  const activeWorkspaceId = workspaceCatalog?.activeWorkspaceId
  const workspaces = workspaceCatalog?.workspaces || []
  const currentLabel = workspaceChipLabel(selectedWorkspace, activeWorkspaceId)
  const graphVersion = String(graph?.versionId || graph?.runId || 'startup-default')
  const healthOk = health?.status === 'ok'

  return (
    <Layout className="console-shell">
      <Sider width={246} className="console-sidebar">
        <div className="brand">
          <div className="brand-mark">KY</div>
          <div>
            <Typography.Title level={1}>Object Platform</Typography.Title>
            <Typography.Text>多业务对象工作台</Typography.Text>
          </div>
        </div>

        <div className="domain-card">
          <span className="eyebrow">当前业务域</span>
          <Select
            className="workspace-select"
            value={selectedWorkspace?.id}
            onChange={onWorkspaceChange}
            options={workspaces.map((workspace) => ({
              value: workspace.id,
              label: `${workspace.displayName} · ${workspaceChipLabel(workspace, activeWorkspaceId)}`,
            }))}
            placeholder="选择业务域"
          />
          <div className="domain-meta">
            <strong>{selectedWorkspace?.displayName || '未选择'}</strong>
            <span>{selectedWorkspace?.version || selectedWorkspace?.status || '-'}</span>
          </div>
          <Tag color={workspaceIsRuntime(selectedWorkspace, activeWorkspaceId) ? 'success' : 'warning'}>{currentLabel}</Tag>
        </div>

        <Menu
          className="side-menu"
          mode="inline"
          selectedKeys={[activeKey]}
          items={navItems}
          onClick={(event) => onNavigate(event.key)}
        />
      </Sider>

      <Layout className="console-main">
        <Header className="console-header">
          <div>
            <Typography.Text className="breadcrumb">平台控制台 / {navItems.find((item) => item.key === activeKey)?.label}</Typography.Text>
            <Typography.Title level={2}>{navItems.find((item) => item.key === activeKey)?.label || '控制台'}</Typography.Title>
          </div>
          <Space wrap className="top-actions">
            <Tag icon={<ApiOutlined />} color={healthOk ? 'success' : 'error'}>
              {healthOk ? '服务正常' : '服务待检查'}
            </Tag>
            <Tag color="processing">Graph {graphVersion}</Tag>
            {askQuestion && (
              <Button size="small" type={askLoading || askAnswerReady || askError ? 'primary' : 'default'} ghost={!askLoading} onClick={onOpenAsk}>
                {askLoading ? '综合查询运行中' : askError ? '查询失败' : askAnswerReady ? '查看查询结果' : '综合查询'}
              </Button>
            )}
            <Badge status={loading ? 'processing' : 'success'} text={loading ? '同步中' : '已同步'} />
            <Button icon={<ReloadOutlined />} onClick={onRefresh} loading={loading}>
              刷新
            </Button>
          </Space>
        </Header>
        <Content className="console-content">{children}</Content>
      </Layout>
    </Layout>
  )
}
