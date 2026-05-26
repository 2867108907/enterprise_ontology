#!/usr/bin/env python3
"""Run configurable decision rules against Foundry v2 objects.

The first implementation keeps conditions as deterministic Python evaluators
while rule metadata, severity, evidence fields, and recommendations are loaded
from config/decision_models.yaml. This gives the project a rule-model layer
without asking the LLM to infer risk.
"""
from __future__ import annotations

import argparse
import json
from collections import Counter
from datetime import date, datetime
from pathlib import Path
from typing import Any, Callable

import pymongo
import yaml


PROJECT_ROOT = Path(__file__).resolve().parents[1]
DEFAULT_MAPPING = PROJECT_ROOT / "config" / "ontology_mapping.yaml"
DEFAULT_RULES = PROJECT_ROOT / "config" / "decision_models.yaml"
DEFAULT_DOCS = PROJECT_ROOT / "docs"
DEFAULT_OUTPUT = PROJECT_ROOT / "output"


def load_yaml(path: Path) -> dict[str, Any]:
    with path.open("r", encoding="utf-8") as f:
        return yaml.safe_load(f)


def connect_mongo(config: dict[str, Any]):
    client = pymongo.MongoClient(config["mongodb"]["uri"])
    return client[config["mongodb"]["database"]]


def collection_name(mapping: dict[str, Any], key: str, fallback: str) -> str:
    return mapping.get("mongodb", {}).get("collections", {}).get(key, fallback)


def parse_date(value: Any) -> date | None:
    if value is None:
        return None
    if isinstance(value, date):
        return value
    if isinstance(value, str) and len(value) >= 10:
        try:
            return date.fromisoformat(value[:10])
        except ValueError:
            return None
    return None


def object_index(objects: list[dict[str, Any]]) -> dict[str, dict[str, Any]]:
    return {obj["objectKey"]: obj for obj in objects}


def rule_by_code(rules_config: dict[str, Any]) -> dict[str, dict[str, Any]]:
    return {rule["code"]: rule for rule in rules_config.get("rules", [])}


def has_iso9001(certification: str | None) -> bool:
    return certification in {"cert_iso9001", "cert_iso9001_iso14001"}


def rule_enabled(rule: dict[str, Any]) -> bool:
    return str(rule.get("status", "Published")).lower() in {"published", "active", "enabled"}


def make_finding(rule: dict[str, Any], target: dict[str, Any], evidence: dict[str, Any], related: list[str] | None = None) -> dict[str, Any]:
    rule_code = rule["code"]
    target_key = target["objectKey"]
    return {
        "findingKey": f"{rule_code}:{target_key}",
        "findingType": "RuleFinding",
        "ruleCode": rule_code,
        "ruleName": rule["name"],
        "ruleDomain": rule.get("domain"),
        "ruleVersion": rule.get("version"),
        "severity": rule["severity"],
        "targetObject": target_key,
        "targetType": target["objectType"],
        "relatedObjects": related or [],
        "condition": rule.get("condition"),
        "evidenceFields": rule.get("evidenceFields", []),
        "evidence": evidence,
        "recommendation": rule.get("recommendation"),
        "status": "open",
        "detectedAt": datetime.now().isoformat(timespec="seconds"),
    }


MISSING = object()


def normalize_name(value: str) -> str:
    return "".join(ch for ch in str(value).lower() if ch.isalnum())


def equivalent_name(left: str, right: str) -> bool:
    left_name = normalize_name(left)
    right_name = normalize_name(right)
    if left_name == right_name:
        return True
    return (left_name.endswith("s") and left_name[:-1] == right_name) or (
        right_name.endswith("s") and right_name[:-1] == left_name
    )


def relation_alias(value: str) -> str:
    text = str(value).strip()
    if len(text) > 3 and text.startswith("has") and text[3].isupper():
        return text[3].lower() + text[4:]
    return text


def lookup_named(container: dict[str, Any], field: str) -> Any:
    local_name = field.split(".", 1)[1] if "." in field else field
    names = [local_name, field, relation_alias(local_name), relation_alias(field)]
    for name in names:
        if name in container:
            return container[name]
    for key, value in container.items():
        if any(equivalent_name(key, name) for name in names):
            return value
    return MISSING


def value_contains_key(value: Any, object_key_value: str) -> bool:
    if isinstance(value, list):
        return object_key_value in value
    return value == object_key_value


def collect_join_specs(model: Any) -> list[dict[str, Any]]:
    if not isinstance(model, dict):
        return []
    specs = list(model.get("joins", [])) if isinstance(model.get("joins"), list) else []
    for key in ("all", "any"):
        for item in model.get(key, []) if isinstance(model.get(key), list) else []:
            specs.extend(collect_join_specs(item))
    if "not" in model:
        specs.extend(collect_join_specs(model["not"]))
    return [spec for spec in specs if isinstance(spec, dict)]


def related_objects(rule: dict[str, Any], target: dict[str, Any], idx: dict[str, dict[str, Any]]) -> list[dict[str, Any]]:
    result: list[dict[str, Any]] = []
    seen: set[str] = set()

    def add(obj: dict[str, Any] | None) -> None:
        if not obj:
            return
        key = str(obj.get("objectKey", ""))
        if key and key not in seen:
            seen.add(key)
            result.append(obj)

    joins = collect_join_specs(rule.get("conditionModel"))
    for join in joins:
        relation = relation_alias(str(join.get("relation", "")))
        target_type = str(join.get("targetType", ""))
        relation_value = lookup_named(target.get("relations", {}), relation)
        if relation_value is not MISSING:
            keys = relation_value if isinstance(relation_value, list) else [relation_value]
            for key in keys:
                add(idx.get(str(key)))
            continue

        target_key = str(target.get("objectKey", ""))
        for obj in idx.values():
            if target_type and obj.get("objectType") != target_type:
                continue
            if any(value_contains_key(value, target_key) for value in obj.get("relations", {}).values()):
                add(obj)
    return result


def read_object_field(obj: dict[str, Any], field: str) -> Any:
    value = lookup_named(obj.get("properties", {}), field)
    if value is not MISSING:
        return value
    return lookup_named(obj.get("relations", {}), field)


def field_value(obj: dict[str, Any], field: str, related: list[dict[str, Any]] | None = None) -> Any:
    prefix = field.split(".", 1)[0] if "." in field else ""
    if not prefix or equivalent_name(prefix, str(obj.get("objectType", ""))):
        value = read_object_field(obj, field)
        if value is not MISSING:
            return value
    for related_obj in related or []:
        if prefix and not equivalent_name(prefix, str(related_obj.get("objectType", ""))):
            continue
        value = read_object_field(related_obj, field)
        if value is not MISSING:
            return value
    return None


def comparable(value: Any, op: str, as_of: date) -> Any:
    if value == "business_date":
        return as_of
    if op in {"before", "after", "on_or_before", "on_or_after"}:
        return parse_date(value)
    if isinstance(value, str):
        try:
            return float(value)
        except ValueError:
            return value
    return value


def empty(value: Any) -> bool:
    return value is None or value == "" or value == [] or value == {}


def evaluate_leaf(condition: dict[str, Any], obj: dict[str, Any], as_of: date, related: list[dict[str, Any]] | None = None) -> bool:
    field = str(condition.get("field", "")).strip()
    op = str(condition.get("op", "equals")).strip()
    actual = field_value(obj, field, related)
    expected = condition.get("value")

    if op in {"is_empty", "empty"}:
        return empty(actual)
    if op in {"not_empty", "present"}:
        return not empty(actual)

    left = comparable(actual, op, as_of)
    right = comparable(expected, op, as_of)

    if op in {"equals", "eq"}:
        return left == right
    if op in {"not_equals", "ne"}:
        return left != right
    if op in {"in"}:
        return isinstance(expected, list) and left in expected
    if op in {"not_in"}:
        return isinstance(expected, list) and left not in expected
    if op in {"contains"}:
        return str(right) in str(left)
    if left is None or right is None:
        return False
    if op in {"before", "lt", "less_than"}:
        return left < right
    if op in {"after", "gt", "greater_than"}:
        return left > right
    if op in {"on_or_before", "lte", "less_than_or_equals"}:
        return left <= right
    if op in {"on_or_after", "gte", "greater_than_or_equals"}:
        return left >= right
    return False


def evaluate_condition_model(model: Any, obj: dict[str, Any], as_of: date, related: list[dict[str, Any]] | None = None) -> bool:
    if not isinstance(model, dict) or not model:
        return False
    results: list[bool] = []
    if "all" in model:
        items = model.get("all", [])
        results.append(bool(items) and all(evaluate_condition_model(item, obj, as_of, related) for item in items))
    if "any" in model:
        items = model.get("any", [])
        results.append(bool(items) and any(evaluate_condition_model(item, obj, as_of, related) for item in items))
    if "not" in model:
        results.append(not evaluate_condition_model(model.get("not"), obj, as_of, related))
    if results:
        return all(results)
    return evaluate_leaf(model, obj, as_of, related)


def condition_fields(model: Any) -> list[str]:
    if not isinstance(model, dict):
        return []
    fields: list[str] = []
    if "field" in model:
        fields.append(str(model["field"]))
    for key in ("all", "any"):
        for item in model.get(key, []) if isinstance(model.get(key), list) else []:
            fields.extend(condition_fields(item))
    if "not" in model:
        fields.extend(condition_fields(model["not"]))
    return fields


def generic_evidence(rule: dict[str, Any], target: dict[str, Any], idx: dict[str, dict[str, Any]]) -> dict[str, Any]:
    fields = rule.get("evidenceFields") or condition_fields(rule.get("conditionModel"))
    related = related_objects(rule, target, idx)
    evidence: dict[str, Any] = {}
    for field in fields:
        evidence[str(field)] = field_value(target, str(field), related)
    return evidence


def run_generic_condition_rule(rule: dict[str, Any], objects: list[dict[str, Any]], idx: dict[str, dict[str, Any]], as_of: date) -> list[dict[str, Any]]:
    if not rule_enabled(rule) or not isinstance(rule.get("conditionModel"), dict):
        return []
    target_type = rule.get("targetType")
    if not target_type:
        return []
    findings = []
    for obj in objects:
        if obj.get("objectType") != target_type:
            continue
        related = related_objects(rule, obj, idx)
        if evaluate_condition_model(rule["conditionModel"], obj, as_of, related):
            related_keys = [str(row.get("objectKey")) for row in related if row.get("objectKey")]
            findings.append(make_finding(rule, obj, generic_evidence(rule, obj, idx), related_keys))
    return findings


def run_q_cert_expired(rule: dict[str, Any], objects: list[dict[str, Any]], _idx: dict[str, dict[str, Any]], as_of: date) -> list[dict[str, Any]]:
    findings = []
    for supplier in objects:
        if supplier["objectType"] != "Supplier":
            continue
        cert = supplier["properties"].get("certification")
        expire = parse_date(supplier["properties"].get("certExpireDate"))
        if cert != "cert_none" and expire and expire < as_of:
            findings.append(make_finding(rule, supplier, {
                "certification": cert,
                "certExpireDate": expire.isoformat(),
                "asOf": as_of.isoformat(),
            }))
    return findings


def run_r001(rule: dict[str, Any], objects: list[dict[str, Any]], idx: dict[str, dict[str, Any]], as_of: date) -> list[dict[str, Any]]:
    findings = []
    for order in objects:
        if order["objectType"] != "PurchaseOrder":
            continue
        material = idx.get(order["relations"].get("material", ""))
        supplier = idx.get(order["relations"].get("supplier", ""))
        if not material or not supplier or material["properties"].get("category") != "cat_a":
            continue

        rating = supplier["properties"].get("rating")
        cert = supplier["properties"].get("certification")
        expire = parse_date(supplier["properties"].get("certExpireDate"))
        reasons = []
        if rating == "rating_c":
            reasons.append("供应商评级为 C")
        if not has_iso9001(cert):
            reasons.append("供应商缺少有效 ISO9001 认证")
        if expire and expire < as_of:
            reasons.append("供应商认证已过期")
        if reasons:
            findings.append(make_finding(rule, order, {
                "orderId": order["properties"].get("orderId"),
                "material": material["objectKey"],
                "materialCategory": material["properties"].get("category"),
                "supplier": supplier["objectKey"],
                "supplierRating": rating,
                "supplierCertification": cert,
                "supplierCertExpireDate": expire.isoformat() if expire else None,
                "asOf": as_of.isoformat(),
                "reasons": reasons,
            }, [material["objectKey"], supplier["objectKey"]]))
    return findings


def run_r002(rule: dict[str, Any], objects: list[dict[str, Any]], _idx: dict[str, dict[str, Any]], _as_of: date) -> list[dict[str, Any]]:
    findings = []
    for qc in objects:
        if qc["objectType"] != "QCReport":
            continue
        qc_date = parse_date(qc["properties"].get("qcDate"))
        delivery_date = parse_date(qc["properties"].get("deliveryDate"))
        if qc_date and delivery_date and qc_date > delivery_date:
            findings.append(make_finding(rule, qc, {
                "qcId": qc["properties"].get("qcId"),
                "qcDate": qc_date.isoformat(),
                "deliveryDate": delivery_date.isoformat(),
                "delivery": qc["relations"].get("delivery"),
            }, [qc["relations"].get("delivery")]))
    return findings


def run_r005(rule: dict[str, Any], objects: list[dict[str, Any]], _idx: dict[str, dict[str, Any]], _as_of: date) -> list[dict[str, Any]]:
    findings = []
    for delivery in objects:
        if delivery["objectType"] != "Delivery":
            continue
        delivered = delivery["properties"].get("quantityDelivered")
        ordered = delivery["properties"].get("quantityOrdered")
        shortage = delivery["properties"].get("shortage")
        shortage_by_amount = ordered and delivered is not None and delivered < ordered * 0.95
        if shortage or shortage_by_amount:
            shortage_rate = None
            if ordered:
                shortage_rate = round(1 - (delivered / ordered), 4)
            findings.append(make_finding(rule, delivery, {
                "deliveryId": delivery["properties"].get("deliveryId"),
                "quantityDelivered": delivered,
                "quantityOrdered": ordered,
                "shortage": shortage,
                "shortageRate": shortage_rate,
            }, [delivery["relations"].get("order"), delivery["relations"].get("supplier"), delivery["relations"].get("material")]))
    return findings


def run_r006(rule: dict[str, Any], objects: list[dict[str, Any]], _idx: dict[str, dict[str, Any]], _as_of: date) -> list[dict[str, Any]]:
    findings = []
    for material in objects:
        if material["objectType"] != "Material":
            continue
        if material["properties"].get("category") == "cat_a" and not material["relations"].get("backupSupplier"):
            findings.append(make_finding(rule, material, {
                "materialId": material["properties"].get("materialId"),
                "category": material["properties"].get("category"),
                "backupSupplier": material["relations"].get("backupSupplier"),
            }, [material["relations"].get("primarySupplier")]))
    return findings


def run_r008(rule: dict[str, Any], objects: list[dict[str, Any]], idx: dict[str, dict[str, Any]], _as_of: date) -> list[dict[str, Any]]:
    findings = []
    for order in objects:
        if order["objectType"] != "PurchaseOrder" or order["properties"].get("status") != "status_settled":
            continue
        delivery_keys = order["relations"].get("deliveries") or []
        qc_decisions = []
        passed = False
        related = []
        for delivery_key in delivery_keys:
            delivery = idx.get(delivery_key)
            if not delivery:
                continue
            related.append(delivery_key)
            qc_key = delivery["relations"].get("qcReport")
            if not qc_key:
                qc_decisions.append({"delivery": delivery_key, "qcReport": None, "decision": None})
                continue
            qc = idx.get(qc_key)
            related.append(qc_key)
            decision = qc["properties"].get("decision") if qc else None
            qc_decisions.append({"delivery": delivery_key, "qcReport": qc_key, "decision": decision})
            if decision == "qc_pass":
                passed = True
        if not passed:
            findings.append(make_finding(rule, order, {
                "orderId": order["properties"].get("orderId"),
                "status": order["properties"].get("status"),
                "deliveries": delivery_keys,
                "qcDecisions": qc_decisions,
            }, related))
    return findings


RUNNERS: dict[str, Callable[[dict[str, Any], list[dict[str, Any]], dict[str, dict[str, Any]], date], list[dict[str, Any]]]] = {
    "Q_CERT_EXPIRED": run_q_cert_expired,
    "R001": run_r001,
    "R002": run_r002,
    "R005": run_r005,
    "R006": run_r006,
    "R008": run_r008,
}


def write_report(path: Path, findings: list[dict[str, Any]]) -> None:
    by_rule = Counter(finding["ruleCode"] for finding in findings)
    by_severity = Counter(finding["severity"] for finding in findings)
    lines = [
        "# 规则命中报告",
        "",
        f"- 命中总数：{len(findings)}",
        "",
        "## 按规则统计",
        "",
    ]
    for rule, count in sorted(by_rule.items()):
        lines.append(f"- `{rule}`：{count}")
    lines.extend(["", "## 按严重等级统计", ""])
    for severity, count in sorted(by_severity.items()):
        lines.append(f"- `{severity}`：{count}")
    lines.extend(["", "## 示例命中", ""])
    for finding in findings[:30]:
        lines.append(f"- `{finding['ruleCode']}` `{finding['targetObject']}`：{finding['ruleName']}，建议：{finding['recommendation']}")
    path.write_text("\n".join(lines), encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description="Run decision rules against Foundry v2 objects.")
    parser.add_argument("--mapping", default=str(DEFAULT_MAPPING))
    parser.add_argument("--rules", default=str(DEFAULT_RULES))
    parser.add_argument("--as-of", default=date.today().isoformat())
    parser.add_argument("--output-dir", default=str(DEFAULT_OUTPUT))
    parser.add_argument("--docs-dir", default=str(DEFAULT_DOCS))
    args = parser.parse_args()

    mapping = load_yaml(Path(args.mapping))
    rules_config = load_yaml(Path(args.rules))
    as_of = date.fromisoformat(args.as_of)

    db = connect_mongo(mapping)
    objects = list(db[collection_name(mapping, "objects", "objects")].find({}, {"_id": 0}))
    idx = object_index(objects)
    rules = rule_by_code(rules_config)

    findings: list[dict[str, Any]] = []
    for code, runner in RUNNERS.items():
        if code in rules and rule_enabled(rules[code]):
            findings.extend(runner(rules[code], objects, idx, as_of))
    for code, rule in rules.items():
        if code not in RUNNERS:
            findings.extend(run_generic_condition_rule(rule, objects, idx, as_of))

    findings.sort(key=lambda f: (f["ruleCode"], f["targetObject"]))

    col = db[collection_name(mapping, "rule_findings", "rule_findings")]
    col.delete_many({})
    if findings:
        col.insert_many(findings)
    col.create_index("findingKey", unique=True)
    col.create_index("ruleCode")
    col.create_index("targetObject")
    col.create_index("severity")

    docs_dir = Path(args.docs_dir)
    output_dir = Path(args.output_dir)
    docs_dir.mkdir(parents=True, exist_ok=True)
    output_dir.mkdir(parents=True, exist_ok=True)
    write_report(docs_dir / "rule_findings_report.md", findings)
    (output_dir / "rule_findings_summary.json").write_text(json.dumps({
        "findingCount": len(findings),
        "byRule": dict(Counter(f["ruleCode"] for f in findings)),
        "bySeverity": dict(Counter(f["severity"] for f in findings)),
        "generatedAt": datetime.now().isoformat(timespec="seconds"),
    }, ensure_ascii=False, indent=2), encoding="utf-8")

    print(json.dumps({
        "ruleFindingCount": len(findings),
        "byRule": dict(Counter(f["ruleCode"] for f in findings)),
        "collection": f"{mapping['mongodb']['database']}.{collection_name(mapping, 'rule_findings', 'rule_findings')}",
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
