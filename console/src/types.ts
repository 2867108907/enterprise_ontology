export type JsonMap = Record<string, unknown>

export interface PropertyType {
  id: string
  name?: string
  label?: string
  rdfProperty?: string
  sourceField?: string
  type?: string
  enumName?: string
  cardinality?: string
  minCardinality?: string | number
  maxCardinality?: string | number
  required?: boolean
  unique?: boolean
  businessKey?: boolean
  raw?: string
}

export interface RelationType {
  id: string
  name?: string
  label?: string
  rdfProperty?: string
  sourceField?: string
  targetObjectType?: string
  cardinality?: string
  minCardinality?: string | number
  maxCardinality?: string | number
  inverseOf?: string
  inverseLabel?: string
  direction?: string
  relationKind?: string
  semanticMeaning?: string
  transitive?: boolean
  propertyChain?: string[]
  raw?: string
}

export interface WorkspaceObject {
  id: string
  displayName?: string
  ontologyLayer?: string
  ontologyLayerId?: string
  subClassOf?: string
  conceptKind?: string
  definition?: string
  axioms?: string[]
  abstractConcept?: boolean
  status?: string
  source?: string
  synonyms?: string[]
  properties?: string[]
  relations?: string[]
  propertyTypes?: PropertyType[]
  relationTypes?: RelationType[]
  metaModelVersion?: string
}

export interface ValueSet {
  id: string
  name?: string
  values?: Record<string, string>
  status?: string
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
  metaModelVersion?: string
  metaModel?: JsonMap
  objectTypeCount?: number
  valueSets?: ValueSet[]
  valueSetCount?: number
  sourceOfTruth?: string
  sourcePath?: string
  authoringMode?: string
}

export interface WorkspaceCatalog {
  mode: string
  activeWorkspaceId: string
  workspaces: Workspace[]
}

export interface OntologySchema {
  namespace: string
  classes: Array<Record<string, string>>
  objectProperties: Array<Record<string, string>>
  datatypeProperties: Array<Record<string, string>>
  enums: Record<string, Array<Record<string, string>>>
}

export interface OntologyInstanceProperty {
  predicate: string
  predicateLabel: string
  value: string
}

export interface OntologyInstance {
  id: string
  label: string
  type: string
  typeLabel: string
  properties: OntologyInstanceProperty[]
}

export interface OntologyInstanceRelation {
  id: string
  source: string
  sourceLabel: string
  predicate: string
  predicateLabel: string
  target: string
  targetLabel: string
  targetType?: string
  targetTypeLabel?: string
  factType?: 'explicit' | 'inferred' | string
  ruleId?: string
  ruleLabel?: string
  evidenceId?: string
  evidenceLabel?: string
  evidencePath?: string
}

export interface OntologyInstanceGraph {
  namespace: string
  generatedAt: string
  mode: string
  summary: JsonMap
  instances: OntologyInstance[]
  relations: OntologyInstanceRelation[]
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
