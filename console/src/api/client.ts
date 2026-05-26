import type {
  AskResponse,
  BusinessBundle,
  BusinessContext,
  BusinessCustomer,
  BusinessProject,
  ContractExtraction,
  DataSource,
  DataSourceCatalog,
  DraftCheck,
  ExampleQuestion,
  JsonMap,
  OntologySuggestion,
  PublishRun,
  RuleBlueprint,
  RuleFinding,
  OntologySchema,
  SparqlResponse,
  TableProfile,
  TableSample,
  TableSchema,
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
  modelSettings: () => request<JsonMap>('/api/model-settings'),
  currentGraph: () => request<JsonMap>('/api/graphs/current'),
  businessGraph: () => request<JsonMap>('/api/graphs/business'),
  ontologySchema: () => request<OntologySchema>('/api/ontology/schema'),
  ontologyGraph: () => request<{ nodes: JsonMap[]; edges: JsonMap[] }>('/api/governance/ontology-graph'),
  contractSchema: () => request<JsonMap>('/api/contracts/schema'),
  updateContractSchema: (payload: JsonMap) =>
    request<JsonMap>('/api/contracts/schema', { method: 'PUT', body: JSON.stringify(payload) }),
  contractExtractions: () => request<ContractExtraction[]>('/api/contracts/extractions'),
  uploadContract: (file: File, runIntelligence = false) => {
    const form = new FormData()
    form.append('file', file)
    form.append('runIntelligence', String(runIntelligence))
    return request<ContractExtraction>('/api/contracts/uploads', { method: 'POST', body: form })
  },
  updateContractExtraction: (id: string, payload: JsonMap) =>
    request<ContractExtraction>(`/api/contracts/extractions/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
  refreshContractIntelligence: (id: string, payload: JsonMap = {}) =>
    request<ContractExtraction>(`/api/contracts/extractions/${encodeURIComponent(id)}/intelligence`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  cancelContractIntelligence: (id: string) =>
    request<JsonMap>(`/api/contracts/extractions/${encodeURIComponent(id)}/intelligence/cancel`, {
      method: 'POST',
    }),
  confirmContractExtraction: (id: string, payload: JsonMap) =>
    request<ContractExtraction>(`/api/contracts/extractions/${encodeURIComponent(id)}/confirm`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  resolveContractReviewItem: (id: string, payload: JsonMap) =>
    request<ContractExtraction>(`/api/contracts/extractions/${encodeURIComponent(id)}/review/resolve`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  reopenContractReviewItem: (id: string, payload: JsonMap) =>
    request<ContractExtraction>(`/api/contracts/extractions/${encodeURIComponent(id)}/review/reopen`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  deleteContractExtraction: (id: string) =>
    request<JsonMap>(`/api/contracts/extractions/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    }),
  confirmContractRelation: (relationId: string, payload: JsonMap = {}) =>
    request<JsonMap>(`/api/contracts/relations/${encodeURIComponent(relationId)}/confirm`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  rejectContractRelation: (relationId: string, payload: JsonMap = {}) =>
    request<JsonMap>(`/api/contracts/relations/${encodeURIComponent(relationId)}/reject`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  syncContracts: () => request<JsonMap>('/api/contracts/sync', { method: 'POST' }),
  businessContext: () => request<BusinessContext>('/api/contracts/business-context'),
  createBusinessCustomer: (payload: JsonMap) =>
    request<BusinessCustomer>('/api/contracts/business-context/customers', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  updateBusinessCustomer: (id: string, payload: JsonMap) =>
    request<BusinessCustomer>(`/api/contracts/business-context/customers/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
  deleteBusinessCustomer: (id: string) =>
    request<JsonMap>(`/api/contracts/business-context/customers/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    }),
  createBusinessProject: (payload: JsonMap) =>
    request<BusinessProject>('/api/contracts/business-context/projects', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  updateBusinessProject: (id: string, payload: JsonMap) =>
    request<BusinessProject>(`/api/contracts/business-context/projects/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
  deleteBusinessProject: (id: string) =>
    request<JsonMap>(`/api/contracts/business-context/projects/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    }),
  createBusinessBundle: (payload: JsonMap) =>
    request<BusinessBundle>('/api/contracts/business-context/bundles', {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  updateBusinessBundle: (id: string, payload: JsonMap) =>
    request<BusinessBundle>(`/api/contracts/business-context/bundles/${encodeURIComponent(id)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
  deleteBusinessBundle: (id: string) =>
    request<JsonMap>(`/api/contracts/business-context/bundles/${encodeURIComponent(id)}`, {
      method: 'DELETE',
    }),

  workspaces: () => request<WorkspaceCatalog>('/api/workspaces'),
  createWorkspace: (payload: Partial<Workspace>) =>
    request<Workspace>('/api/workspaces', { method: 'POST', body: JSON.stringify(payload) }),
  resetWorkspaceDraft: (workspaceId: string) =>
    request<Workspace>(`/api/workspaces/${encodeURIComponent(workspaceId)}/draft/reset`, { method: 'POST' }),
  saveObject: (workspaceId: string, object: WorkspaceObject) =>
    request<Workspace>(`/api/workspaces/${encodeURIComponent(workspaceId)}/objects/${encodeURIComponent(object.id)}`, {
      method: 'PUT',
      body: JSON.stringify(object),
    }),
  createObjectFromTable: (workspaceId: string, payload: JsonMap) =>
    request<Workspace>(`/api/workspaces/${encodeURIComponent(workspaceId)}/objects/from-table`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  suggestOntology: (workspaceId: string, payload: JsonMap) =>
    request<OntologySuggestion>(`/api/workspaces/${encodeURIComponent(workspaceId)}/ontology/suggestions`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  applyOntologySuggestions: (workspaceId: string, payload: JsonMap) =>
    request<Workspace>(`/api/workspaces/${encodeURIComponent(workspaceId)}/ontology/apply`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  deleteObject: (workspaceId: string, objectId: string) =>
    request<Workspace>(`/api/workspaces/${encodeURIComponent(workspaceId)}/objects/${encodeURIComponent(objectId)}`, {
      method: 'DELETE',
    }),
  saveRule: (workspaceId: string, rule: Partial<RuleBlueprint> & { code?: string }) => {
    const code = rule.code?.trim()
    const path = code
      ? `/api/workspaces/${encodeURIComponent(workspaceId)}/rules/${encodeURIComponent(code)}`
      : `/api/workspaces/${encodeURIComponent(workspaceId)}/rules`
    return request<Workspace>(path, {
      method: code ? 'PUT' : 'POST',
      body: JSON.stringify(rule),
    })
  },
  deleteRule: (workspaceId: string, ruleCode: string) =>
    request<Workspace>(`/api/workspaces/${encodeURIComponent(workspaceId)}/rules/${encodeURIComponent(ruleCode)}`, {
      method: 'DELETE',
    }),

  dataSources: () => request<DataSourceCatalog>('/api/data-sources'),
  saveDataSource: (payload: Partial<DataSource> & { password?: string; jdbcUrl?: string }) =>
    request<DataSource>('/api/data-sources', { method: 'POST', body: JSON.stringify(payload) }),
  testDataSource: (id: string) =>
    request<JsonMap>(`/api/data-sources/${encodeURIComponent(id)}/test`, { method: 'POST' }),
  tables: (id: string) => request<{ tables: Array<{ name: string; type?: string; estimatedRows?: string | number; comment?: string }> }>(`/api/data-sources/${encodeURIComponent(id)}/tables`),
  tableSchema: (id: string, table: string) =>
    request<TableSchema>(`/api/data-sources/${encodeURIComponent(id)}/tables/${encodeURIComponent(table)}/schema`),
  tableProfile: (id: string, table: string) =>
    request<TableProfile>(`/api/data-sources/${encodeURIComponent(id)}/tables/${encodeURIComponent(table)}/profile`),
  tableSample: (id: string, table: string, limit = 20) =>
    request<TableSample>(`/api/data-sources/${encodeURIComponent(id)}/tables/${encodeURIComponent(table)}/sample?limit=${limit}`),

  validateDraft: (workspaceId: string, payload: JsonMap) =>
    request<DraftCheck>(`/api/workspaces/${encodeURIComponent(workspaceId)}/draft/validate`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  previewDraft: (workspaceId: string, payload: JsonMap) =>
    request<DraftCheck>(`/api/workspaces/${encodeURIComponent(workspaceId)}/draft/preview`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  publishDraft: (workspaceId: string, payload: JsonMap) =>
    request<PublishRun>(`/api/workspaces/${encodeURIComponent(workspaceId)}/publish`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),
  publishRuns: (workspaceId: string) =>
    request<PublishRun[]>(`/api/workspaces/${encodeURIComponent(workspaceId)}/publish-runs`),

  sparql: (query: string, limit = 100) =>
    request<SparqlResponse>('/api/sparql', {
      method: 'POST',
      body: JSON.stringify({ query, limit }),
    }),
  exampleQuestions: () => request<{ questions: ExampleQuestion[] }>('/api/ask/example-questions'),
  ask: (question: string, provider = 'bailian', limit = 20, context?: JsonMap | null, thinking = false) =>
    request<AskResponse>('/api/ask', {
      method: 'POST',
      body: JSON.stringify({ question, provider, limit, context: context || undefined, thinking }),
    }),
  ruleFindings: (params: { severity?: string; status?: string; limit?: number } = {}) => {
    const query = new URLSearchParams()
    if (params.severity) query.set('severity', params.severity)
    if (params.status) query.set('status', params.status)
    query.set('limit', String(params.limit || 100))
    return request<RuleFinding[]>(`/api/governance/rule-findings?${query.toString()}`)
  },
  updateRuleFinding: (findingId: string, payload: JsonMap) =>
    request<RuleFinding>(`/api/governance/rule-findings/${encodeURIComponent(findingId)}`, {
      method: 'PUT',
      body: JSON.stringify(payload),
    }),
}
