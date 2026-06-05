import { useCallback, useEffect, useMemo, useState } from 'react'
import { message } from 'antd'
import { api } from '../api/client'
import type { JsonMap, WorkspaceCatalog } from '../types'

export function usePlatform() {
  const [workspaceCatalog, setWorkspaceCatalog] = useState<WorkspaceCatalog | null>(null)
  const [health, setHealth] = useState<JsonMap | null>(null)
  const [selectedWorkspaceId, setSelectedWorkspaceId] = useState<string>('')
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

  const refreshWorkspaces = useCallback(async () => {
    const data = await api.workspaces()
    setWorkspaceCatalog(data)
    setSelectedWorkspaceId((current) => current || data.activeWorkspaceId || data.workspaces[0]?.id || '')
    return data
  }, [])

  const refreshHealth = useCallback(async () => {
    const data = await api.health()
    setHealth(data)
    return data
  }, [])

  const refreshAll = useCallback(async () => {
    setLoading(true)
    try {
      await Promise.all([refreshWorkspaces(), refreshHealth()])
    } catch (error) {
      message.error(error instanceof Error ? error.message : '加载本体模型失败')
    } finally {
      setLoading(false)
    }
  }, [refreshHealth, refreshWorkspaces])

  useEffect(() => {
    void refreshAll()
  }, [])

  return {
    workspaceCatalog,
    health,
    selectedWorkspace,
    selectedWorkspaceId,
    loading,
    setSelectedWorkspaceId,
    refreshAll,
    refreshWorkspaces,
    refreshHealth,
  }
}
