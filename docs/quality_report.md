# Foundry 质量报告

- 对象总数：2795
- 质量发现总数：208
- 关系异常对象数：0
- 枚举异常对象数：0
- 业务规则阻断对象数：131

## 按规则统计

- `Q_CERT_EXPIRED`：16
- `R001`：90
- `R002`：12
- `R005`：41
- `R008`：49

## 按对象类型统计

- `Delivery`：41
- `PurchaseOrder`：139
- `QCReport`：12
- `Supplier`：16

## 示例发现

- `Q_CERT_EXPIRED` `Supplier:SUP0001`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0004`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0012`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0014`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0019`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0020`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0022`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0023`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0031`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0032`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0033`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0037`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0039`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0046`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0048`：供应商认证已过期
- `Q_CERT_EXPIRED` `Supplier:SUP0049`：供应商认证已过期
- `R005` `Delivery:DEL000007`：实际交付数量低于订单数量 95%
- `R005` `Delivery:DEL000013`：实际交付数量低于订单数量 95%
- `R005` `Delivery:DEL000028`：实际交付数量低于订单数量 95%
- `R005` `Delivery:DEL000037`：实际交付数量低于订单数量 95%
- 其余 188 条见 MongoDB `quality_findings` 集合。