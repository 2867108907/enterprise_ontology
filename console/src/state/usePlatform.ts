import { useCallback, useEffect, useMemo, useState } from 'react'
import { message } from 'antd'
import { api } from '../api/client'
import type { DataSourceCatalog, JsonMap, PublishRun, WorkspaceCatalog } from '../types'

export function usePlatform() {
  const [workspaceCatalog, setWorkspaceCatalog] = useState<WorkspaceCatalog | null>(null)
  const [dataSourceCatalog, setDataSourceCatalog] = useState<DataSourceCatalog | null>(null)
  const [publishRuns, setPublishRuns] = useState<PublishRun[]>([])
  const [graph, setGraph] = useState<JsonMap | null>(null)
  const [health, setHealth] = useState<JsonMap | null>(null)
  const [selectedWorkspaceId, setSelectedWorkspaceId] = useState<string>('')
  const [selectedDataSourceId, setSelectedDataSourceId] = useState<string>('')
  const [loading, setLoading] = useState(true)

  const selectedWorkspace = useMemo(() => {
    const workspaces = workspaceCatalog?.workspaces || []
    return (
      workspaces.find((workspace) => workspace.id === selectedWorkspaceId) ||
      workspaces.find((workspace) => workspace.id === workspaceCatalog?.activeWorkspaceId) ||
      workspaces[0] ||
      null
    )
  }, [selectedWorkspaceId, workspaceCatalog])

  const workspaceDataSources = useMemo(() => {
    const workspaceId = selectedWorkspace?.id || workspaceCatalog?.activeWorkspaceId || ''
    return (dataSourceCatalog?.dataSources || []).filter((source) => !workspaceId || source.workspaceId === workspaceId)
  }, [dataSourceCatalog, selectedWorkspace, workspaceCatalog])

  const selectedDataSource = useMemo(() => {
    return (
      workspaceDataSources.find((source) => source.id === selectedDataSourceId) ||
      workspaceDataSources[0] ||
      null
    )
  }, [selectedDataSourceId, workspaceDataSources])

  const refreshWorkspaces = useCallback(async () => {
    const data = await api.workspaces()
    setWorkspaceCatalog(data)
    setSelectedWorkspaceId((current) => current || data.activeWorkspaceId || data.workspaces[0]?.id || '')
    return data
  }, [])

  const refreshDataSources = useCallback(async () => {
    const data = await api.dataSources()
    setDataSourceCatalog(data)
    setSelectedDataSourceId((current) => current || data.defaultDataSourceId || data.dataSources[0]?.id || '')
    return data
  }, [])

  const refreshGraph = useCallback(async () => {
    const data = await api.currentGraph()
    setGraph(data)
    return data
  }, [])

  const refreshHealth = useCallback(async () => {
    const data = await api.health()
    setHealth(data)
    return data
  }, [])

  const refreshPublishRuns = useCallback(
    async (workspaceId = selectedWorkspace?.id) => {
      if (!workspaceId) {
        setPublishRuns([])
        return []
      }
      const data = await api.publishRuns(workspaceId)
      setPublishRuns(data)
      return data
    },
    [selectedWorkspace?.id],
  )

  const refreshAll = useCallback(async () => {
    setLoading(true)
    try {
      const [workspaces] = await Promise.all([refreshWorkspaces(), refreshDataSources(), refreshGraph(), refreshHealth()])
      const workspaceId = selectedWorkspaceId || workspaces.activeWorkspaceId || workspaces.workspaces[0]?.id
      if (workspaceId) await refreshPublishRuns(workspaceId)
    } catch (error) {
      message.error(error instanceof Error ? error.message : '加载平台状态失败')
    } finally {
      setLoading(false)
    }
  }, [refreshDataSources, refreshGraph, refreshHealth, refreshPublishRuns, refreshWorkspaces, selectedWorkspaceId])

  useEffect(() => {
    void refreshAll()
  }, [])

  useEffect(() => {
    if (!selectedWorkspace?.id) return
    setSelectedDataSourceId('')
    void refreshPublishRuns(selectedWorkspace.id)
  }, [refreshPublishRuns, selectedWorkspace?.id])

  return {
    workspaceCatalog,
    dataSourceCatalog,
    publishRuns,
    graph,
    health,
    selectedWorkspace,
    selectedWorkspaceId,
    selectedDataSource,
    selectedDataSourceId,
    workspaceDataSources,
    loading,
    setSelectedWorkspaceId,
    setSelectedDataSourceId,
    refreshAll,
    refreshWorkspaces,
    refreshDataSources,
    refreshPublishRuns,
    refreshGraph,
    refreshHealth,
  }
}
