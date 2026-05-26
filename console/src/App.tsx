import { App as AntApp, ConfigProvider, Spin, message, theme } from 'antd'
import { useEffect, useMemo, useRef, useState } from 'react'
import { api } from './api/client'
import { AppShell } from './components/AppShell'
import { usePlatform } from './state/usePlatform'
import { AskView } from './views/AskView'
import { BusinessGraphView } from './views/BusinessGraphView'
import { ContractIntakeView } from './views/ContractIntakeView'
import { DataSourceView } from './views/DataSourceView'
import { ObjectModelView } from './views/ObjectModelView'
import { PublishCenterView } from './views/PublishCenterView'
import { RuleRiskView } from './views/RuleRiskView'
import { WorkbenchView } from './views/WorkbenchView'
import type { AskResponse, JsonMap } from './types'

export default function App() {
  const [activeKey, setActiveKey] = useState('workbench')
  const [navigationContext, setNavigationContext] = useState<JsonMap | null>(null)
  const [askQuestion, setAskQuestion] = useState('')
  const [askAnswer, setAskAnswer] = useState<AskResponse | null>(null)
  const [askError, setAskError] = useState('')
  const [askLoading, setAskLoading] = useState(false)
  const [askContextSnapshot, setAskContextSnapshot] = useState<JsonMap | null>(null)
  const [askStartedAt, setAskStartedAt] = useState<number | null>(null)
  const [askThinking, setAskThinking] = useState(false)
  const askRequestId = useRef(0)
  const activeKeyRef = useRef(activeKey)
  const platform = usePlatform()

  useEffect(() => {
    activeKeyRef.current = activeKey
  }, [activeKey])

  function navigate(key: string, context?: JsonMap) {
    activeKeyRef.current = key
    setActiveKey(key)
    setNavigationContext(context || null)
  }

  async function runAskQuery(question: string, context: JsonMap, thinking = askThinking) {
    const text = question.trim()
    if (!text) return

    const requestId = askRequestId.current + 1
    askRequestId.current = requestId
    setAskQuestion(text)
    setAskContextSnapshot(context)
    setAskAnswer(null)
    setAskError('')
    setAskStartedAt(Date.now())
    setAskLoading(true)
    try {
      const response = await api.ask(text, 'bailian', 20, context, thinking)
      if (requestId === askRequestId.current) {
        setAskAnswer(response)
        if (activeKeyRef.current !== 'ask') {
          message.success('综合查询已完成，可回到综合查询查看结果')
        }
      }
    } catch (error) {
      if (requestId === askRequestId.current) {
        const errorMessage = error instanceof Error ? error.message : '综合查询失败'
        setAskError(errorMessage)
        message.error(errorMessage)
      }
    } finally {
      if (requestId === askRequestId.current) {
        setAskLoading(false)
      }
    }
  }

  const content = useMemo(() => {
    switch (activeKey) {
      case 'datasource':
        return (
          <DataSourceView
            workspace={platform.selectedWorkspace}
            sources={platform.workspaceDataSources}
            selectedSource={platform.selectedDataSource}
            onSelectSource={platform.setSelectedDataSourceId}
            onRefreshSources={platform.refreshDataSources}
            onRefreshWorkspaces={platform.refreshWorkspaces}
            onNavigate={navigate}
          />
        )
      case 'model':
        return (
          <ObjectModelView
            workspace={platform.selectedWorkspace}
            onRefreshWorkspaces={platform.refreshWorkspaces}
            onNavigate={navigate}
            navigationContext={navigationContext}
          />
        )
      case 'graph':
        return (
          <BusinessGraphView
            workspace={platform.selectedWorkspace}
            onRefreshWorkspaces={platform.refreshWorkspaces}
            navigationContext={navigationContext}
          />
        )
      case 'publish':
        return (
          <PublishCenterView
            workspace={platform.selectedWorkspace}
            dataSource={platform.selectedDataSource}
            publishRuns={platform.publishRuns}
            onRefresh={platform.refreshAll}
          />
        )
      case 'rules':
        return <RuleRiskView workspace={platform.selectedWorkspace} onRefreshWorkspaces={platform.refreshWorkspaces} />
      case 'contracts':
        return <ContractIntakeView navigationContext={navigationContext} />
      case 'ask':
        return (
          <AskView
            workspace={platform.selectedWorkspace}
            navigationContext={navigationContext || askContextSnapshot}
            question={askQuestion}
            answer={askAnswer}
            error={askError}
            loading={askLoading}
            startedAt={askStartedAt}
            thinkingEnabled={askThinking}
            onQuestionChange={setAskQuestion}
            onThinkingChange={setAskThinking}
            onAsk={runAskQuery}
          />
        )
      default:
        return (
          <WorkbenchView
            workspace={platform.selectedWorkspace}
            activeWorkspaceId={platform.workspaceCatalog?.activeWorkspaceId}
            dataSource={platform.selectedDataSource}
            publishRuns={platform.publishRuns}
            onNavigate={navigate}
          />
        )
    }
  }, [activeKey, askAnswer, askContextSnapshot, askLoading, askQuestion, askThinking, navigationContext, platform])

  return (
    <ConfigProvider
      theme={{
        algorithm: theme.defaultAlgorithm,
        token: {
          colorPrimary: '#2563eb',
          colorInfo: '#0f766e',
          colorSuccess: '#16803c',
          colorWarning: '#b7791f',
          colorError: '#c2413a',
          borderRadius: 8,
          fontFamily:
            '"DIN Alternate", "Avenir Next", ui-sans-serif, -apple-system, BlinkMacSystemFont, "Segoe UI", "PingFang SC", "Microsoft YaHei", sans-serif',
        },
        components: {
          Layout: {
            bodyBg: '#f4f6f9',
            headerBg: '#ffffff',
            siderBg: '#ffffff',
          },
          Card: {
            headerBg: '#ffffff',
          },
        },
      }}
    >
      <AntApp>
        <AppShell
          activeKey={activeKey}
          onNavigate={navigate}
          workspaceCatalog={platform.workspaceCatalog}
          selectedWorkspace={platform.selectedWorkspace}
          graph={platform.graph}
          health={platform.health}
          loading={platform.loading}
          onRefresh={platform.refreshAll}
          onWorkspaceChange={platform.setSelectedWorkspaceId}
          askLoading={askLoading}
          askQuestion={askQuestion}
          askAnswerReady={Boolean(askAnswer)}
          askError={askError}
          onOpenAsk={() => navigate('ask')}
        >
          {platform.loading && !platform.workspaceCatalog ? <Spin className="page-spinner" /> : content}
        </AppShell>
      </AntApp>
    </ConfigProvider>
  )
}
