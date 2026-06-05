import {
  ApiOutlined,
  ApartmentOutlined,
  AuditOutlined,
  BellOutlined,
  BookOutlined,
  ClusterOutlined,
  DatabaseOutlined,
  DeploymentUnitOutlined,
  ExperimentOutlined,
  ExportOutlined,
  HomeOutlined,
  LinkOutlined,
  LockOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  PartitionOutlined,
  ReloadOutlined,
  SettingOutlined,
  ShareAltOutlined,
  TagsOutlined,
  UserOutlined,
} from '@ant-design/icons'
import { Avatar, Badge, Button, Input, Layout, Select, Space, Tag, Tooltip, Typography } from 'antd'
import { useState, type ReactNode } from 'react'
import type { JsonMap, Workspace, WorkspaceCatalog } from '../types'

const { Header, Sider, Content } = Layout

interface AppShellProps {
  activeKey: string
  onNavigate: (key: string, context?: JsonMap) => void
  workspaceCatalog: WorkspaceCatalog | null
  selectedWorkspace: Workspace | null
  health: JsonMap | null
  loading: boolean
  onRefresh: () => void
  onWorkspaceChange: (workspaceId: string) => void
  onGlobalSearch: (keyword: string) => void
  children: ReactNode
}

interface ShellNavItem {
  key: string
  label: string
  icon: ReactNode
  target?: string
  disabled?: boolean
}

interface ShellNavGroup {
  label?: string
  items: ShellNavItem[]
}

export function AppShell({
  activeKey,
  onNavigate,
  workspaceCatalog,
  selectedWorkspace,
  health,
  loading,
  onRefresh,
  onWorkspaceChange,
  onGlobalSearch,
  children,
}: AppShellProps) {
  const [collapsed, setCollapsed] = useState(false)
  const activeWorkspaceId = workspaceCatalog?.activeWorkspaceId
  const workspaces = workspaceCatalog?.workspaces || []
  const healthOk = health?.status === 'ok'
  const operatorName = textValue(health?.operator || health?.user || '工程师')
  const navGroups: ShellNavGroup[] = [
    {
      items: [
        { key: 'overview', label: '总览', icon: <HomeOutlined />, target: 'overview' },
      ],
    },
    {
      label: '建模',
      items: [
        { key: 'model', label: '本体管理', icon: <ClusterOutlined />, target: 'model' },
        { key: 'classes', label: '类管理', icon: <BookOutlined />, target: 'model' },
        { key: 'properties', label: '属性管理', icon: <TagsOutlined />, target: 'model' },
        { key: 'relations', label: '关系管理', icon: <LinkOutlined />, target: 'model' },
        { key: 'instances', label: '实例管理', icon: <ShareAltOutlined />, target: 'graph' },
      ],
    },
    {
      label: '规则引擎',
      items: [
        { key: 'reasoning', label: '规则管理', icon: <ApartmentOutlined />, target: 'reasoning' },
        { key: 'query', label: '推理测试', icon: <ExperimentOutlined />, target: 'query' },
      ],
    },
    {
      label: '集成',
      items: [
        { key: 'datasource', label: '数据源管理', icon: <DatabaseOutlined />, target: 'datasource' },
        { key: 'mapping', label: 'Mapping 管理', icon: <PartitionOutlined />, target: 'mapping' },
        { key: 'api', label: 'API 管理', icon: <ApiOutlined />, target: 'exports' },
      ],
    },
    {
      label: '运维',
      items: [
        { key: 'exports', label: '版本管理', icon: <ExportOutlined />, target: 'exports' },
        { key: 'permissions', label: '权限管理', icon: <LockOutlined />, disabled: true },
        { key: 'audit', label: '审计日志', icon: <AuditOutlined />, disabled: true },
      ],
    },
  ]

  return (
    <Layout className="console-shell product-shell">
      <Sider
        className="product-sidebar"
        width={256}
        collapsedWidth={74}
        collapsed={collapsed}
        trigger={null}
      >
        <div className="product-sidebar-brand">
          <span className="brand-mark">O</span>
          {!collapsed ? (
            <div>
              <Typography.Title level={1}>OCAP</Typography.Title>
              <Typography.Text>Ontology Platform</Typography.Text>
            </div>
          ) : null}
        </div>
        <nav className="product-side-nav" aria-label="ontology platform navigation">
          {navGroups.map((group, groupIndex) => (
            <section key={group.label || `group-${groupIndex}`}>
              {group.label && !collapsed ? <span className="product-nav-group-label">{group.label}</span> : null}
              {group.items.map((item) => {
                const target = item.target || item.key
                const selected = item.key === activeKey || item.key === primaryNavKey(activeKey)
                return (
                  <Tooltip key={item.key} title={collapsed ? item.label : item.disabled ? 'MVP 暂未启用' : ''} placement="right">
                    <button
                      type="button"
                      className={selected ? 'is-active' : ''}
                      disabled={item.disabled}
                      onClick={() => !item.disabled && onNavigate(target)}
                    >
                      {item.icon}
                      {!collapsed ? <span>{item.label}</span> : null}
                    </button>
                  </Tooltip>
                )
              })}
            </section>
          ))}
        </nav>
        <button type="button" className="product-collapse-button" onClick={() => setCollapsed((value) => !value)}>
          {collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
          {!collapsed ? <span>收起</span> : null}
        </button>
      </Sider>
      <Layout className="product-main-shell">
        <Header className="product-header">
          <Space size={12} className="product-header-left">
            <Button
              type="text"
              icon={collapsed ? <MenuUnfoldOutlined /> : <MenuFoldOutlined />}
              onClick={() => setCollapsed((value) => !value)}
            />
            <Input.Search
              className="product-global-search"
              placeholder="搜索本体、类、属性、规则..."
              allowClear
              enterButton={false}
              onSearch={onGlobalSearch}
            />
          </Space>

          <Space wrap className="product-actions">
            <Select
              className="workspace-select"
              value={selectedWorkspace?.id || activeWorkspaceId}
              onChange={onWorkspaceChange}
              options={workspaces.map((workspace) => ({
                value: workspace.id,
                label: workspace.displayName,
              }))}
              placeholder="选择本体"
            />
            <Tag icon={<DeploymentUnitOutlined />} color={healthOk ? 'success' : 'error'}>
              {healthOk ? '服务正常' : '服务待检查'}
            </Tag>
            <Badge status={loading ? 'processing' : 'success'} />
            <Tooltip title="刷新">
              <Button icon={<ReloadOutlined />} onClick={onRefresh} loading={loading} />
            </Tooltip>
            <Tooltip title="通知">
              <Button type="text" icon={<BellOutlined />} />
            </Tooltip>
            <Tooltip title="平台设置">
              <Button type="text" icon={<SettingOutlined />} onClick={() => onNavigate('exports')} />
            </Tooltip>
            <span className="product-user-chip">
              <Avatar size={30} icon={<UserOutlined />} />
              <strong>{operatorName}</strong>
            </span>
          </Space>
        </Header>
        <Content className="console-content product-content">{children}</Content>
      </Layout>
    </Layout>
  )
}

function textValue(value: unknown): string {
  return value === undefined || value === null ? '' : String(value).trim()
}

function primaryNavKey(activeKey: string) {
  if (activeKey === 'graph') return 'instances'
  if (activeKey === 'exports') return 'exports'
  return activeKey
}
