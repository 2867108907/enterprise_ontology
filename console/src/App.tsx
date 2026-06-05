import { App as AntApp, ConfigProvider, Spin, theme } from 'antd'
import { useMemo, useState } from 'react'
import { AppShell } from './components/AppShell'
import { usePlatform } from './state/usePlatform'
import type { JsonMap } from './types'
import { BusinessGraphView } from './views/BusinessGraphView'
import { ObjectModelView } from './views/ObjectModelView'
import { OntologyOverviewView } from './views/OntologyOverviewView'
import { ReasoningRulesView } from './views/ReasoningRulesView'
import { SemanticWorkbenchView } from './views/SemanticWorkbenchView'

const viewKeys = new Set(['query', 'model', 'graph', 'overview', 'datasource', 'mapping', 'reasoning', 'exports'])

export default function App() {
  const platform = usePlatform()
  const [activeKey, setActiveKey] = useState('overview')
  const [navigationContext, setNavigationContext] = useState<JsonMap | null>(null)
  const [selectedEntityId, setSelectedEntityId] = useState('')

  function navigate(key: string, context?: JsonMap) {
    const nextKey = viewKeys.has(key) ? key : 'model'
    const requestedEntityId = selectedEntityFromContext(context)
    if (requestedEntityId) {
      setSelectedEntityId(requestedEntityId)
    }
    setActiveKey(nextKey)
    setNavigationContext(viewKeys.has(key) ? navigationContextForView(context, requestedEntityId || selectedEntityId) : null)
  }

  function handleGlobalSearch(keyword: string) {
    const query = keyword.trim()
    if (!query) return
    const objects = platform.selectedWorkspace?.modelObjects || []
    const lowerQuery = query.toLowerCase()
    const matchedObject = objects.find((object) => [
      object.id,
      object.displayName,
      object.definition,
      object.ontologyLayer,
      object.conceptKind,
      ...(object.synonyms || []),
    ].map(textValue).some((value) => value.toLowerCase().includes(lowerQuery)))
    navigate('model', {
      selectedObjectId: matchedObject?.id || query,
      requestId: `global-search-${Date.now()}`,
    })
  }

  const content = useMemo(() => {
    switch (activeKey) {
      case 'overview':
        return (
          <OntologyOverviewView
            workspace={platform.selectedWorkspace}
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
            selectedEntityId={selectedEntityId}
            onSelectEntity={setSelectedEntityId}
          />
        )
      case 'graph':
        return (
          <BusinessGraphView
            workspace={platform.selectedWorkspace}
            onRefreshWorkspaces={platform.refreshWorkspaces}
            onNavigate={navigate}
            navigationContext={navigationContext}
            selectedEntityId={selectedEntityId}
            onSelectEntity={setSelectedEntityId}
          />
        )
      case 'datasource':
        return <SemanticWorkbenchView section="datasource" onNavigate={navigate} />
      case 'mapping':
        return <SemanticWorkbenchView section="mapping" onNavigate={navigate} />
      case 'reasoning':
        return <ReasoningRulesView onNavigate={navigate} navigationContext={navigationContext} />
      case 'exports':
        return <SemanticWorkbenchView section="exports" onNavigate={navigate} />
      case 'query':
      default:
        return <SemanticWorkbenchView section="query" onNavigate={navigate} />
    }
  }, [activeKey, navigationContext, platform, selectedEntityId])

  return (
    <ConfigProvider
      theme={{
        algorithm: theme.defaultAlgorithm,
        token: {
          colorPrimary: '#2563eb',
          colorInfo: '#2563eb',
          colorSuccess: '#2f7d4f',
          colorWarning: '#b98519',
          colorError: '#b94a3f',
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
          health={platform.health}
          loading={platform.loading}
          onRefresh={platform.refreshAll}
          onWorkspaceChange={platform.setSelectedWorkspaceId}
          onGlobalSearch={handleGlobalSearch}
        >
          {platform.loading && !platform.workspaceCatalog ? <Spin className="page-spinner" /> : content}
        </AppShell>
      </AntApp>
    </ConfigProvider>
  )
}

function navigationContextForView(context: JsonMap | undefined, selectedEntityId: string): JsonMap | null {
  if (!context && !selectedEntityId) return null
  const nextContext = { ...(context || {}) }
  if (selectedEntityId && !selectedEntityFromContext(nextContext)) {
    nextContext.selectedObjectId = selectedEntityId
    nextContext.requestId = `selection-${selectedEntityId}-${Date.now()}`
  }
  return nextContext
}

function selectedEntityFromContext(context?: JsonMap | null) {
  return textValue(context?.selectedObjectId || context?.objectId || context?.classId).trim()
}

function textValue(value: unknown): string {
  if (typeof value === 'string') return value
  if (value === null || value === undefined) return ''
  return String(value)
}
