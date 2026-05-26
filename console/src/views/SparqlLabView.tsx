import { PlayCircleOutlined } from '@ant-design/icons'
import { Button, Card, Input, Space, Table, Tag, message } from 'antd'
import { useState } from 'react'
import { api } from '../api/client'
import type { SparqlResponse } from '../types'

const defaultQuery = `PREFIX bm: <http://www.semanticweb.org/business-mock/ontology#>

SELECT ?contractNo ?paymentId ?sequence ?trigger ?amount ?paymentStatus ?invoiceNo ?invoiceStatus ?collectedAmount
WHERE {
  ?payment a bm:PaymentMilestone ;
           bm:hasPaymentId ?paymentId ;
           bm:hasSequenceNo ?sequence ;
           bm:hasTriggerCondition ?trigger ;
           bm:hasPlannedAmount ?amount ;
           bm:hasPaymentStatus ?paymentStatus ;
           bm:hasContract ?contract .
  ?contract bm:hasContractNo ?contractNo .
  OPTIONAL {
    ?invoice a bm:Invoice ;
             bm:hasPayment ?payment ;
             bm:hasInvoiceNo ?invoiceNo ;
             bm:hasInvoiceStatus ?invoiceStatus ;
             bm:hasCollectedAmount ?collectedAmount .
  }
}
ORDER BY ?contractNo ?sequence
LIMIT 20`

export function SparqlLabView() {
  const [query, setQuery] = useState(defaultQuery)
  const [result, setResult] = useState<SparqlResponse | null>(null)
  const [loading, setLoading] = useState(false)

  async function runQuery() {
    setLoading(true)
    try {
      setResult(await api.sparql(query, 100))
    } catch (error) {
      message.error(error instanceof Error ? error.message : 'SPARQL 执行失败')
    } finally {
      setLoading(false)
    }
  }

  const columns = (result?.variables || []).map((variable) => ({
    title: variable,
    dataIndex: variable,
    ellipsis: true,
  }))

  return (
    <div className="view-stack">
      <Card title="图谱查询编辑器" className="surface-card" extra={<Tag color="blue">关系图谱</Tag>}>
        <Input.TextArea className="sparql-editor" value={query} onChange={(event) => setQuery(event.target.value)} />
        <Space className="section-gap">
          <Button type="primary" icon={<PlayCircleOutlined />} onClick={runQuery} loading={loading}>
            执行查询
          </Button>
          <Button onClick={() => setResult(null)}>清空结果</Button>
        </Space>
      </Card>
      <Card title={`查询结果 ${result ? `· ${result.rowCount} 行` : ''}`} className="surface-card">
        <Table
          size="small"
          rowKey={(_, index) => String(index)}
          dataSource={result?.rows || []}
          columns={columns}
          pagination={{ pageSize: 12 }}
          scroll={{ x: true }}
        />
      </Card>
    </div>
  )
}
