export type JsonMap = Record<string, unknown>

export interface WorkspaceObject {
  id: string
  displayName?: string
  source?: string
  primaryKey?: string
  properties?: string[]
  relations?: string[]
  status?: string
  generatedFrom?: JsonMap
}

export interface ValueSet {
  id: string
  name?: string
  values?: Record<string, string>
  status?: string
}

export interface RuleBlueprint {
  code: string
  name?: string
  targetType?: string
  severity?: string
  status?: string
  condition?: string
  conditionModel?: JsonMap
  evidenceFields?: string[]
  recommendation?: string
}

export interface RuleFinding {
  findingId: string
  ruleCode?: string
  ruleName?: string
  severity?: string
  status?: string
  targetKey?: string
  evidence?: string
  recommendation?: string
  detectedAt?: string
  owner?: string
  closeReason?: string
  updatedAt?: string
  updatedBy?: string
}

export interface Workspace {
  id: string
  displayName: string
  domainCode?: string
  status?: string
  description?: string
  templateRole?: string
  runtimeStatus?: string
  canOpen?: boolean
  editable?: boolean
  current?: boolean
  version?: string
  domain?: string
  objectTypes?: string[]
  modelObjects?: WorkspaceObject[]
  objectTypeCount?: number
  ruleBlueprints?: RuleBlueprint[]
  ruleCount?: number
  valueSets?: ValueSet[]
  valueSetCount?: number
  datasets?: JsonMap[]
  backingResources?: JsonMap
  capabilities?: JsonMap
  nextStep?: string
  lastPublishRunId?: string
  lastPublishedGraph?: JsonMap
  lastAsOf?: string
}

export interface WorkspaceCatalog {
  mode: string
  activeWorkspaceId: string
  workspaces: Workspace[]
  runtimeContract?: JsonMap
}

export interface DataSource {
  id: string
  displayName?: string
  type?: string
  host?: string
  port?: number
  database?: string
  user?: string
  jdbcUrlConfigured?: boolean
  passwordConfigured?: boolean
  description?: string
  workspaceId?: string
  status?: string
  updatedAt?: string
}

export interface DataSourceCatalog {
  mode: string
  defaultDataSourceId?: string
  dataSources: DataSource[]
  capabilities?: string[]
}

export interface SourceTable {
  name: string
  type?: string
  estimatedRows?: number | string
  comment?: string
}

export interface SourceColumn {
  name: string
  ordinal?: number
  dataType?: string
  columnType?: string
  nullable?: boolean
  key?: string
  defaultValue?: string
  comment?: string
  suggestedSemanticType?: string
  nullCount?: number
  distinctCount?: number
  nullRate?: number
  primaryKeyCandidate?: boolean
  enumCandidate?: boolean
  topValues?: Array<{ value: string | number | boolean | null; hits: number }>
}

export interface TableSchema {
  table: string
  columns: SourceColumn[]
  columnCount: number
}

export interface TableProfile {
  table: string
  rowCount: number
  columns: SourceColumn[]
  primaryKeyCandidates?: string[]
  enumCandidates?: string[]
}

export interface TableSample {
  table: string
  limit: number
  rows: JsonMap[]
  rowCount: number
}

export interface OntologyObjectCandidate {
  objectId: string
  displayName?: string
  sourceTable: string
  primaryKey?: string
  properties: string[]
  relations: string[]
  propertyCount?: number
  status?: string
  confidence?: number
  method?: string
  evidence?: string
}

export interface OntologyRelationCandidate {
  relationId: string
  sourceObject: string
  sourceTable?: string
  sourceColumn: string
  relationName: string
  rdfProperty: string
  targetObject: string
  targetTable?: string
  targetColumn?: string
  raw: string
  method?: string
  confidence?: number
  evidence?: string
}

export interface OntologySuggestion {
  workspaceId: string
  dataSourceId: string
  generatedAt?: string
  objectCandidates: OntologyObjectCandidate[]
  relationCandidates: OntologyRelationCandidate[]
  summary?: JsonMap
  warnings?: string[]
  recognitionNotes?: string[]
}

export interface PublishRun {
  runId: string
  workspaceId: string
  status: string
  createdAt?: string
  finishedAt?: string
  runDir?: string
  asOf?: string
  steps?: Array<JsonMap>
  artifacts?: Record<string, string>
  graph?: JsonMap
  workspace?: Workspace
  contractGraph?: JsonMap
  mongoCollections?: JsonMap
  error?: string
}

export interface DraftCheck {
  valid: boolean
  workspace?: Workspace
  dataSource?: DataSource
  objectCount?: number
  objects?: Array<JsonMap>
  errors?: string[]
  warnings?: string[]
  willGenerate?: string[]
  valueSetCount?: number
  modelDraft?: JsonMap
  foundryPreview?: JsonMap
  contractPreview?: JsonMap
  rdfPreview?: JsonMap
  publishPlan?: JsonMap
}

export interface SparqlResponse {
  variables: string[]
  rows: Record<string, string>[]
  rowCount: number
}

export interface OntologySchema {
  namespace: string
  classes: Array<Record<string, string>>
  objectProperties: Array<Record<string, string>>
  datatypeProperties: Array<Record<string, string>>
  enums: Record<string, Array<Record<string, string>>>
}

export interface ExampleQuestion {
  code: string
  title: string
  question: string
  domain?: string
  keywords?: string[]
}

export interface AskResponse {
  question: string
  provider: string
  model: string
  sparql: string
  answer: string
  reasoningSteps?: string[]
  timingsMs?: Record<string, number>
  result: SparqlResponse
  totalMatches?: number
  partialResult?: boolean
  queryMode?: 'llm' | 'llm_repaired' | string
  thinkingEnabled?: boolean
  thinkingFallback?: boolean
  answerTimedOut?: boolean
  matchedQuestionCode?: string
  matchedQuestionTitle?: string
  foundryEvidence?: JsonMap
}

export interface RelationSpec {
  id: string
  sourceObject: string
  name: string
  sourceColumn: string
  targetObject: string
  cardinality?: string
  rdfProperty?: string
  raw: string
  valid: boolean
}

export interface ContractExtraction {
  id: string
  status: string
  fileName: string
  filePath?: string
  uploadedAt?: string
  updatedAt?: string
  confirmedAt?: string
  publishStatus?: string
  publishStatusLabel?: string
  pendingPublishAt?: string
  pendingPublishReason?: string
  schemaVersion?: string
  textPreview?: string
  textLength?: number
  extracted?: {
    bundle?: JsonMap
    document?: JsonMap
    contract?: JsonMap
    lines?: JsonMap[]
    paymentMilestones?: JsonMap[]
    deliveryMilestones?: JsonMap[]
    serviceLevelCommitments?: JsonMap[]
    smartCoreFields?: JsonMap[]
    changeEvents?: JsonMap[]
    clauseFacts?: JsonMap[]
    risks?: JsonMap[]
    reviewWarnings?: JsonMap[]
    reviewResolutions?: JsonMap[]
    verification?: JsonMap
  }
  llmExtraction?: JsonMap
  links?: JsonMap[]
  relationCandidates?: JsonMap[]
  relations?: JsonMap[]
  sync?: JsonMap
  publishPreparation?: JsonMap
}

export interface BusinessCustomer {
  id: string
  name: string
  code?: string
  owner?: string
  description?: string
  status?: string
  createdAt?: string
  updatedAt?: string
}

export interface BusinessProject {
  id: string
  customerId: string
  name: string
  code?: string
  owner?: string
  description?: string
  status?: string
  createdAt?: string
  updatedAt?: string
}

export interface BusinessBundle {
  id: string
  customerId?: string
  projectId: string
  name: string
  primaryContractNo?: string
  supplierName?: string
  code?: string
  owner?: string
  description?: string
  status?: string
  createdAt?: string
  updatedAt?: string
}

export interface BusinessContext {
  version?: string
  updatedAt?: string
  customers: BusinessCustomer[]
  projects: BusinessProject[]
  bundles: BusinessBundle[]
}
