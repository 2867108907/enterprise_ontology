#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Create a compact semiconductor CIM demo database for the platform workflow.

This database is intentionally small. It models Beijing Keyang as the vendor
for semiconductor manufacturing customers, and keeps EAP/MES/CIM integration
as business-level status data rather than high-volume shop-floor events.
"""

from __future__ import annotations

import argparse
import re
from datetime import date, datetime, timedelta
from decimal import Decimal
from typing import Any

import pymysql


DEFAULT_DB = "cim_demo_mock"
SUPPLIER_NAME = "北京珂阳科技有限公司"

CUSTOMERS = [
    {
        "code": "SEEYA",
        "name": "合肥视涯显示科技有限公司",
        "industry": "12英寸硅基OLED / 半导体显示",
        "region": "安徽合肥",
        "contact": "宋厚阳",
        "project": "CIM/EAP/MES数据对接项目",
        "contract": "CGHT20230135",
        "main_amount": "4695800.00",
        "supp_amount": "1161760.00",
        "service_amount": "254400.00",
        "sign": date(2023, 8, 10),
        "delivery": date(2024, 12, 31),
        "revised_delivery": date(2025, 2, 28),
        "actual_go_live": date(2025, 3, 18),
        "capacity": "10K片/月",
        "eap_types": 18,
        "mes_lots": 224,
        "interface_score": "92.5",
    },
    {
        "code": "SHXL",
        "name": "上海芯澜微电子有限公司",
        "industry": "12英寸特色工艺晶圆制造",
        "region": "上海临港",
        "contact": "陈若楠",
        "project": "临港Fab EAP/MES/CIM集成项目",
        "contract": "KY-CIM-2025-002",
        "main_amount": "3869000.00",
        "supp_amount": "684000.00",
        "service_amount": "198000.00",
        "sign": date(2025, 1, 12),
        "delivery": date(2025, 9, 30),
        "revised_delivery": date(2025, 11, 15),
        "actual_go_live": date(2025, 11, 28),
        "capacity": "20K片/月",
        "eap_types": 26,
        "mes_lots": 318,
        "interface_score": "88.0",
    },
    {
        "code": "SZJH",
        "name": "苏州晶瀚半导体有限公司",
        "industry": "功率器件与模拟芯片制造",
        "region": "江苏苏州",
        "contact": "梁启明",
        "project": "功率线CIM数据贯通项目",
        "contract": "KY-CIM-2025-003",
        "main_amount": "3286000.00",
        "supp_amount": "512000.00",
        "service_amount": "168000.00",
        "sign": date(2025, 2, 5),
        "delivery": date(2025, 10, 15),
        "revised_delivery": date(2025, 11, 30),
        "actual_go_live": date(2025, 12, 8),
        "capacity": "15K片/月",
        "eap_types": 21,
        "mes_lots": 276,
        "interface_score": "91.0",
    },
    {
        "code": "WXCX",
        "name": "无锡创芯集成电路制造有限公司",
        "industry": "12英寸逻辑晶圆制造",
        "region": "江苏无锡",
        "contact": "周文杰",
        "project": "二期CIM与设备自动化扩展项目",
        "contract": "KY-CIM-2025-004",
        "main_amount": "5248000.00",
        "supp_amount": "936000.00",
        "service_amount": "286000.00",
        "sign": date(2025, 2, 28),
        "delivery": date(2025, 12, 31),
        "revised_delivery": date(2026, 2, 15),
        "actual_go_live": None,
        "capacity": "30K片/月",
        "eap_types": 34,
        "mes_lots": 426,
        "interface_score": "86.5",
    },
    {
        "code": "NJXJ",
        "name": "南京矽景先进封装有限公司",
        "industry": "先进封装 / SiP测试",
        "region": "江苏南京",
        "contact": "赵婉清",
        "project": "封装线MES-CIM集成项目",
        "contract": "KY-CIM-2025-005",
        "main_amount": "2972000.00",
        "supp_amount": "438000.00",
        "service_amount": "145000.00",
        "sign": date(2025, 3, 18),
        "delivery": date(2025, 9, 15),
        "revised_delivery": date(2025, 10, 30),
        "actual_go_live": date(2025, 11, 6),
        "capacity": "8KK颗/月",
        "eap_types": 16,
        "mes_lots": 189,
        "interface_score": "94.0",
    },
    {
        "code": "CDHY",
        "name": "成都华曜晶圆科技有限公司",
        "industry": "8英寸功率与模拟晶圆制造",
        "region": "四川成都",
        "contact": "何嘉宁",
        "project": "8英寸线EAP/MES数据平台项目",
        "contract": "KY-CIM-2025-006",
        "main_amount": "3426000.00",
        "supp_amount": "566000.00",
        "service_amount": "172000.00",
        "sign": date(2025, 4, 2),
        "delivery": date(2025, 11, 20),
        "revised_delivery": date(2026, 1, 5),
        "actual_go_live": None,
        "capacity": "18K片/月",
        "eap_types": 23,
        "mes_lots": 241,
        "interface_score": "89.5",
    },
    {
        "code": "WHXC",
        "name": "武汉光谷芯测科技有限公司",
        "industry": "晶圆测试与可靠性实验室",
        "region": "湖北武汉",
        "contact": "杜思源",
        "project": "测试车间CIM数据采集项目",
        "contract": "KY-CIM-2025-007",
        "main_amount": "2188000.00",
        "supp_amount": "326000.00",
        "service_amount": "118000.00",
        "sign": date(2025, 4, 21),
        "delivery": date(2025, 8, 31),
        "revised_delivery": date(2025, 10, 10),
        "actual_go_live": date(2025, 10, 20),
        "capacity": "650台设备",
        "eap_types": 14,
        "mes_lots": 132,
        "interface_score": "95.5",
    },
    {
        "code": "SZYC",
        "name": "深圳粤芯半导体有限公司",
        "industry": "特色工艺与模拟IC制造",
        "region": "广东深圳",
        "contact": "林泽宇",
        "project": "Fab3 CIM/EAP接口升级项目",
        "contract": "KY-CIM-2025-008",
        "main_amount": "4760000.00",
        "supp_amount": "782000.00",
        "service_amount": "236000.00",
        "sign": date(2025, 5, 8),
        "delivery": date(2025, 12, 20),
        "revised_delivery": date(2026, 2, 1),
        "actual_go_live": None,
        "capacity": "25K片/月",
        "eap_types": 31,
        "mes_lots": 366,
        "interface_score": "87.0",
    },
    {
        "code": "XMHC",
        "name": "厦门海辰微显示科技有限公司",
        "industry": "Micro-OLED微显示制造",
        "region": "福建厦门",
        "contact": "黄以晴",
        "project": "微显示线MES/EAP对接项目",
        "contract": "KY-CIM-2025-009",
        "main_amount": "3058000.00",
        "supp_amount": "468000.00",
        "service_amount": "152000.00",
        "sign": date(2025, 5, 26),
        "delivery": date(2025, 10, 31),
        "revised_delivery": date(2025, 12, 15),
        "actual_go_live": date(2025, 12, 28),
        "capacity": "12K片/月",
        "eap_types": 19,
        "mes_lots": 208,
        "interface_score": "93.0",
    },
    {
        "code": "XAQC",
        "name": "西安秦芯功率半导体有限公司",
        "industry": "SiC/GaN功率半导体制造",
        "region": "陕西西安",
        "contact": "马景行",
        "project": "功率半导体CIM一体化项目",
        "contract": "KY-CIM-2025-010",
        "main_amount": "4125000.00",
        "supp_amount": "704000.00",
        "service_amount": "212000.00",
        "sign": date(2025, 6, 10),
        "delivery": date(2026, 1, 31),
        "revised_delivery": date(2026, 3, 15),
        "actual_go_live": None,
        "capacity": "16K片/月",
        "eap_types": 24,
        "mes_lots": 254,
        "interface_score": "90.0",
    },
]

MODULES = [
    ("MOD_CIM", "CIM", "CIM主数据与接口中台", "integration", 1, "live"),
    ("MOD_MES", "MES", "MES批次/工单数据对接", "execution", 1, "live"),
    ("MOD_EAP", "EAP", "EAP设备自动化数据采集", "equipment_automation", 1, "partial_live"),
    ("MOD_SPC_FDC", "SPC_FDC", "SPC/FDC质量数据扩展", "quality", 1, "uat"),
    ("MOD_RMS", "RMS", "RMS配方版本接口", "recipe", 1, "live"),
    ("MOD_SERVICE", "SERVICE", "售后维保服务", "service", 1, "active"),
]


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Initialize compact CIM demo data in MySQL.")
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=3306)
    parser.add_argument("--user", default="root")
    parser.add_argument("--password", default="")
    parser.add_argument("--database", default=DEFAULT_DB)
    parser.add_argument("--reset", action="store_true", help="Drop and recreate the target database.")
    return parser.parse_args()


def ident(name: str) -> str:
    if not re.fullmatch(r"[A-Za-z0-9_]+", name):
        raise ValueError(f"Unsafe MySQL identifier: {name!r}")
    return f"`{name}`"


def connect(args: argparse.Namespace, database: str | None = None):
    return pymysql.connect(
        host=args.host,
        port=args.port,
        user=args.user,
        password=args.password,
        database=database,
        charset="utf8mb4",
        autocommit=True,
        cursorclass=pymysql.cursors.DictCursor,
    )


def d(value: str | int | float) -> Decimal:
    return Decimal(str(value))


def execute_many(cursor, sql: str, rows: list[tuple[Any, ...]]) -> None:
    if rows:
        cursor.executemany(sql, rows)


DDL = [
    """
    CREATE TABLE customers (
      customer_id VARCHAR(40) PRIMARY KEY,
      customer_name VARCHAR(120) NOT NULL,
      industry VARCHAR(80),
      region VARCHAR(80),
      contact_name VARCHAR(80),
      status VARCHAR(30) NOT NULL
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE projects (
      project_id VARCHAR(40) PRIMARY KEY,
      customer_id VARCHAR(40) NOT NULL,
      project_name VARCHAR(120) NOT NULL,
      primary_contract_no VARCHAR(80),
      primary_contract_id VARCHAR(60),
      target_capacity VARCHAR(40),
      planned_go_live DATE,
      revised_go_live DATE,
      actual_go_live DATE,
      project_status VARCHAR(40),
      FOREIGN KEY (customer_id) REFERENCES customers(customer_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE contracts (
      contract_id VARCHAR(60) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      contract_no VARCHAR(80) NOT NULL UNIQUE,
      document_type VARCHAR(40) NOT NULL,
      document_name VARCHAR(160) NOT NULL,
      original_contract_no VARCHAR(80),
      supplier_name VARCHAR(120),
      signed_date DATE,
      amount_tax_included DECIMAL(14,2),
      change_amount_tax_included DECIMAL(14,2),
      effective_amount_tax_included DECIMAL(14,2),
      effective_delivery_date DATE,
      warranty_months INT,
      contract_status VARCHAR(40),
      FOREIGN KEY (project_id) REFERENCES projects(project_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE product_modules (
      module_id VARCHAR(40) PRIMARY KEY,
      module_code VARCHAR(40) NOT NULL UNIQUE,
      module_name VARCHAR(120) NOT NULL,
      module_category VARCHAR(60),
      core_flag TINYINT(1),
      module_status VARCHAR(40)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE contract_relations (
      relation_id VARCHAR(80) PRIMARY KEY,
      source_contract_id VARCHAR(60) NOT NULL,
      target_contract_id VARCHAR(60) NOT NULL,
      relation_type VARCHAR(40) NOT NULL,
      source_contract_no VARCHAR(80),
      target_contract_no VARCHAR(80),
      bundle_id VARCHAR(80),
      relation_status VARCHAR(40),
      confidence DECIMAL(5,2),
      evidence_note VARCHAR(240),
      FOREIGN KEY (source_contract_id) REFERENCES contracts(contract_id),
      FOREIGN KEY (target_contract_id) REFERENCES contracts(contract_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE contract_lines (
      line_id VARCHAR(60) PRIMARY KEY,
      contract_id VARCHAR(60) NOT NULL,
      module_id VARCHAR(40) NOT NULL,
      phase VARCHAR(40),
      line_category VARCHAR(60),
      quantity DECIMAL(12,2),
      unit_basis VARCHAR(40),
      amount_tax_included DECIMAL(14,2),
      line_note VARCHAR(240),
      FOREIGN KEY (contract_id) REFERENCES contracts(contract_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE delivery_milestones (
      milestone_id VARCHAR(60) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      source_contract_no VARCHAR(80),
      source_contract_id VARCHAR(60),
      phase VARCHAR(40),
      milestone_name VARCHAR(160) NOT NULL,
      planned_date DATE,
      actual_date DATE,
      milestone_status VARCHAR(40),
      slippage_reason VARCHAR(240),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (source_contract_id) REFERENCES contracts(contract_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE acceptance_records (
      acceptance_id VARCHAR(60) PRIMARY KEY,
      milestone_id VARCHAR(60),
      module_id VARCHAR(40),
      acceptance_name VARCHAR(160) NOT NULL,
      signed_date DATE,
      result VARCHAR(40),
      remaining_issue_count INT,
      remark VARCHAR(240),
      FOREIGN KEY (milestone_id) REFERENCES delivery_milestones(milestone_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE payment_milestones (
      payment_id VARCHAR(60) PRIMARY KEY,
      contract_id VARCHAR(60) NOT NULL,
      acceptance_id VARCHAR(60),
      sequence_no INT,
      trigger_condition VARCHAR(240),
      planned_amount DECIMAL(14,2),
      due_date DATE,
      payment_status VARCHAR(40),
      mismatch_note VARCHAR(240),
      FOREIGN KEY (contract_id) REFERENCES contracts(contract_id),
      FOREIGN KEY (acceptance_id) REFERENCES acceptance_records(acceptance_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE invoices (
      invoice_id VARCHAR(60) PRIMARY KEY,
      payment_id VARCHAR(60) NOT NULL,
      invoice_no VARCHAR(80) NOT NULL UNIQUE,
      invoice_date DATE,
      invoice_amount DECIMAL(14,2),
      collected_amount DECIMAL(14,2),
      invoice_status VARCHAR(40),
      FOREIGN KEY (payment_id) REFERENCES payment_milestones(payment_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE service_tickets (
      ticket_id VARCHAR(60) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      contract_id VARCHAR(60),
      module_id VARCHAR(40),
      severity VARCHAR(10),
      title VARCHAR(180),
      opened_at DATETIME,
      response_minutes INT,
      resolve_hours DECIMAL(8,2),
      ticket_status VARCHAR(40),
      sla_met TINYINT(1),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (contract_id) REFERENCES contracts(contract_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE module_run_snapshots (
      snapshot_id VARCHAR(60) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      module_id VARCHAR(40) NOT NULL,
      snapshot_date DATE,
      business_metric VARCHAR(80),
      metric_value DECIMAL(14,2),
      metric_unit VARCHAR(40),
      health_status VARCHAR(40),
      summary_note VARCHAR(240),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE system_integrations (
      integration_id VARCHAR(60) PRIMARY KEY,
      project_id VARCHAR(40) NOT NULL,
      module_id VARCHAR(40),
      system_type VARCHAR(20) NOT NULL,
      interface_scope VARCHAR(160),
      source_system VARCHAR(80),
      target_system VARCHAR(80),
      protocol VARCHAR(60),
      connected_object_count INT,
      last_sync_at DATETIME,
      data_quality_score DECIMAL(6,2),
      integration_status VARCHAR(40),
      note VARCHAR(240),
      FOREIGN KEY (project_id) REFERENCES projects(project_id),
      FOREIGN KEY (module_id) REFERENCES product_modules(module_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE demo_notes (
      note_id VARCHAR(60) PRIMARY KEY,
      note_category VARCHAR(60),
      note_text VARCHAR(500)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
]


def create_database(args: argparse.Namespace) -> None:
    db = args.database
    with connect(args) as conn:
        with conn.cursor() as cursor:
            cursor.execute("SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME=%s", (db,))
            exists = cursor.fetchone() is not None
            if exists and not args.reset:
                raise RuntimeError(f"Database {db!r} already exists. Re-run with --reset to recreate it.")
            if exists:
                protected = {"business_mock", "cim_delivery_mock", "eap_operations_mock", "mes_operations_mock"}
                if db.lower() in protected or not db.endswith("_mock"):
                    raise RuntimeError(f"Refusing to drop protected or unexpected database: {db}")
                cursor.execute(f"DROP DATABASE {ident(db)}")
            cursor.execute(f"CREATE DATABASE {ident(db)} DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")
    with connect(args, db) as conn:
        with conn.cursor() as cursor:
            for ddl in DDL:
                cursor.execute(ddl)


def insert_rows(args: argparse.Namespace) -> None:
    with connect(args, args.database) as conn:
        with conn.cursor() as cursor:
            customer_rows: list[tuple[Any, ...]] = []
            project_rows: list[tuple[Any, ...]] = []
            contract_rows: list[tuple[Any, ...]] = []
            contract_relation_rows: list[tuple[Any, ...]] = []
            contract_line_rows: list[tuple[Any, ...]] = []
            delivery_rows: list[tuple[Any, ...]] = []
            acceptance_rows: list[tuple[Any, ...]] = []
            payment_rows: list[tuple[Any, ...]] = []
            invoice_rows: list[tuple[Any, ...]] = []
            ticket_rows: list[tuple[Any, ...]] = []
            snapshot_rows: list[tuple[Any, ...]] = []
            integration_rows: list[tuple[Any, ...]] = []

            for idx, item in enumerate(CUSTOMERS, start=1):
                code = item["code"]
                customer_id = f"CUS_{code}"
                project_id = f"PRJ_{code}_CIM"
                main_contract_id = f"CON_{code}_MAIN"
                supp_contract_id = f"CON_{code}_SUPP"
                service_contract_id = f"CON_{code}_SERVICE"
                main_no = item["contract"]
                supp_no = f"{main_no}-BCXY-001"
                service_no = f"{main_no}-SHXY-001"
                main_amount = d(item["main_amount"])
                supp_amount = d(item["supp_amount"])
                effective_amount = main_amount + supp_amount
                service_amount = d(item["service_amount"])
                go_live_status = "warranty_hypercare" if item["actual_go_live"] else "implementation"
                go_live_basis = item["actual_go_live"] or item["revised_delivery"] + timedelta(days=30)
                connected_eap_types = item["eap_types"] - (2 if d(item["interface_score"]) < d("90") else 0) - (1 if idx % 5 == 0 else 0)
                open_issue_count = 2 if item["actual_go_live"] else 5
                sla_met_flag = 0 if idx % 3 == 0 or d(item["interface_score"]) < d("90") else 1

                customer_rows.append((customer_id, item["name"], item["industry"], item["region"], item["contact"], "active"))
                project_rows.append((
                    project_id,
                    customer_id,
                    item["project"],
                    main_no,
                    main_contract_id,
                    item["capacity"],
                    item["delivery"],
                    item["revised_delivery"],
                    item["actual_go_live"],
                    go_live_status,
                ))
                contract_rows.extend([
                    (main_contract_id, project_id, main_no, "MainContract", f"{item['project']}软件采购主合同", None, SUPPLIER_NAME, item["sign"], main_amount, main_amount, main_amount, item["delivery"], 12, "amended"),
                    (supp_contract_id, project_id, supp_no, "SupplementalAgreement", f"{item['project']}补充协议", main_no, SUPPLIER_NAME, item["sign"] + timedelta(days=120), effective_amount, supp_amount, effective_amount, item["revised_delivery"], 24, "active"),
                    (service_contract_id, project_id, service_no, "ServiceAgreement", f"{item['project']}售后技术服务协议", main_no, SUPPLIER_NAME, item["revised_delivery"] - timedelta(days=20), service_amount, service_amount, service_amount, None, 24, "active"),
                ])
                contract_relation_rows.extend([
                    (
                        f"REL_{code}_SUPP_AMENDS_MAIN",
                        supp_contract_id,
                        main_contract_id,
                        "amends",
                        supp_no,
                        main_no,
                        f"CB_{main_no}",
                        "Confirmed",
                        d("0.96"),
                        "补充协议原合同编号、客户、项目和供应商均匹配主合同。",
                    ),
                    (
                        f"REL_{code}_SERVICE_EXTENDS_MAIN",
                        service_contract_id,
                        main_contract_id,
                        "extendsServiceOf",
                        service_no,
                        main_no,
                        f"CB_{main_no}",
                        "Confirmed",
                        d("0.96"),
                        "售后协议原合同编号、客户、项目和供应商均匹配主合同。",
                    ),
                ])

                contract_line_rows.extend([
                    (f"CL_{code}_MAIN_001", main_contract_id, "MOD_CIM", "一期", "软件", d(1), "套", main_amount * d("0.30"), "CIM主数据、接口编排、接口监控。"),
                    (f"CL_{code}_MAIN_002", main_contract_id, "MOD_MES", "一期", "软件", d(1), "套", main_amount * d("0.27"), "MES批次、工单、WIP、Hold/Release数据对接。"),
                    (f"CL_{code}_MAIN_003", main_contract_id, "MOD_EAP", "一期", "软件", d(item["eap_types"]), "Type", main_amount * d("0.28"), "EAP设备自动化采集、事件与报警映射。"),
                    (f"CL_{code}_MAIN_004", main_contract_id, "MOD_SERVICE", "实施", "实施服务", d(1), "项目", main_amount * d("0.15"), "蓝图、部署、联调、UAT、上线护航。"),
                    (f"CL_{code}_SUPP_001", supp_contract_id, "MOD_SPC_FDC", "补充范围", "软件", d(1), "套", supp_amount * d("0.42"), "SPC/FDC质量追溯数据扩展。"),
                    (f"CL_{code}_SUPP_002", supp_contract_id, "MOD_RMS", "补充范围", "接口", d(1), "项", supp_amount * d("0.28"), "RMS配方版本、下载、比对结果对接。"),
                    (f"CL_{code}_SUPP_003", supp_contract_id, "MOD_EAP", "扩容", "接口", d(max(3, item["eap_types"] // 4)), "Type", supp_amount * d("0.30"), "新增设备Type接入包。"),
                    (f"CL_{code}_SERVICE_001", service_contract_id, "MOD_SERVICE", "年度维保", "服务", d(1), "年", service_amount * d("0.70"), "基础维保、缺陷修复、版本补丁。"),
                    (f"CL_{code}_SERVICE_002", service_contract_id, "MOD_SERVICE", "季度巡检", "服务", d(4), "次", service_amount * d("0.18"), "EAP连接率、MES过站、CIM接口积压巡检。"),
                    (f"CL_{code}_SERVICE_003", service_contract_id, "MOD_SERVICE", "应急支持", "服务", d(5), "人天", service_amount * d("0.12"), "P1/P2重大生产异常现场支持。"),
                ])

                delivery_rows.extend([
                    (f"MS_{code}_001", project_id, main_no, main_contract_id, "一期", "蓝图与接口清单确认", item["sign"] + timedelta(days=10), item["sign"] + timedelta(days=15), "completed", "客户主数据口径补充确认。"),
                    (f"MS_{code}_002", project_id, main_no, main_contract_id, "一期", "EAP/MES/CIM联调环境上线", item["delivery"] - timedelta(days=60), item["delivery"] - timedelta(days=30), "completed", "设备点表确认晚于计划。"),
                    (f"MS_{code}_003", project_id, supp_no, supp_contract_id, "补充范围", "SPC/FDC/RMS扩展验收", item["revised_delivery"], item["actual_go_live"], "conditional_accepted" if item["actual_go_live"] else "in_progress", "量产爬坡期继续观察接口积压。"),
                    (f"MS_{code}_004", project_id, supp_no, supp_contract_id, "补充范围", "接口安全加固与审计留痕上线", item["revised_delivery"] + timedelta(days=20), go_live_basis + timedelta(days=35) if item["actual_go_live"] else None, "completed" if item["actual_go_live"] else "pending", "审计字段和账号权限矩阵晚于计划确认。"),
                    (f"MS_{code}_005", project_id, service_no, service_contract_id, "售后", "季度健康巡检Q1", item["revised_delivery"] + timedelta(days=90), go_live_basis + timedelta(days=96) if item["actual_go_live"] else None, "completed" if item["actual_go_live"] else "planned", "巡检发现少量接口积压和EAP断线重连。"),
                    (f"MS_{code}_006", project_id, supp_no, supp_contract_id, "补充范围", "历史批次数据补录与追溯验证", item["revised_delivery"] + timedelta(days=45), go_live_basis + timedelta(days=62) if idx % 2 == 0 else go_live_basis + timedelta(days=38), "conditional_accepted", "历史Lot补录存在字段缺失，需由客户生产部补正。"),
                    (f"MS_{code}_007", project_id, service_no, service_contract_id, "售后", "年度维保复盘", item["revised_delivery"] + timedelta(days=365), None, "planned", "年度服务复盘尚未发生。"),
                ])
                acceptance_rows.extend([
                    (
                        f"ACC_{code}_001",
                        f"MS_{code}_003",
                        "MOD_CIM",
                        f"{item['project']}上线验收",
                        item["actual_go_live"],
                        "conditional_pass" if item["actual_go_live"] else "pending",
                        open_issue_count,
                        "保留少量字段映射和报表口径调整项。",
                    ),
                    (
                        f"ACC_{code}_002",
                        f"MS_{code}_004",
                        "MOD_CIM",
                        "接口安全审计验收",
                        go_live_basis + timedelta(days=35) if item["actual_go_live"] else None,
                        "pass" if idx % 4 else "conditional_pass",
                        0 if idx % 4 else 3,
                        "账号权限、审计字段和接口调用留痕完成检查。",
                    ),
                    (
                        f"ACC_{code}_003",
                        f"MS_{code}_006",
                        "MOD_MES",
                        "历史批次追溯数据验收",
                        go_live_basis + timedelta(days=62),
                        "conditional_pass",
                        1 + (idx % 4),
                        "历史Lot、Hold、过站补录仍有少量缺字段记录。",
                    ),
                    (
                        f"ACC_{code}_004",
                        f"MS_{code}_005",
                        "MOD_SERVICE",
                        "季度巡检服务确认",
                        go_live_basis + timedelta(days=96) if item["actual_go_live"] else None,
                        "pass" if sla_met_flag else "conditional_pass",
                        0 if sla_met_flag else 2,
                        "巡检报告已提交，部分SLA和接口积压项继续跟踪。",
                    ),
                ])

                payment_rows.extend([
                    (f"PAY_{code}_001", main_contract_id, None, 1, "主合同签订后30日内", main_amount * d("0.30"), item["sign"] + timedelta(days=20), "collected", None),
                    (f"PAY_{code}_002", main_contract_id, f"ACC_{code}_001", 2, "主合同上线验收后30日内", main_amount * d("0.30"), item["revised_delivery"], "invoiced_uncollected", "客户要求附上线遗留项计划。"),
                    (f"PAY_{code}_003", supp_contract_id, None, 1, "补充协议签订后30日内", supp_amount * d("0.30"), item["revised_delivery"], "pending", "补充范围仍在联调或观察。"),
                    (f"PAY_{code}_004", service_contract_id, None, 1, "年度维保协议生效后30日内", service_amount, item["revised_delivery"], "pending", None),
                    (f"PAY_{code}_005", main_contract_id, f"ACC_{code}_003", 3, "历史批次追溯验收后30日内", main_amount * d("0.20"), item["revised_delivery"] + timedelta(days=75), "blocked" if idx % 2 == 0 else "pending_review", "历史数据补录验收仍有遗留字段。"),
                    (f"PAY_{code}_006", supp_contract_id, f"ACC_{code}_002", 2, "接口安全审计验收后30日内", supp_amount * d("0.40"), item["revised_delivery"] + timedelta(days=50), "partially_collected" if idx % 4 else "invoiced_uncollected", "客户安全部门要求补充账号矩阵签字页。"),
                    (f"PAY_{code}_007", supp_contract_id, f"ACC_{code}_004", 3, "稳定运行三个月并完成季度巡检后30日内", supp_amount * d("0.30"), item["revised_delivery"] + timedelta(days=120), "blocked" if not sla_met_flag else "pending", "SLA达标率或接口积压项未完全关闭。"),
                ])
                invoice_rows.extend([
                    (f"INV_{code}_001", f"PAY_{code}_001", f"INV-{code}-MAIN-001", item["sign"] + timedelta(days=22), main_amount * d("0.30"), main_amount * d("0.30"), "closed"),
                    (f"INV_{code}_002", f"PAY_{code}_002", f"INV-{code}-MAIN-002", item["revised_delivery"], main_amount * d("0.30"), d("0.00"), "open"),
                    (f"INV_{code}_003", f"PAY_{code}_003", f"INV-{code}-SUPP-001", item["revised_delivery"] + timedelta(days=3), supp_amount * d("0.30"), supp_amount * d("0.10") if idx % 2 else d("0.00"), "partial" if idx % 2 else "open"),
                    (f"INV_{code}_004", f"PAY_{code}_006", f"INV-{code}-SUPP-002", item["revised_delivery"] + timedelta(days=55), supp_amount * d("0.40"), supp_amount * d("0.20") if idx % 3 else d("0.00"), "partial" if idx % 3 else "disputed"),
                    (f"INV_{code}_005", f"PAY_{code}_004", f"INV-{code}-SERVICE-001", item["revised_delivery"] + timedelta(days=10), service_amount, d("0.00"), "open"),
                ])
                ticket_rows.extend([
                    (f"ST_{code}_001", project_id, service_contract_id, "MOD_EAP", "P2", "EAP设备连接率低于阈值", datetime(2026, 5, min(idx + 1, 28), 10, 0), 28 + idx, d("6.0"), "resolved", 1),
                    (f"ST_{code}_002", project_id, service_contract_id, "MOD_MES", "P3", "MES过站数据延迟", datetime(2026, 5, min(idx + 3, 28), 14, 30), 70 + idx, d("20.0"), "open" if idx % 3 == 0 else "resolved", 0 if idx % 3 == 0 else 1),
                    (f"ST_{code}_003", project_id, service_contract_id, "MOD_CIM", "P2", "CIM接口队列积压超过30分钟", datetime(2026, 5, min(idx + 5, 28), 9, 15), 35 + idx, d("9.5"), "resolved" if idx % 4 else "open", 0 if idx % 4 == 0 else 1),
                    (f"ST_{code}_004", project_id, service_contract_id, "MOD_SPC_FDC", "P3", "FDC训练样本不足导致分类波动", datetime(2026, 5, min(idx + 7, 28), 16, 20), 90 + idx, d("48.0"), "resolved", 1),
                    (f"ST_{code}_005", project_id, service_contract_id, "MOD_RMS", "P2", "RMS配方比对失败", datetime(2026, 5, min(idx + 9, 28), 11, 5), 22 + idx, d("5.0"), "resolved" if idx % 5 else "reopened", 1 if idx % 5 else 0),
                    (f"ST_{code}_006", project_id, service_contract_id, "MOD_SERVICE", "P4", "季度巡检报告遗留项确认", datetime(2026, 5, min(idx + 11, 28), 13, 40), 240, d("120.0"), "open", 1),
                ])
                snapshot_rows.extend([
                    (f"SNAP_{code}_EAP", project_id, "MOD_EAP", date(2026, 5, 20), "stable_connected_type", d(connected_eap_types), "Type", "healthy" if connected_eap_types == item["eap_types"] else "warning", f"合同约定{item['eap_types']}类设备，当前{connected_eap_types}类稳定接入。"),
                    (f"SNAP_{code}_MES", project_id, "MOD_MES", date(2026, 5, 20), "active_lot_count", d(item["mes_lots"]), "lot", "healthy", "MES批次、工单和过站数据稳定回流。"),
                    (f"SNAP_{code}_CIM", project_id, "MOD_CIM", date(2026, 5, 20), "interface_health_score", d(item["interface_score"]), "percent", "healthy" if d(item["interface_score"]) >= d("90") else "warning", "CIM接口中台按日汇总接口健康度。"),
                    (f"SNAP_{code}_QUEUE", project_id, "MOD_CIM", date(2026, 5, 20), "interface_backlog_count", d(8 + idx * 2), "message", "warning" if idx % 3 == 0 else "healthy", "接口队列积压用于发现同步延迟。"),
                    (f"SNAP_{code}_SPC", project_id, "MOD_SPC_FDC", date(2026, 5, 20), "fdc_unclassified_rate", d("3.5") + d(idx) / d("10"), "percent", "warning" if idx % 2 == 0 else "healthy", "FDC未分类比例来自质量追溯摘要。"),
                    (f"SNAP_{code}_RMS", project_id, "MOD_RMS", date(2026, 5, 20), "recipe_compare_failure", d(idx % 4), "count", "warning" if idx % 4 else "healthy", "RMS配方比对失败次数。"),
                    (f"SNAP_{code}_SLA", project_id, "MOD_SERVICE", date(2026, 5, 20), "sla_attainment_rate", d("96.0") - d(idx % 4) * d("1.8"), "percent", "warning" if not sla_met_flag else "healthy", "售后SLA月度达标率。"),
                ])
                integration_rows.extend([
                    (f"INT_{code}_EAP", project_id, "MOD_EAP", "EAP", "设备状态、报警、事件、参数采样", "Equipment", "Keyang EAP Gateway", "SECS/GEM, OPC UA", connected_eap_types, datetime(2026, 5, 20, 8, idx), d(item["interface_score"]) - d("2.0"), "degraded" if connected_eap_types < item["eap_types"] else "connected", "设备Type接入以业务摘要保留，不存高频明细。"),
                    (f"INT_{code}_MES", project_id, "MOD_MES", "MES", "Lot、工单、WIP、Hold/Release、过站记录", "Customer MES", "Keyang CIM Hub", "REST, JDBC", item["mes_lots"], datetime(2026, 5, 20, 9, idx), d(item["interface_score"]), "connected", "MES只保留批次规模和同步健康度。"),
                    (f"INT_{code}_CIM", project_id, "MOD_CIM", "CIM", "主数据、配方、质量、报表与接口监控", "Keyang CIM Hub", "Customer Data Mart", "REST, MQ", 6, datetime(2026, 5, 20, 10, idx), d(item["interface_score"]) + d("1.0"), "connected" if idx % 4 else "watching", "CIM统一承接EAP和MES上送数据。"),
                    (f"INT_{code}_RMS", project_id, "MOD_RMS", "RMS", "配方版本、下载、比对与审批记录", "Customer RMS", "Keyang CIM Hub", "REST, SFTP", 120 + idx * 6, datetime(2026, 5, 20, 11, idx), d("91.0") - d(idx % 5), "connected" if idx % 5 else "degraded", "配方比对失败会影响补充协议验收和付款。"),
                    (f"INT_{code}_SPC", project_id, "MOD_SPC_FDC", "SPC_FDC", "工艺参数、控制图、报警与分类结果", "SPC/FDC Engine", "Keyang CIM Hub", "Kafka, REST", 60 + idx * 4, datetime(2026, 5, 20, 12, idx), d("89.0") + d(idx % 4), "watching" if idx % 2 == 0 else "connected", "质量数据用于SPC/FDC扩展验收。"),
                ])

            execute_many(cursor, "INSERT INTO customers VALUES (%s,%s,%s,%s,%s,%s)", customer_rows)
            execute_many(cursor, "INSERT INTO projects VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", project_rows)
            execute_many(cursor, "INSERT INTO contracts VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", contract_rows)
            execute_many(cursor, "INSERT INTO product_modules VALUES (%s,%s,%s,%s,%s,%s)", MODULES)
            execute_many(cursor, "INSERT INTO contract_relations VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", contract_relation_rows)
            execute_many(cursor, "INSERT INTO contract_lines VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", contract_line_rows)
            execute_many(cursor, "INSERT INTO delivery_milestones VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", delivery_rows)
            execute_many(cursor, "INSERT INTO acceptance_records VALUES (%s,%s,%s,%s,%s,%s,%s,%s)", acceptance_rows)
            execute_many(cursor, "INSERT INTO payment_milestones VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", payment_rows)
            execute_many(cursor, "INSERT INTO invoices VALUES (%s,%s,%s,%s,%s,%s,%s)", invoice_rows)
            execute_many(cursor, "INSERT INTO service_tickets VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", ticket_rows)
            execute_many(cursor, "INSERT INTO module_run_snapshots VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", snapshot_rows)
            execute_many(cursor, "INSERT INTO system_integrations VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", integration_rows)
            execute_many(cursor, "INSERT INTO demo_notes VALUES (%s,%s,%s)", [
                ("NOTE_001", "scope", "本库是半导体制造行业演示精简版，保留客户、合同、交付、付款、售后和系统对接主线。"),
                ("NOTE_002", "vendor", f"所有合同乙方均为{SUPPLIER_NAME}，用于演示公司用户作为CIM/EAP/MES数据集成服务方。"),
                ("NOTE_003", "integration", "system_integrations表只存EAP/MES/CIM对接摘要，不存高频设备事件和批次流水。"),
                ("NOTE_004", "flow", "推荐demo流程：数据源接入 -> 对象模型 -> 合同组关系 -> 语义图谱问答。"),
            ])


def summarize(args: argparse.Namespace) -> None:
    with connect(args, args.database) as conn:
        with conn.cursor() as cursor:
            cursor.execute("SELECT TABLE_NAME AS table_name FROM information_schema.TABLES WHERE TABLE_SCHEMA=%s ORDER BY TABLE_NAME", (args.database,))
            tables = [row["table_name"] for row in cursor.fetchall()]
            print(f"Initialized compact demo database: {args.database}")
            for table in tables:
                cursor.execute(f"SELECT COUNT(*) AS c FROM {ident(table)}")
                print(f"{table}: {cursor.fetchone()['c']}")


def main() -> None:
    args = parse_args()
    create_database(args)
    insert_rows(args)
    summarize(args)


if __name__ == "__main__":
    main()
