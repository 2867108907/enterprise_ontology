import type {
  JsonMap,
  OntologyInstanceGraph,
  OntologySchema,
  Workspace,
  WorkspaceCatalog,
  WorkspaceObject,
} from '../types'

async function request<T>(url: string, options: RequestInit = {}): Promise<T> {
  const isFormData = options.body instanceof FormData
  const response = await fetch(url, {
    ...options,
    headers: {
      ...(options.body && !isFormData ? { 'Content-Type': 'application/json' } : {}),
      ...(options.headers || {}),
    },
  })
  const text = await response.text()
  if (!response.ok) {
    let message = text
    try {
      const parsed = JSON.parse(text) as { error?: string; message?: string }
      message = parsed.error || parsed.message || text
    } catch {
      // Keep the raw text.
    }
    throw new Error(message || `${response.status} ${response.statusText}`)
  }
  return (text ? JSON.parse(text) : {}) as T
}

export const api = {
  health: () => request<JsonMap>('/api/health'),
  businessGraph: () => request<JsonMap>('/api/graphs/business'),
  activeOntology: () => request<JsonMap>('/api/ontology/active'),
  ontologyQuality: () => request<JsonMap>('/api/ontology/quality'),
  ontologySchema: () => request<OntologySchema>('/api/ontology/schema'),
  ontologyInstances: () => request<OntologyInstanceGraph>('/api/ontology/instances'),
  workbenchOverview: () => request<JsonMap>('/api/workbench/overview'),
  workbenchDataSources: () => request<JsonMap>('/api/workbench/data-sources'),
  workbenchMappings: () => request<JsonMap>('/api/workbench/mappings'),
  workbenchReasoning: () => request<JsonMap>('/api/workbench/reasoning'),
  workbenchRdfPreview: () => request<JsonMap>('/api/workbench/jobs/rdf/preview'),
  workbenchInferencePreview: () => request<JsonMap>('/api/workbench/jobs/inference/preview'),
  runWorkbenchRdfJob: () => request<JsonMap>('/api/workbench/jobs/rdf/run', { method: 'POST' }),
  runWorkbenchInferenceJob: () => request<JsonMap>('/api/workbench/jobs/inference/run', { method: 'POST' }),
  workbenchReasoningChains: (filters: { material?: string; workOrder?: string; product?: string }) => {
    const params = new URLSearchParams()
    if (filters.material) params.set('material', filters.material)
    if (filters.workOrder) params.set('workOrder', filters.workOrder)
    if (filters.product) params.set('product', filters.product)
    const query = params.toString()
    return request<JsonMap>(`/api/workbench/reasoning/chains${query ? `?${query}` : ''}`)
  },
  saveWorkbenchDataSource: (sourceId: string, payload: JsonMap) =>
    request<JsonMap>(`/api/workbench/data-sources/${encodeURIComponent(sourceId)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
  deleteWorkbenchDataSource: (sourceId: string) =>
    request<JsonMap>(`/api/workbench/data-sources/${encodeURIComponent(sourceId)}`, { method: 'DELETE' }),
  saveWorkbenchMappingRule: (ruleId: string, payload: JsonMap) =>
    request<JsonMap>(`/api/workbench/mappings/${encodeURIComponent(ruleId)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
  deleteWorkbenchMappingRule: (ruleId: string) =>
    request<JsonMap>(`/api/workbench/mappings/${encodeURIComponent(ruleId)}`, { method: 'DELETE' }),
  saveWorkbenchReasoningRule: (ruleId: string, payload: JsonMap) =>
    request<JsonMap>(`/api/workbench/reasoning/rules/${encodeURIComponent(ruleId)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
  deleteWorkbenchReasoningRule: (ruleId: string) =>
    request<JsonMap>(`/api/workbench/reasoning/rules/${encodeURIComponent(ruleId)}`, { method: 'DELETE' }),
  workbenchQuery: (question: string) =>
    request<JsonMap>(`/api/workbench/query?question=${encodeURIComponent(question)}`),
  workbenchExports: () => request<JsonMap>('/api/workbench/exports'),

  workspaces: () => request<WorkspaceCatalog>('/api/workspaces'),
  saveObject: (workspaceId: string, object: WorkspaceObject) =>
    request<JsonMap>(`/api/workspaces/${encodeURIComponent(workspaceId)}/objects/${encodeURIComponent(object.id)}`, {
      method: 'PUT',
      body: JSON.stringify(object),
    }),
  validateObject: (workspaceId: string, objectId: string, object: WorkspaceObject) =>
    request<JsonMap>(`/api/workspaces/${encodeURIComponent(workspaceId)}/objects/${encodeURIComponent(objectId)}/validate`, {
      method: 'POST',
      body: JSON.stringify(object),
    }),
  deleteObject: (workspaceId: string, objectId: string) =>
    request<JsonMap>(`/api/workspaces/${encodeURIComponent(workspaceId)}/objects/${encodeURIComponent(objectId)}`, {
      method: 'DELETE',
    }),
}
