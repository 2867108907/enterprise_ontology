#!/usr/bin/env python3
"""Build the Foundry object layer from MySQL business_mock data.

This script intentionally keeps two zones in MongoDB:
1. raw_snapshots: complete source rows, with no business-field loss.
2. objects: canonical business objects with properties, relations, source,
   quality, and ontology mapping metadata.
"""
from __future__ import annotations

import argparse
import json
from collections import Counter, defaultdict
from copy import deepcopy
from dataclasses import dataclass
from datetime import date, datetime
from decimal import Decimal
from pathlib import Path
from typing import Any

import pymongo
import pymysql
import yaml


PROJECT_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_CONFIG = PROJECT_ROOT / "config" / "ontology_mapping.yaml"
DEFAULT_OUTPUT_DIR = PROJECT_ROOT / "output"
DEFAULT_DOCS_DIR = PROJECT_ROOT / "docs"


@dataclass(frozen=True)
class SourceRef:
    system: str
    database: str
    table: str
    pk: str
    synced_at: str


def load_config(path: Path) -> dict[str, Any]:
    with path.open("r", encoding="utf-8") as f:
        return yaml.safe_load(f)


def connect_mysql(config: dict[str, Any]):
    return pymysql.connect(
        host=config["host"],
        port=int(config["port"]),
        user=config["user"],
        password=config.get("password", ""),
        database=config["database"],
        charset=config.get("charset", "utf8mb4"),
        cursorclass=pymysql.cursors.DictCursor,
    )


def connect_mongo(config: dict[str, Any]):
    client = pymongo.MongoClient(config["uri"])
    return client[config["database"]]


def clean_value(value: Any) -> Any:
    if value is None:
        return None
    if isinstance(value, Decimal):
        return decimal_to_string(value)
    if isinstance(value, (datetime, date)):
        return value.isoformat()
    if isinstance(value, bytes):
        return value.decode("utf-8", errors="replace")
    if isinstance(value, dict):
        return {k: clean_value(v) for k, v in value.items()}
    if isinstance(value, list):
        return [clean_value(v) for v in value]
    return value


def decimal_to_string(value: Decimal) -> str:
    return format(value, "f")


def parse_date(value: Any) -> date | None:
    if value is None:
        return None
    if isinstance(value, datetime):
        return value.date()
    if isinstance(value, date):
        return value
    if isinstance(value, str):
        return date.fromisoformat(value[:10])
    return None


def object_key(object_type: str, object_id: Any) -> str | None:
    if object_id is None:
        return None
    return f"{object_type}:{object_id}"


def fetch_tables(mysql_conn, objects_config: dict[str, Any]) -> dict[str, list[dict[str, Any]]]:
    tables: dict[str, list[dict[str, Any]]] = {}
    with mysql_conn.cursor() as cur:
        for object_config in objects_config.values():
            table = object_config["table"]
            cur.execute(f"SELECT * FROM `{table}`")
            tables[table] = list(cur.fetchall())
    return tables


def table_columns(mysql_conn, database: str, tables: list[str]) -> dict[str, list[str]]:
    placeholders = ",".join(["%s"] * len(tables))
    sql = f"""
        SELECT TABLE_NAME, COLUMN_NAME
        FROM information_schema.COLUMNS
        WHERE TABLE_SCHEMA=%s AND TABLE_NAME IN ({placeholders})
        ORDER BY TABLE_NAME, ORDINAL_POSITION
    """
    columns: dict[str, list[str]] = defaultdict(list)
    with mysql_conn.cursor() as cur:
        cur.execute(sql, [database, *tables])
        for row in cur.fetchall():
            columns[row["TABLE_NAME"]].append(row["COLUMN_NAME"])
    return dict(columns)


def convert_property(raw_value: Any, prop_config: dict[str, Any], enums: dict[str, Any]) -> tuple[Any, list[dict[str, Any]]]:
    issues: list[dict[str, Any]] = []
    prop_type = prop_config["type"]

    if raw_value is None:
        return None, issues

    try:
        if prop_type == "enum":
            enum_name = prop_config["enum"]
            enum_code = enums.get(enum_name, {}).get(raw_value)
            if enum_code is None:
                issues.append(
                    {
                        "kind": "enum_unmapped",
                        "message": f"枚举值未映射: {enum_name}={raw_value}",
                        "rawValue": clean_value(raw_value),
                    }
                )
                return clean_value(raw_value), issues
            return enum_code, issues
        if prop_type == "integer":
            return int(raw_value), issues
        if prop_type == "decimal":
            return decimal_to_string(Decimal(str(raw_value))), issues
        if prop_type == "boolean":
            return bool(raw_value), issues
        if prop_type == "date":
            return clean_value(raw_value), issues
        return clean_value(raw_value), issues
    except Exception as exc:  # noqa: BLE001
        issues.append(
            {
                "kind": "type_conversion_failed",
                "message": f"字段类型转换失败: {prop_config['column']} -> {prop_type}: {exc}",
                "rawValue": clean_value(raw_value),
            }
        )
        return clean_value(raw_value), issues


def build_indexes(config: dict[str, Any], tables: dict[str, list[dict[str, Any]]]) -> tuple[dict[str, set[str]], dict[str, dict[str, dict[str, Any]]]]:
    id_sets: dict[str, set[str]] = {}
    row_by_type_id: dict[str, dict[str, dict[str, Any]]] = {}

    for object_type, object_config in config["objects"].items():
        table = object_config["table"]
        pk = object_config["pk"]
        row_by_type_id[object_type] = {str(row[pk]): row for row in tables[table]}
        id_sets[object_type] = set(row_by_type_id[object_type].keys())

    return id_sets, row_by_type_id


def build_inverse_lookup(config: dict[str, Any], tables: dict[str, list[dict[str, Any]]]) -> dict[tuple[str, str], dict[str, list[dict[str, Any]]]]:
    needed: set[tuple[str, str]] = set()
    for object_config in config["objects"].values():
        for relation in object_config.get("relations", {}).values():
            if "inverse_table" in relation:
                needed.add((relation["inverse_table"], relation["inverse_column"]))

    lookup: dict[tuple[str, str], dict[str, list[dict[str, Any]]]] = {}
    for table, column in needed:
        by_value: dict[str, list[dict[str, Any]]] = defaultdict(list)
        for row in tables[table]:
            if row.get(column) is not None:
                by_value[str(row[column])].append(row)
        lookup[(table, column)] = dict(by_value)
    return lookup


def empty_quality() -> dict[str, Any]:
    return {
        "primaryKeyValid": True,
        "enumValid": True,
        "relationValid": True,
        "typeValid": True,
        "dateValid": True,
        "businessRuleValid": True,
        "warnings": [],
        "violations": [],
    }


def add_finding(obj: dict[str, Any], finding: dict[str, Any]) -> None:
    severity = finding.get("severity", "warning")
    if severity == "blocking":
        obj["quality"]["businessRuleValid"] = False
        obj["quality"]["violations"].append(finding)
    else:
        obj["quality"]["warnings"].append(finding)


def source_ref(database: str, table: str, pk: Any, synced_at: str) -> dict[str, Any]:
    return {
        "system": database,
        "database": database,
        "table": table,
        "pk": str(pk),
        "syncedAt": synced_at,
    }


def build_objects(config: dict[str, Any], tables: dict[str, list[dict[str, Any]]], synced_at: str) -> tuple[list[dict[str, Any]], list[dict[str, Any]]]:
    id_sets, _ = build_indexes(config, tables)
    inverse_lookup = build_inverse_lookup(config, tables)
    objects: list[dict[str, Any]] = []
    raw_snapshots: list[dict[str, Any]] = []
    database = config["mysql"]["database"]
    enums = config["enums"]

    type_by_table = {v["table"]: k for k, v in config["objects"].items()}
    pk_by_type = {k: v["pk"] for k, v in config["objects"].items()}

    for object_type, object_config in config["objects"].items():
        table = object_config["table"]
        pk_col = object_config["pk"]

        for row in tables[table]:
            object_id = str(row[pk_col])
            key = object_key(object_type, object_id)
            quality = empty_quality()
            property_mapping: dict[str, str] = {}
            relation_mapping: dict[str, str] = {}

            properties: dict[str, Any] = {}
            field_lineage: dict[str, str] = {}
            for prop_name, prop_config in object_config.get("properties", {}).items():
                column = prop_config["column"]
                converted, issues = convert_property(row.get(column), prop_config, enums)
                properties[prop_name] = converted
                property_mapping[prop_name] = prop_config["rdf_property"]
                field_lineage[f"properties.{prop_name}"] = f"{table}.{column}"

                for issue in issues:
                    quality["enumValid"] = False if issue["kind"] == "enum_unmapped" else quality["enumValid"]
                    quality["typeValid"] = False if issue["kind"] == "type_conversion_failed" else quality["typeValid"]
                    quality["warnings"].append(
                        {
                            "ruleId": "MAPPING",
                            "severity": "warning",
                            **issue,
                        }
                    )

            relations: dict[str, Any] = {}
            for relation_name, relation_config in object_config.get("relations", {}).items():
                target_type = relation_config["target_type"]
                rdf_property = relation_config["rdf_property"]
                relation_mapping[relation_name] = rdf_property

                if "column" in relation_config:
                    column = relation_config["column"]
                    raw_target_id = row.get(column)
                    field_lineage[f"relations.{relation_name}"] = f"{table}.{column}"
                    target_key = object_key(target_type, raw_target_id)
                    if raw_target_id is None:
                        relations[relation_name] = None
                        if not relation_config.get("nullable", False):
                            quality["relationValid"] = False
                            quality["warnings"].append(
                                {
                                    "ruleId": "RELATION",
                                    "severity": "warning",
                                    "message": f"必填关系为空: {relation_name}",
                                }
                            )
                    else:
                        relations[relation_name] = target_key
                        if str(raw_target_id) not in id_sets.get(target_type, set()):
                            quality["relationValid"] = False
                            quality["warnings"].append(
                                {
                                    "ruleId": "RELATION",
                                    "severity": "warning",
                                    "message": f"关系目标不存在: {relation_name} -> {target_key}",
                                }
                            )
                    continue

                inverse_table = relation_config["inverse_table"]
                inverse_column = relation_config["inverse_column"]
                target_pk = pk_by_type[target_type]
                matches = inverse_lookup.get((inverse_table, inverse_column), {}).get(object_id, [])
                target_keys = [object_key(target_type, match[target_pk]) for match in matches]
                field_lineage[f"relations.{relation_name}"] = f"{inverse_table}.{inverse_column}"

                if relation_config.get("cardinality") == "one":
                    relations[relation_name] = target_keys[0] if target_keys else None
                    if len(target_keys) > 1:
                        quality["relationValid"] = False
                        quality["warnings"].append(
                            {
                                "ruleId": "RELATION",
                                "severity": "warning",
                                "message": f"一对一关系出现多个目标: {relation_name}",
                                "targets": target_keys,
                            }
                        )
                    if not target_keys and not relation_config.get("nullable", False):
                        quality["relationValid"] = False
                else:
                    relations[relation_name] = target_keys

            label = f"{object_config['label']} {object_id}"
            source = source_ref(database, table, object_id, synced_at)
            obj = {
                "objectKey": key,
                "objectId": object_id,
                "objectType": object_type,
                "label": label,
                "properties": properties,
                "relations": relations,
                "raw": clean_value(row),
                "source": source,
                "quality": quality,
                "ontology": {
                    "namespace": config["namespace"],
                    "class": object_config["rdf_class"],
                    "propertyMapping": property_mapping,
                    "relationMapping": relation_mapping,
                },
                "fieldLineage": field_lineage,
            }
            objects.append(obj)
            raw_snapshots.append(
                {
                    "snapshotKey": f"{table}:{object_id}",
                    "source": source,
                    "objectKey": key,
                    "objectType": object_type,
                    "raw": clean_value(row),
                }
            )

    return objects, raw_snapshots


def index_objects(objects: list[dict[str, Any]]) -> dict[str, dict[str, Any]]:
    return {obj["objectKey"]: obj for obj in objects}


def enum_has_iso9001(cert_code: str | None) -> bool:
    return cert_code in {"cert_iso9001", "cert_iso9001_iso14001"}


def apply_business_rules(objects: list[dict[str, Any]], as_of: date) -> list[dict[str, Any]]:
    obj_index = index_objects(objects)
    findings: list[dict[str, Any]] = []

    def record(obj: dict[str, Any], rule_id: str, rule_name: str, severity: str, message: str, evidence: dict[str, Any] | None = None) -> None:
        finding = {
            "findingKey": f"{rule_id}:{obj['objectKey']}:{len(findings) + 1}",
            "objectKey": obj["objectKey"],
            "objectType": obj["objectType"],
            "ruleId": rule_id,
            "ruleName": rule_name,
            "severity": severity,
            "message": message,
            "evidence": evidence or {},
            "detectedAt": datetime.now().isoformat(timespec="seconds"),
        }
        add_finding(obj, finding)
        findings.append(finding)

    for obj in objects:
        if obj["objectType"] == "Supplier":
            cert = obj["properties"].get("certification")
            expire = parse_date(obj["properties"].get("certExpireDate"))
            if cert != "cert_none" and expire and expire < as_of:
                record(
                    obj,
                    "Q_CERT_EXPIRED",
                    "供应商认证过期",
                    "warning",
                    "供应商认证已过期",
                    {"certification": cert, "certExpireDate": expire.isoformat(), "asOf": as_of.isoformat()},
                )

        if obj["objectType"] == "Material":
            category = obj["properties"].get("category")
            backup = obj["relations"].get("backupSupplier")
            if category == "cat_a" and not backup:
                record(
                    obj,
                    "R006",
                    "A类物料备用供应商缺失",
                    "blocking",
                    "A类物料必须设置备用供应商",
                    {"category": category},
                )

        if obj["objectType"] == "Delivery":
            delivered = obj["properties"].get("quantityDelivered")
            ordered = obj["properties"].get("quantityOrdered")
            shortage = obj["properties"].get("shortage")
            if ordered and delivered is not None and delivered < ordered * 0.95:
                record(
                    obj,
                    "R005",
                    "交付短缺索赔触发",
                    "warning",
                    "实际交付数量低于订单数量 95%",
                    {"quantityDelivered": delivered, "quantityOrdered": ordered},
                )
            elif shortage:
                record(
                    obj,
                    "R005",
                    "交付短缺索赔触发",
                    "warning",
                    "交付记录已标记短缺",
                    {"shortage": shortage},
                )

        if obj["objectType"] == "QCReport":
            qc_date = parse_date(obj["properties"].get("qcDate"))
            delivery_date = parse_date(obj["properties"].get("deliveryDate"))
            if qc_date and delivery_date and qc_date > delivery_date:
                obj["quality"]["dateValid"] = False
                record(
                    obj,
                    "R002",
                    "质检时序合规",
                    "warning",
                    "质检日期晚于交付日期",
                    {"qcDate": qc_date.isoformat(), "deliveryDate": delivery_date.isoformat()},
                )

    for obj in objects:
        if obj["objectType"] != "PurchaseOrder":
            continue

        material = obj_index.get(obj["relations"].get("material", ""))
        supplier = obj_index.get(obj["relations"].get("supplier", ""))

        if material and supplier and material["properties"].get("category") == "cat_a":
            rating = supplier["properties"].get("rating")
            cert = supplier["properties"].get("certification")
            expire = parse_date(supplier["properties"].get("certExpireDate"))
            invalid_reasons: list[str] = []
            if rating == "rating_c":
                invalid_reasons.append("供应商评级为 C")
            if cert == "cert_none" or not enum_has_iso9001(cert):
                invalid_reasons.append("供应商缺少有效 ISO9001 认证")
            if expire and expire < as_of:
                invalid_reasons.append("供应商认证已过期")
            if invalid_reasons:
                record(
                    obj,
                    "R001",
                    "A类物料供应商资质合规",
                    "blocking",
                    "A类物料订单供应商资质不合规",
                    {
                        "material": material["objectKey"],
                        "supplier": supplier["objectKey"],
                        "reasons": invalid_reasons,
                    },
                )

        if obj["properties"].get("status") == "status_settled":
            passed = False
            delivery_keys = obj["relations"].get("deliveries") or []
            for delivery_key in delivery_keys:
                delivery = obj_index.get(delivery_key)
                qc_key = delivery["relations"].get("qcReport") if delivery else None
                qc = obj_index.get(qc_key) if qc_key else None
                if qc and qc["properties"].get("decision") == "qc_pass":
                    passed = True
                    break
            if not passed:
                record(
                    obj,
                    "R008",
                    "结算前置条件校验",
                    "blocking",
                    "已结算订单不存在质检通过报告",
                    {"status": obj["properties"].get("status"), "deliveries": delivery_keys},
                )

    return findings


def mapped_columns(config: dict[str, Any]) -> dict[str, set[str]]:
    result: dict[str, set[str]] = defaultdict(set)
    for object_config in config["objects"].values():
        table = object_config["table"]
        for prop in object_config.get("properties", {}).values():
            result[table].add(prop["column"])
        for relation in object_config.get("relations", {}).values():
            if "column" in relation:
                result[table].add(relation["column"])
    return dict(result)


def write_unmapped_report(path: Path, columns: dict[str, list[str]], mapped: dict[str, set[str]]) -> None:
    lines = [
        "# 未映射字段报告",
        "",
        "说明：未映射字段不会丢失，它们仍完整保存在 Foundry 对象的 `raw` 中。本报告用于判断哪些字段暂未进入 `properties` 或 `relations`。",
        "",
    ]
    for table, table_columns in sorted(columns.items()):
        missing = [col for col in table_columns if col not in mapped.get(table, set())]
        lines.append(f"## {table}")
        if missing:
            for col in missing:
                lines.append(f"- `{col}`")
        else:
            lines.append("- 无")
        lines.append("")
    path.write_text("\n".join(lines), encoding="utf-8")


def write_quality_report(path: Path, objects: list[dict[str, Any]], findings: list[dict[str, Any]]) -> None:
    by_rule = Counter(f["ruleId"] for f in findings)
    by_type = Counter(f["objectType"] for f in findings)
    invalid_relation = sum(1 for obj in objects if not obj["quality"]["relationValid"])
    invalid_enum = sum(1 for obj in objects if not obj["quality"]["enumValid"])
    invalid_rule = sum(1 for obj in objects if not obj["quality"]["businessRuleValid"])

    lines = [
        "# Foundry 质量报告",
        "",
        f"- 对象总数：{len(objects)}",
        f"- 质量发现总数：{len(findings)}",
        f"- 关系异常对象数：{invalid_relation}",
        f"- 枚举异常对象数：{invalid_enum}",
        f"- 业务规则阻断对象数：{invalid_rule}",
        "",
        "## 按规则统计",
        "",
    ]
    if by_rule:
        for rule_id, count in sorted(by_rule.items()):
            lines.append(f"- `{rule_id}`：{count}")
    else:
        lines.append("- 无")
    lines.extend(["", "## 按对象类型统计", ""])
    if by_type:
        for object_type, count in sorted(by_type.items()):
            lines.append(f"- `{object_type}`：{count}")
    else:
        lines.append("- 无")
    lines.extend(["", "## 示例发现", ""])
    for finding in findings[:20]:
        lines.append(f"- `{finding['ruleId']}` `{finding['objectKey']}`：{finding['message']}")
    if len(findings) > 20:
        lines.append(f"- 其余 {len(findings) - 20} 条见 MongoDB `quality_findings` 集合。")
    path.write_text("\n".join(lines), encoding="utf-8")


def write_summary(path: Path, objects: list[dict[str, Any]], raw_snapshots: list[dict[str, Any]], findings: list[dict[str, Any]], db_name: str) -> None:
    summary = {
        "mongoDatabase": db_name,
        "objectCount": len(objects),
        "rawSnapshotCount": len(raw_snapshots),
        "qualityFindingCount": len(findings),
        "objectsByType": dict(Counter(obj["objectType"] for obj in objects)),
        "findingsByRule": dict(Counter(f["ruleId"] for f in findings)),
        "generatedAt": datetime.now().isoformat(timespec="seconds"),
    }
    path.write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")


def write_sample(path: Path, objects: list[dict[str, Any]], object_key_value: str) -> None:
    for obj in objects:
        if obj["objectKey"] == object_key_value:
            path.write_text(json.dumps(obj, ensure_ascii=False, indent=2), encoding="utf-8")
            return


def load_to_mongo(db, collections: dict[str, str], objects: list[dict[str, Any]], raw_snapshots: list[dict[str, Any]], findings: list[dict[str, Any]], run_doc: dict[str, Any]) -> None:
    object_col = db[collections["objects"]]
    raw_col = db[collections["raw"]]
    quality_col = db[collections["quality"]]
    runs_col = db[collections["runs"]]

    object_col.delete_many({})
    raw_col.delete_many({})
    quality_col.delete_many({})

    if objects:
        object_col.insert_many(deepcopy(objects))
    if raw_snapshots:
        raw_col.insert_many(deepcopy(raw_snapshots))
    if findings:
        quality_col.insert_many(deepcopy(findings))
    runs_col.insert_one(deepcopy(run_doc))

    object_col.create_index("objectKey", unique=True)
    object_col.create_index("objectType")
    object_col.create_index("source.table")
    raw_col.create_index("snapshotKey", unique=True)
    quality_col.create_index("ruleId")
    quality_col.create_index("objectKey")


def main() -> int:
    parser = argparse.ArgumentParser(description="Build Foundry v2 object layer.")
    parser.add_argument("--config", default=str(DEFAULT_CONFIG), help="Path to ontology mapping YAML.")
    parser.add_argument("--as-of", default=date.today().isoformat(), help="Business date for quality checks, YYYY-MM-DD.")
    parser.add_argument("--output-dir", default=str(DEFAULT_OUTPUT_DIR), help="Directory for JSON summaries and samples.")
    parser.add_argument("--docs-dir", default=str(DEFAULT_DOCS_DIR), help="Directory for quality and mapping reports.")
    parser.add_argument("--dry-run", action="store_true", help="Generate reports without writing MongoDB.")
    args = parser.parse_args()

    config_path = Path(args.config)
    output_dir = Path(args.output_dir)
    docs_dir = Path(args.docs_dir)
    output_dir.mkdir(parents=True, exist_ok=True)
    docs_dir.mkdir(parents=True, exist_ok=True)

    config = load_config(config_path)
    as_of = date.fromisoformat(args.as_of)
    synced_at = datetime.now().isoformat(timespec="seconds")

    mysql_conn = connect_mysql(config["mysql"])
    try:
        tables = fetch_tables(mysql_conn, config["objects"])
        columns = table_columns(mysql_conn, config["mysql"]["database"], list(tables.keys()))
    finally:
        mysql_conn.close()

    objects, raw_snapshots = build_objects(config, tables, synced_at)
    findings = apply_business_rules(objects, as_of)

    write_unmapped_report(docs_dir / "unmapped_fields_report.md", columns, mapped_columns(config))
    write_quality_report(docs_dir / "quality_report.md", objects, findings)
    write_summary(output_dir / "foundry_v2_summary.json", objects, raw_snapshots, findings, config["mongodb"]["database"])
    write_sample(output_dir / "sample_purchase_order_PO000001.json", objects, "PurchaseOrder:PO000001")

    run_doc = {
        "runType": "foundry_object_etl",
        "config": str(config_path),
        "asOf": as_of.isoformat(),
        "syncedAt": synced_at,
        "objectCount": len(objects),
        "rawSnapshotCount": len(raw_snapshots),
        "qualityFindingCount": len(findings),
        "dryRun": args.dry_run,
    }

    if not args.dry_run:
        db = connect_mongo(config["mongodb"])
        load_to_mongo(db, config["mongodb"]["collections"], objects, raw_snapshots, findings, run_doc)

    print(json.dumps(run_doc, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
