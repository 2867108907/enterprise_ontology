#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Create separate EAP and MES operation mock databases in local MySQL.

The two datasets are related to the same CIM project, but they deliberately use
different operational grains: EAP is equipment automation and host messaging,
MES is lot execution and shop-floor production history.
"""

from __future__ import annotations

import argparse
import random
import re
from datetime import date, datetime, timedelta
from decimal import Decimal
from typing import Any

import pymysql


PROJECT_ID = "PRJ_SEEYA_CIM_2023"
CONTRACT_NO = "CGHT20230135"
CUSTOMER_NAME = "合肥视涯显示科技有限公司"
EAP_DB = "eap_operations_mock"
MES_DB = "mes_operations_mock"
SEED = 20260521


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Initialize EAP and MES mock operation databases.")
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=3306)
    parser.add_argument("--user", default="root")
    parser.add_argument("--password", default="")
    parser.add_argument("--eap-db", default=EAP_DB)
    parser.add_argument("--mes-db", default=MES_DB)
    parser.add_argument("--reset", action="store_true", help="Drop and recreate the target databases.")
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


def execute_many(cursor, sql: str, rows: list[tuple[Any, ...]]) -> None:
    if rows:
        cursor.executemany(sql, rows)


def d(value: str | int | float) -> Decimal:
    return Decimal(str(value))


def dt(day: str, hour: int = 8, minute: int = 0, second: int = 0) -> datetime:
    return datetime.fromisoformat(day) + timedelta(hours=hour, minutes=minute, seconds=second)


def month_start(day: date | datetime) -> date:
    if isinstance(day, datetime):
        day = day.date()
    return date(day.year, day.month, 1)


def create_database(args: argparse.Namespace, db_name: str) -> None:
    with connect(args) as conn:
        with conn.cursor() as cursor:
            cursor.execute("SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME=%s", (db_name,))
            exists = cursor.fetchone() is not None
            if exists and not args.reset:
                raise RuntimeError(f"Database {db_name!r} already exists. Re-run with --reset to recreate it.")
            if exists:
                protected = {"business_mock", "cim_delivery_mock", "mysql", "sys", "information_schema", "performance_schema"}
                if db_name.lower() in protected or not db_name.endswith("_mock"):
                    raise RuntimeError(f"Refusing to drop protected or unexpected database: {db_name}")
                cursor.execute(f"DROP DATABASE {ident(db_name)}")
            cursor.execute(f"CREATE DATABASE {ident(db_name)} DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")


EAP_DDL = [
    """
    CREATE TABLE eap_sites (
      site_id VARCHAR(40) PRIMARY KEY,
      project_id VARCHAR(50) NOT NULL,
      contract_no VARCHAR(80),
      customer_name VARCHAR(160),
      site_name VARCHAR(160),
      fab_line VARCHAR(80),
      go_live_date DATE,
      eap_release VARCHAR(40),
      operation_status VARCHAR(40),
      note VARCHAR(300)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_equipment (
      equipment_id VARCHAR(50) PRIMARY KEY,
      site_id VARCHAR(40) NOT NULL,
      equipment_code VARCHAR(80) NOT NULL UNIQUE,
      equipment_type VARCHAR(60),
      vendor VARCHAR(80),
      model VARCHAR(80),
      area VARCHAR(60),
      line_name VARCHAR(60),
      protocol VARCHAR(40),
      secs_device_id VARCHAR(40),
      eap_host_id VARCHAR(40),
      planned_online_date DATE,
      actual_online_date DATE,
      connection_status VARCHAR(40),
      recipe_control_flag TINYINT(1),
      data_collection_flag TINYINT(1),
      rtd_control_flag TINYINT(1),
      owner_engineer VARCHAR(80),
      mismatch_note VARCHAR(240),
      FOREIGN KEY (site_id) REFERENCES eap_sites(site_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_connection_sessions (
      session_id VARCHAR(80) PRIMARY KEY,
      equipment_id VARCHAR(50) NOT NULL,
      connected_at DATETIME,
      disconnected_at DATETIME,
      disconnect_reason VARCHAR(120),
      reconnect_count INT,
      heartbeat_loss_count INT,
      session_status VARCHAR(40),
      FOREIGN KEY (equipment_id) REFERENCES eap_equipment(equipment_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_event_definitions (
      ceid VARCHAR(40) PRIMARY KEY,
      event_name VARCHAR(120),
      event_category VARCHAR(60),
      expected_latency_ms INT,
      required_flag TINYINT(1)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_variable_mappings (
      mapping_id VARCHAR(80) PRIMARY KEY,
      equipment_type VARCHAR(60),
      variable_id VARCHAR(40),
      variable_name VARCHAR(120),
      unit VARCHAR(30),
      source_protocol VARCHAR(40),
      required_flag TINYINT(1),
      mapping_status VARCHAR(40),
      note VARCHAR(240)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_recipe_catalog (
      recipe_id VARCHAR(80) PRIMARY KEY,
      equipment_type VARCHAR(60),
      recipe_name VARCHAR(120),
      recipe_version VARCHAR(40),
      golden_flag TINYINT(1),
      approval_status VARCHAR(40),
      approved_at DATETIME,
      checksum VARCHAR(80),
      owner VARCHAR(80)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_recipe_downloads (
      download_id VARCHAR(90) PRIMARY KEY,
      equipment_id VARCHAR(50) NOT NULL,
      recipe_id VARCHAR(80) NOT NULL,
      lot_no VARCHAR(80),
      requested_at DATETIME,
      completed_at DATETIME,
      request_source VARCHAR(60),
      download_result VARCHAR(40),
      compare_result VARCHAR(40),
      mismatch_count INT,
      latency_ms INT,
      operator_id VARCHAR(60),
      failure_reason VARCHAR(240),
      FOREIGN KEY (equipment_id) REFERENCES eap_equipment(equipment_id),
      FOREIGN KEY (recipe_id) REFERENCES eap_recipe_catalog(recipe_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_collection_events (
      event_id VARCHAR(90) PRIMARY KEY,
      equipment_id VARCHAR(50) NOT NULL,
      ceid VARCHAR(40) NOT NULL,
      event_time DATETIME,
      lot_no VARCHAR(80),
      carrier_id VARCHAR(80),
      process_state VARCHAR(40),
      event_result VARCHAR(40),
      latency_ms INT,
      raw_message_ref VARCHAR(120),
      FOREIGN KEY (equipment_id) REFERENCES eap_equipment(equipment_id),
      FOREIGN KEY (ceid) REFERENCES eap_event_definitions(ceid)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_alarm_events (
      alarm_id VARCHAR(90) PRIMARY KEY,
      equipment_id VARCHAR(50) NOT NULL,
      alarm_code VARCHAR(60),
      alarm_text VARCHAR(180),
      severity VARCHAR(20),
      occurred_at DATETIME,
      cleared_at DATETIME,
      ack_by VARCHAR(80),
      downtime_minutes INT,
      linked_ticket_id VARCHAR(80),
      repeat_flag TINYINT(1),
      FOREIGN KEY (equipment_id) REFERENCES eap_equipment(equipment_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_remote_commands (
      command_id VARCHAR(90) PRIMARY KEY,
      equipment_id VARCHAR(50) NOT NULL,
      command_type VARCHAR(60),
      requested_by VARCHAR(80),
      requested_at DATETIME,
      acknowledged_at DATETIME,
      completed_at DATETIME,
      command_status VARCHAR(40),
      secs_transaction VARCHAR(40),
      error_code VARCHAR(60),
      safety_interlock_flag TINYINT(1),
      FOREIGN KEY (equipment_id) REFERENCES eap_equipment(equipment_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_parameter_samples (
      sample_id VARCHAR(90) PRIMARY KEY,
      equipment_id VARCHAR(50) NOT NULL,
      variable_id VARCHAR(40),
      sample_time DATETIME,
      lot_no VARCHAR(80),
      numeric_value DECIMAL(16,5),
      spec_low DECIMAL(16,5),
      spec_high DECIMAL(16,5),
      quality_flag VARCHAR(40),
      FOREIGN KEY (equipment_id) REFERENCES eap_equipment(equipment_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_data_quality_issues (
      issue_id VARCHAR(80) PRIMARY KEY,
      equipment_id VARCHAR(50),
      issue_type VARCHAR(80),
      first_seen_at DATETIME,
      last_seen_at DATETIME,
      issue_status VARCHAR(40),
      affected_event_count INT,
      owner VARCHAR(80),
      note VARCHAR(260),
      FOREIGN KEY (equipment_id) REFERENCES eap_equipment(equipment_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_shift_kpis (
      kpi_id VARCHAR(80) PRIMARY KEY,
      equipment_id VARCHAR(50) NOT NULL,
      shift_date DATE,
      shift_name VARCHAR(20),
      online_rate DECIMAL(7,4),
      recipe_success_rate DECIMAL(7,4),
      avg_event_latency_ms INT,
      alarm_count INT,
      manual_override_count INT,
      FOREIGN KEY (equipment_id) REFERENCES eap_equipment(equipment_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE eap_scenario_notes (
      note_id VARCHAR(60) PRIMARY KEY,
      note_category VARCHAR(60),
      note_text VARCHAR(500)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
]


MES_DDL = [
    """
    CREATE TABLE mes_sites (
      site_id VARCHAR(40) PRIMARY KEY,
      project_id VARCHAR(50) NOT NULL,
      contract_no VARCHAR(80),
      customer_name VARCHAR(160),
      site_name VARCHAR(160),
      mes_release VARCHAR(40),
      go_live_date DATE,
      operation_status VARCHAR(40),
      note VARCHAR(300)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_products (
      product_id VARCHAR(50) PRIMARY KEY,
      product_code VARCHAR(80) NOT NULL UNIQUE,
      product_family VARCHAR(80),
      revision VARCHAR(40),
      yield_target DECIMAL(7,4),
      status VARCHAR(40)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_routes (
      route_id VARCHAR(50) PRIMARY KEY,
      product_id VARCHAR(50) NOT NULL,
      route_code VARCHAR(80),
      route_version VARCHAR(40),
      route_status VARCHAR(40),
      effective_from DATE,
      FOREIGN KEY (product_id) REFERENCES mes_products(product_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_operations (
      operation_id VARCHAR(50) PRIMARY KEY,
      route_id VARCHAR(50) NOT NULL,
      operation_seq INT,
      operation_code VARCHAR(80),
      operation_name VARCHAR(120),
      area VARCHAR(60),
      standard_cycle_minutes INT,
      recipe_required_flag TINYINT(1),
      measurement_required_flag TINYINT(1),
      FOREIGN KEY (route_id) REFERENCES mes_routes(route_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_equipment (
      mes_equipment_id VARCHAR(50) PRIMARY KEY,
      site_id VARCHAR(40) NOT NULL,
      equipment_code VARCHAR(80) NOT NULL UNIQUE,
      equipment_type VARCHAR(60),
      area VARCHAR(60),
      mes_status VARCHAR(40),
      eap_equipment_code VARCHAR(80),
      note VARCHAR(240),
      FOREIGN KEY (site_id) REFERENCES mes_sites(site_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_lots (
      lot_id VARCHAR(70) PRIMARY KEY,
      site_id VARCHAR(40) NOT NULL,
      lot_no VARCHAR(80) NOT NULL UNIQUE,
      product_id VARCHAR(50) NOT NULL,
      route_id VARCHAR(50) NOT NULL,
      priority VARCHAR(30),
      start_qty INT,
      current_qty INT,
      lot_status VARCHAR(40),
      current_operation_id VARCHAR(50),
      current_equipment_code VARCHAR(80),
      created_at DATETIME,
      completed_at DATETIME,
      customer_order_ref VARCHAR(80),
      FOREIGN KEY (site_id) REFERENCES mes_sites(site_id),
      FOREIGN KEY (product_id) REFERENCES mes_products(product_id),
      FOREIGN KEY (route_id) REFERENCES mes_routes(route_id),
      FOREIGN KEY (current_operation_id) REFERENCES mes_operations(operation_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_lot_events (
      event_id VARCHAR(90) PRIMARY KEY,
      lot_id VARCHAR(70) NOT NULL,
      event_time DATETIME,
      event_type VARCHAR(60),
      operation_id VARCHAR(50),
      equipment_code VARCHAR(80),
      qty_before INT,
      qty_after INT,
      operator_id VARCHAR(80),
      event_reason VARCHAR(160),
      source_system VARCHAR(40),
      FOREIGN KEY (lot_id) REFERENCES mes_lots(lot_id),
      FOREIGN KEY (operation_id) REFERENCES mes_operations(operation_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_track_records (
      track_id VARCHAR(90) PRIMARY KEY,
      lot_id VARCHAR(70) NOT NULL,
      operation_id VARCHAR(50) NOT NULL,
      equipment_code VARCHAR(80),
      track_in_time DATETIME,
      track_out_time DATETIME,
      input_qty INT,
      output_qty INT,
      recipe_id VARCHAR(80),
      process_result VARCHAR(40),
      rework_flag TINYINT(1),
      hold_after_flag TINYINT(1),
      FOREIGN KEY (lot_id) REFERENCES mes_lots(lot_id),
      FOREIGN KEY (operation_id) REFERENCES mes_operations(operation_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_hold_records (
      hold_id VARCHAR(90) PRIMARY KEY,
      lot_id VARCHAR(70) NOT NULL,
      hold_time DATETIME,
      release_time DATETIME,
      hold_code VARCHAR(60),
      hold_reason VARCHAR(200),
      hold_owner VARCHAR(80),
      release_by VARCHAR(80),
      hold_status VARCHAR(40),
      FOREIGN KEY (lot_id) REFERENCES mes_lots(lot_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_rework_records (
      rework_id VARCHAR(90) PRIMARY KEY,
      lot_id VARCHAR(70) NOT NULL,
      from_operation_id VARCHAR(50),
      to_operation_id VARCHAR(50),
      rework_reason VARCHAR(180),
      requested_at DATETIME,
      approved_at DATETIME,
      completed_at DATETIME,
      rework_status VARCHAR(40),
      FOREIGN KEY (lot_id) REFERENCES mes_lots(lot_id),
      FOREIGN KEY (from_operation_id) REFERENCES mes_operations(operation_id),
      FOREIGN KEY (to_operation_id) REFERENCES mes_operations(operation_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_scrap_records (
      scrap_id VARCHAR(90) PRIMARY KEY,
      lot_id VARCHAR(70) NOT NULL,
      operation_id VARCHAR(50),
      scrap_time DATETIME,
      scrap_qty INT,
      defect_code VARCHAR(60),
      defect_category VARCHAR(80),
      approved_by VARCHAR(80),
      cost_impact DECIMAL(14,2),
      FOREIGN KEY (lot_id) REFERENCES mes_lots(lot_id),
      FOREIGN KEY (operation_id) REFERENCES mes_operations(operation_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_measurement_results (
      measurement_id VARCHAR(90) PRIMARY KEY,
      lot_id VARCHAR(70) NOT NULL,
      operation_id VARCHAR(50),
      measure_time DATETIME,
      parameter_name VARCHAR(120),
      measured_value DECIMAL(16,5),
      spec_low DECIMAL(16,5),
      spec_high DECIMAL(16,5),
      judge_result VARCHAR(40),
      linked_spc_rule VARCHAR(80),
      FOREIGN KEY (lot_id) REFERENCES mes_lots(lot_id),
      FOREIGN KEY (operation_id) REFERENCES mes_operations(operation_id)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_wip_snapshots (
      snapshot_id VARCHAR(90) PRIMARY KEY,
      snapshot_time DATETIME,
      area VARCHAR(60),
      operation_code VARCHAR(80),
      queue_lot_count INT,
      hold_lot_count INT,
      avg_queue_hours DECIMAL(8,2),
      bottleneck_flag TINYINT(1)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_shift_kpis (
      kpi_id VARCHAR(90) PRIMARY KEY,
      shift_date DATE,
      shift_name VARCHAR(20),
      area VARCHAR(60),
      starts INT,
      moves INT,
      completes INT,
      hold_count INT,
      rework_count INT,
      scrap_qty INT,
      avg_cycle_hours DECIMAL(8,2),
      data_completeness DECIMAL(7,4)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_user_actions (
      action_id VARCHAR(90) PRIMARY KEY,
      action_time DATETIME,
      user_id VARCHAR(80),
      role_name VARCHAR(80),
      action_type VARCHAR(80),
      target_type VARCHAR(80),
      target_id VARCHAR(90),
      action_result VARCHAR(40),
      client_ip VARCHAR(60)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_data_quality_issues (
      issue_id VARCHAR(80) PRIMARY KEY,
      issue_type VARCHAR(80),
      first_seen_at DATETIME,
      last_seen_at DATETIME,
      issue_status VARCHAR(40),
      affected_lot_count INT,
      owner VARCHAR(80),
      note VARCHAR(260)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
    """
    CREATE TABLE mes_scenario_notes (
      note_id VARCHAR(60) PRIMARY KEY,
      note_category VARCHAR(60),
      note_text VARCHAR(500)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
    """,
]


def init_eap_schema(args: argparse.Namespace) -> None:
    create_database(args, args.eap_db)
    with connect(args, args.eap_db) as conn:
        with conn.cursor() as cursor:
            for ddl in EAP_DDL:
                cursor.execute(ddl)


def init_mes_schema(args: argparse.Namespace) -> None:
    create_database(args, args.mes_db)
    with connect(args, args.mes_db) as conn:
        with conn.cursor() as cursor:
            for ddl in MES_DDL:
                cursor.execute(ddl)


def eap_site_rows() -> list[tuple[Any, ...]]:
    return [(
        "SITE_SEEYA_HF_OLED",
        PROJECT_ID,
        CONTRACT_NO,
        CUSTOMER_NAME,
        "合肥视涯 12英寸硅基 OLED 产线",
        "OLED-L1/OLED-L2",
        date(2025, 1, 20),
        "EAP-2025.03-hotfix2",
        "hypercare",
        "EAP数据独立模拟，和合同模块相关但不等同于合同明细。",
    )]


def eap_equipment_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    vendors = {
        "LITHO": ["Nikon", "Canon", "ASML"],
        "ETCH": ["TEL", "LAM", "AMAT"],
        "CVD": ["AMAT", "ASM", "TEL"],
        "PVD": ["AMAT", "ULVAC"],
        "METROLOGY": ["KLA", "Onto"],
        "WET": ["SCREEN", "DNS"],
        "TEST": ["Advantest", "Teradyne"],
        "IMPLANT": ["Axcelis", "AMAT"],
    }
    rows: list[tuple[Any, ...]] = []
    idx = 1
    for equipment_type, count in [("LITHO", 4), ("ETCH", 5), ("CVD", 4), ("PVD", 3), ("METROLOGY", 4), ("WET", 3), ("TEST", 2), ("IMPLANT", 2)]:
        for _ in range(count):
            planned = date(2024, 10, 10) + timedelta(days=rng.randint(0, 110))
            status = rng.choices(["online", "online_with_warning", "unstable", "not_integrated"], weights=[70, 14, 10, 6])[0]
            actual = None if status == "not_integrated" else planned + timedelta(days=rng.randint(-4, 25))
            rows.append((
                f"EAP_EQP_{idx:03d}",
                "SITE_SEEYA_HF_OLED",
                f"{equipment_type}-{idx:03d}",
                equipment_type,
                rng.choice(vendors[equipment_type]),
                f"{equipment_type}-M{rng.randint(100, 980)}",
                rng.choice(["PHOTO", "ETCH", "THIN_FILM", "METROLOGY", "WET", "TEST"]),
                rng.choice(["OLED-L1", "OLED-L2", "Pilot-Lab"]),
                "SECS/GEM" if equipment_type != "TEST" else rng.choice(["SECS/GEM", "REST-Adapter"]),
                f"DEV{idx:03d}",
                f"EAPHOST{rng.randint(1, 4):02d}",
                planned,
                actual,
                status,
                1 if equipment_type not in {"METROLOGY"} else rng.choice([0, 1]),
                1,
                1 if equipment_type in {"LITHO", "ETCH", "CVD", "PVD", "WET"} and status != "not_integrated" else 0,
                rng.choice(["EAP-张工", "EAP-李工", "自动化-陈工", "客户设备-王工"]),
                "设备商变量表版本与现场不一致" if status in {"unstable", "not_integrated"} else None,
            ))
            idx += 1
    return rows


def eap_event_definition_rows() -> list[tuple[Any, ...]]:
    return [
        ("CEID_1001", "EquipmentStateChanged", "state", 400, 1),
        ("CEID_1002", "ProcessStarted", "process", 500, 1),
        ("CEID_1003", "ProcessCompleted", "process", 500, 1),
        ("CEID_1004", "CarrierArrived", "carrier", 350, 1),
        ("CEID_1005", "CarrierDeparted", "carrier", 350, 1),
        ("CEID_2001", "RecipeDownloaded", "recipe", 800, 1),
        ("CEID_2002", "RecipeCompared", "recipe", 800, 1),
        ("CEID_3001", "AlarmSet", "alarm", 300, 1),
        ("CEID_3002", "AlarmCleared", "alarm", 300, 1),
        ("CEID_4001", "ParameterReported", "data_collection", 1000, 0),
        ("CEID_5001", "RemoteCommandAccepted", "command", 600, 1),
        ("CEID_5002", "RemoteCommandRejected", "command", 600, 1),
    ]


def eap_variable_mapping_rows() -> list[tuple[Any, ...]]:
    variables = [
        ("SVID_TEMP", "Chamber Temperature", "C"),
        ("SVID_PRESS", "Chamber Pressure", "Pa"),
        ("SVID_RF", "RF Power", "W"),
        ("SVID_GAS", "Gas Flow", "sccm"),
        ("SVID_STAGE", "Stage Position", "mm"),
        ("SVID_DOSE", "Exposure Dose", "mJ"),
        ("SVID_SPEED", "Spin Speed", "rpm"),
        ("SVID_VAC", "Vacuum Level", "Pa"),
        ("SVID_ALARM", "Current Alarm Count", "count"),
    ]
    rows: list[tuple[Any, ...]] = []
    idx = 1
    for eqp_type in ["LITHO", "ETCH", "CVD", "PVD", "METROLOGY", "WET", "TEST", "IMPLANT"]:
        for variable_id, name, unit in variables:
            required = 1 if variable_id in {"SVID_TEMP", "SVID_PRESS", "SVID_ALARM"} else 0
            status = "mapped"
            note = None
            if eqp_type in {"TEST", "METROLOGY"} and variable_id in {"SVID_RF", "SVID_GAS"}:
                status = "not_applicable"
            elif eqp_type == "LITHO" and variable_id == "SVID_DOSE":
                status = "mapped_with_unit_conversion"
                note = "设备原始单位和EAP标准单位存在换算。"
            rows.append((f"VM_{idx:04d}", eqp_type, variable_id, name, unit, "SECS/GEM", required, status, note))
            idx += 1
    return rows


def eap_recipe_catalog_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    rows: list[tuple[Any, ...]] = []
    idx = 1
    for eqp_type in ["LITHO", "ETCH", "CVD", "PVD", "WET", "IMPLANT", "TEST"]:
        for recipe_idx in range(1, 9):
            approved = dt("2025-01-05", rng.randint(8, 19), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 90))
            rows.append((
                f"RCP_{eqp_type}_{recipe_idx:03d}",
                eqp_type,
                f"{eqp_type}_OLED12_{recipe_idx:03d}",
                f"v{rng.randint(1, 3)}.{rng.randint(0, 9)}",
                1 if recipe_idx <= 3 else 0,
                rng.choices(["approved", "engineering_only", "obsolete"], weights=[75, 18, 7])[0],
                approved,
                f"CHK{rng.randint(100000, 999999)}",
                rng.choice(["工艺-周工", "工艺-刘工", "客户PE-黄工"]),
            ))
            idx += 1
    return rows


def eap_connection_session_rows(rng: random.Random, equipment: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    rows: list[tuple[Any, ...]] = []
    idx = 1
    for eqp in equipment:
        if eqp[13] == "not_integrated":
            continue
        for session_no in range(rng.randint(2, 6)):
            start = dt("2025-01-20", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 120))
            disconnect = None
            reason = None
            status = "active"
            reconnects = rng.randint(0, 2)
            heartbeat_loss = rng.randint(0, 4)
            if rng.random() < (0.42 if eqp[13] in {"unstable", "online_with_warning"} else 0.18):
                disconnect = start + timedelta(hours=rng.randint(2, 96), minutes=rng.randint(0, 59))
                reason = rng.choice(["network_switch_reboot", "equipment_pm", "secs_timeout", "host_restart", "unknown"])
                status = "closed"
                reconnects += rng.randint(1, 4)
                heartbeat_loss += rng.randint(3, 20)
            rows.append((f"EAP_SESS_{idx:05d}", eqp[0], start, disconnect, reason, reconnects, heartbeat_loss, status))
            idx += 1
    return rows


def eap_recipe_download_rows(rng: random.Random, equipment: list[tuple[Any, ...]], recipes: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    recipe_by_type: dict[str, list[tuple[Any, ...]]] = {}
    for recipe in recipes:
        recipe_by_type.setdefault(recipe[1], []).append(recipe)
    active = [eqp for eqp in equipment if eqp[14] == 1 and eqp[13] != "not_integrated"]
    rows: list[tuple[Any, ...]] = []
    for idx in range(1, 501):
        eqp = rng.choice(active)
        recipe = rng.choice(recipe_by_type.get(eqp[3], recipes))
        requested = dt("2025-02-01", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 105), seconds=rng.randint(0, 86400))
        latency = rng.randint(300, 4500)
        fail = rng.random() < (0.12 if eqp[13] in {"unstable", "online_with_warning"} else 0.04)
        compare_mismatch = rng.random() < (0.10 if not fail else 0.35)
        result = "failed" if fail else "success"
        compare = "mismatch" if compare_mismatch else ("not_run" if fail else "matched")
        mismatch_count = rng.randint(1, 8) if compare_mismatch else 0
        rows.append((
            f"EAP_RDL_{idx:05d}",
            eqp[0],
            recipe[0],
            f"HF26{rng.randint(1, 450):05d}",
            requested,
            requested + timedelta(milliseconds=latency),
            rng.choice(["MES", "RTD", "manual_engineering"]),
            result,
            compare,
            mismatch_count,
            latency,
            rng.choice(["op001", "op002", "eng_auto", "system"]),
            rng.choice(["checksum mismatch", "tool busy", "secs timeout", "recipe not approved"]) if fail or compare_mismatch else None,
        ))
    return rows


def eap_collection_event_rows(rng: random.Random, equipment: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    active = [eqp for eqp in equipment if eqp[15] == 1 and eqp[13] != "not_integrated"]
    ceids = [row[0] for row in eap_event_definition_rows()]
    rows: list[tuple[Any, ...]] = []
    for idx in range(1, 1601):
        eqp = rng.choice(active)
        ceid = rng.choice(ceids)
        event_time = dt("2025-02-01", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 105), seconds=rng.randint(0, 86400))
        latency = rng.randint(80, 1500)
        if eqp[13] in {"unstable", "online_with_warning"}:
            latency += rng.randint(400, 5000)
        result = "late" if latency > 2000 else "received"
        if rng.random() < 0.015:
            result = "dropped"
        rows.append((
            f"EAP_EVT_{idx:06d}",
            eqp[0],
            ceid,
            event_time,
            f"HF26{rng.randint(1, 480):05d}" if ceid in {"CEID_1002", "CEID_1003", "CEID_2001", "CEID_2002"} else None,
            f"CST{rng.randint(1000, 9999)}" if ceid in {"CEID_1004", "CEID_1005"} else None,
            rng.choice(["IDLE", "RUN", "DOWN", "PM", "SETUP"]),
            result,
            latency,
            f"raw://secs/{eqp[2]}/{event_time:%Y%m%d}/{idx:06d}",
        ))
    return rows


def eap_alarm_rows(rng: random.Random, equipment: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    active = [eqp for eqp in equipment if eqp[13] != "not_integrated"]
    alarm_templates = [
        ("ALM-301", "SECS communication timeout"),
        ("ALM-512", "Recipe compare mismatch"),
        ("ALM-706", "Carrier ID read failed"),
        ("ALM-810", "Equipment state mapping unknown"),
        ("ALM-915", "Heartbeat lost"),
    ]
    rows: list[tuple[Any, ...]] = []
    for idx in range(1, 181):
        eqp = rng.choice(active)
        code, text = rng.choice(alarm_templates)
        occurred = dt("2025-02-01", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 105), seconds=rng.randint(0, 86400))
        severity = rng.choices(["P1", "P2", "P3", "P4"], weights=[4, 18, 48, 30])[0]
        downtime = rng.randint(0, 240) if severity in {"P1", "P2"} else rng.randint(0, 30)
        cleared = None if rng.random() < 0.08 else occurred + timedelta(minutes=max(1, downtime))
        rows.append((
            f"EAP_ALM_{idx:05d}",
            eqp[0],
            code,
            text,
            severity,
            occurred,
            cleared,
            rng.choice(["op001", "op002", "auto_ack", "EAP-张工"]),
            downtime,
            f"ST_{rng.randint(1, 90):05d}" if severity in {"P1", "P2"} and rng.random() < 0.5 else None,
            1 if rng.random() < 0.22 else 0,
        ))
    return rows


def eap_command_rows(rng: random.Random, equipment: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    controllable = [eqp for eqp in equipment if eqp[13] != "not_integrated"]
    rows: list[tuple[Any, ...]] = []
    for idx in range(1, 421):
        eqp = rng.choice(controllable)
        requested = dt("2025-02-01", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 105), seconds=rng.randint(0, 86400))
        status = rng.choices(["completed", "rejected", "timeout", "operator_cancelled"], weights=[82, 8, 7, 3])[0]
        ack = requested + timedelta(milliseconds=rng.randint(80, 1200))
        completed = None if status in {"rejected", "timeout"} else ack + timedelta(seconds=rng.randint(1, 90))
        rows.append((
            f"EAP_CMD_{idx:05d}",
            eqp[0],
            rng.choice(["START", "STOP", "PAUSE", "RESUME", "PP_SELECT", "GO_LOCAL", "GO_REMOTE"]),
            rng.choice(["MES", "RTD", "operator", "engineer"]),
            requested,
            ack,
            completed,
            status,
            rng.choice(["S2F41", "S2F49", "S2F21", "S7F3"]),
            rng.choice(["HCACK-3", "TIMEOUT", "INTERLOCK", "LOCAL_MODE"]) if status != "completed" else None,
            1 if status == "rejected" and rng.random() < 0.45 else 0,
        ))
    return rows


def eap_parameter_rows(rng: random.Random, equipment: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    active = [eqp for eqp in equipment if eqp[15] == 1 and eqp[13] != "not_integrated"]
    variable_specs = [
        ("SVID_TEMP", d("18.0"), d("26.0"), d("22.0"), d("1.8")),
        ("SVID_PRESS", d("80.0"), d("130.0"), d("105.0"), d("9.5")),
        ("SVID_RF", d("400.0"), d("650.0"), d("520.0"), d("45.0")),
        ("SVID_GAS", d("40.0"), d("120.0"), d("82.0"), d("18.0")),
        ("SVID_STAGE", d("-0.5"), d("0.5"), d("0.0"), d("0.18")),
        ("SVID_DOSE", d("20.0"), d("35.0"), d("28.0"), d("2.5")),
    ]
    rows: list[tuple[Any, ...]] = []
    for idx in range(1, 2201):
        eqp = rng.choice(active)
        variable_id, low, high, center, sigma = rng.choice(variable_specs)
        value = d(str(round(rng.gauss(float(center), float(sigma)), 5)))
        flag = "ok"
        if value < low or value > high:
            flag = rng.choice(["out_of_spec", "engineering_review"])
        elif rng.random() < 0.025:
            flag = "suspect"
        sample_time = dt("2025-02-01", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 105), seconds=rng.randint(0, 86400))
        rows.append((
            f"EAP_SMP_{idx:06d}",
            eqp[0],
            variable_id,
            sample_time,
            f"HF26{rng.randint(1, 520):05d}",
            value.quantize(d("0.00001")),
            low,
            high,
            flag,
        ))
    return rows


def eap_quality_issue_rows(rng: random.Random, equipment: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    unstable = [eqp for eqp in equipment if eqp[13] in {"unstable", "online_with_warning", "not_integrated"}]
    rows: list[tuple[Any, ...]] = []
    templates = [
        ("variable_mapping_gap", "变量表缺少设备商新增SVID，导致部分参数无法采集。"),
        ("recipe_compare_false_alarm", "Recipe compare包含注释行差异，造成误报。"),
        ("heartbeat_loss", "现场网络交换机重启造成心跳丢失。"),
        ("carrier_id_inconsistent", "Carrier ID读取格式有前导零差异。"),
        ("state_mapping_unknown", "设备状态码扩展后EAP字典未同步。"),
    ]
    for idx in range(1, 21):
        eqp = rng.choice(unstable or equipment)
        issue_type, note = rng.choice(templates)
        first = dt("2025-02-01", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 90))
        rows.append((
            f"EAP_DQ_{idx:04d}",
            eqp[0],
            issue_type,
            first,
            first + timedelta(days=rng.randint(1, 25)),
            rng.choice(["open", "monitoring", "closed"]),
            rng.randint(5, 260),
            rng.choice(["EAP-张工", "客户设备-王工", "网络组", "设备商FAE"]),
            note,
        ))
    return rows


def eap_shift_kpi_rows(rng: random.Random, equipment: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    rows: list[tuple[Any, ...]] = []
    idx = 1
    for eqp in equipment:
        if eqp[13] == "not_integrated":
            continue
        for day_offset in range(0, 30):
            shift_date = date(2025, 5, 1) + timedelta(days=day_offset)
            for shift in ["D", "N"]:
                online = d(str(round(rng.uniform(0.88, 0.999), 4)))
                if eqp[13] in {"unstable", "online_with_warning"}:
                    online -= d(str(round(rng.uniform(0.03, 0.18), 4)))
                recipe_rate = d(str(round(rng.uniform(0.92, 1.0), 4)))
                rows.append((
                    f"EAP_KPI_{idx:06d}",
                    eqp[0],
                    shift_date,
                    shift,
                    max(d("0.5000"), online).quantize(d("0.0001")),
                    recipe_rate.quantize(d("0.0001")),
                    rng.randint(120, 2600) if eqp[13] in {"unstable", "online_with_warning"} else rng.randint(80, 900),
                    rng.randint(0, 8),
                    rng.randint(0, 5),
                ))
                idx += 1
    return rows


def eap_notes() -> list[tuple[Any, ...]]:
    return [
        ("EAP_NOTE_001", "boundary", "本库是eap_operations_mock，独立于采购数据和CIM合同履约库。"),
        ("EAP_NOTE_002", "domain", "EAP数据以设备连接、SECS/GEM事件、Recipe、报警、远程命令和参数采集为主。"),
        ("EAP_NOTE_003", "realism", "合同写EAP Type授权，EAP运行库按设备端点和设备类型记录，二者不是一一对应。"),
        ("EAP_NOTE_004", "mismatch", "部分设备not_integrated或unstable，模拟现场设备商变量表、网络和Recipe比对差异。"),
        ("EAP_NOTE_005", "relation", "equipment_code可与MES库mes_equipment.eap_equipment_code松耦合关联。"),
    ]


def insert_eap_data(args: argparse.Namespace, rng: random.Random) -> None:
    equipment = eap_equipment_rows(rng)
    recipes = eap_recipe_catalog_rows(rng)
    with connect(args, args.eap_db) as conn:
        with conn.cursor() as cursor:
            execute_many(cursor, "INSERT INTO eap_sites VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_site_rows())
            execute_many(cursor, "INSERT INTO eap_equipment VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", equipment)
            execute_many(cursor, "INSERT INTO eap_event_definitions VALUES (%s,%s,%s,%s,%s)", eap_event_definition_rows())
            execute_many(cursor, "INSERT INTO eap_variable_mappings VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_variable_mapping_rows())
            execute_many(cursor, "INSERT INTO eap_recipe_catalog VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", recipes)
            execute_many(cursor, "INSERT INTO eap_connection_sessions VALUES (%s,%s,%s,%s,%s,%s,%s,%s)", eap_connection_session_rows(rng, equipment))
            execute_many(cursor, "INSERT INTO eap_recipe_downloads VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_recipe_download_rows(rng, equipment, recipes))
            execute_many(cursor, "INSERT INTO eap_collection_events VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_collection_event_rows(rng, equipment))
            execute_many(cursor, "INSERT INTO eap_alarm_events VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_alarm_rows(rng, equipment))
            execute_many(cursor, "INSERT INTO eap_remote_commands VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_command_rows(rng, equipment))
            execute_many(cursor, "INSERT INTO eap_parameter_samples VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_parameter_rows(rng, equipment))
            execute_many(cursor, "INSERT INTO eap_data_quality_issues VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_quality_issue_rows(rng, equipment))
            execute_many(cursor, "INSERT INTO eap_shift_kpis VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", eap_shift_kpi_rows(rng, equipment))
            execute_many(cursor, "INSERT INTO eap_scenario_notes VALUES (%s,%s,%s)", eap_notes())


def mes_site_rows() -> list[tuple[Any, ...]]:
    return [(
        "MES_SITE_SEEYA_HF_OLED",
        PROJECT_ID,
        CONTRACT_NO,
        CUSTOMER_NAME,
        "合肥视涯 12英寸硅基 OLED 产线",
        "MES-2025.04-patch1",
        date(2025, 1, 20),
        "production_hypercare",
        "MES数据独立模拟，关注批次、路线、工序、WIP和生产履历。",
    )]


def mes_product_rows() -> list[tuple[Any, ...]]:
    return [
        ("PROD_OLED12_A", "OLED12-A", "12inch OLED", "A3", d("0.9200"), "mass_production"),
        ("PROD_OLED12_B", "OLED12-B", "12inch OLED", "B1", d("0.8900"), "engineering_ramp"),
        ("PROD_OLED12_C", "OLED12-C", "12inch OLED", "C0", d("0.8600"), "pilot"),
        ("PROD_WAT_TEST", "WAT-TEST", "WAT monitor", "R2", d("0.9700"), "monitor"),
        ("PROD_ENG_SPLIT", "ENG-SPLIT", "engineering split lot", "E1", d("0.7000"), "engineering"),
    ]


def mes_route_rows() -> list[tuple[Any, ...]]:
    return [
        ("ROUTE_OLED_A", "PROD_OLED12_A", "RTE-OLED-01", "v5.2", "effective", date(2025, 1, 20)),
        ("ROUTE_OLED_B", "PROD_OLED12_B", "RTE-OLED-02", "v2.8", "effective", date(2025, 2, 10)),
        ("ROUTE_OLED_C", "PROD_OLED12_C", "RTE-OLED-ENG", "v0.9", "engineering", date(2025, 3, 5)),
        ("ROUTE_WAT", "PROD_WAT_TEST", "RTE-WAT-01", "v3.1", "effective", date(2025, 1, 20)),
        ("ROUTE_ENG", "PROD_ENG_SPLIT", "RTE-ENG-SPLIT", "v1.0", "engineering", date(2025, 2, 1)),
    ]


def mes_operation_rows() -> list[tuple[Any, ...]]:
    ops = [
        ("OP_START", 10, "START", "Lot Start", "START", 20, 0, 0),
        ("OP_PHOTO_COAT", 20, "PHOTO-COAT", "Photo Coating", "PHOTO", 180, 1, 1),
        ("OP_LITHO_EXP", 30, "LITHO-EXP", "Lithography Exposure", "PHOTO", 240, 1, 1),
        ("OP_DEV", 40, "DEV", "Develop", "PHOTO", 120, 1, 1),
        ("OP_ETCH", 50, "ETCH", "Etch Process", "ETCH", 210, 1, 1),
        ("OP_CVD", 60, "CVD", "CVD Deposition", "THIN_FILM", 260, 1, 1),
        ("OP_PVD", 70, "PVD", "PVD Deposition", "THIN_FILM", 220, 1, 1),
        ("OP_METRO", 80, "METRO", "Metrology", "METROLOGY", 90, 0, 1),
        ("OP_WET", 90, "WET-CLEAN", "Wet Clean", "WET", 160, 1, 0),
        ("OP_TEST", 100, "E-TEST", "Electrical Test", "TEST", 140, 0, 1),
        ("OP_PACK", 110, "PACK", "Pack & Complete", "PACK", 60, 0, 0),
    ]
    routes = ["ROUTE_OLED_A", "ROUTE_OLED_B", "ROUTE_OLED_C", "ROUTE_WAT", "ROUTE_ENG"]
    rows: list[tuple[Any, ...]] = []
    for route in routes:
        for op_id, seq, code, name, area, cycle, recipe, measure in ops:
            if route == "ROUTE_WAT" and code in {"PHOTO-COAT", "LITHO-EXP", "DEV", "ETCH", "CVD", "PVD"}:
                continue
            if route == "ROUTE_ENG" and code == "PACK":
                continue
            rows.append((f"{route}_{op_id}", route, seq, code, name, area, cycle, recipe, measure))
    return rows


def mes_equipment_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    rows: list[tuple[Any, ...]] = []
    eqp_types = [("LITHO", "PHOTO", 4), ("ETCH", "ETCH", 5), ("CVD", "THIN_FILM", 4), ("PVD", "THIN_FILM", 3), ("METROLOGY", "METROLOGY", 4), ("WET", "WET", 3), ("TEST", "TEST", 2)]
    idx = 1
    for eqp_type, area, count in eqp_types:
        for _ in range(count):
            status = rng.choices(["productive", "standby", "engineering", "down", "not_mes_controlled"], weights=[68, 14, 8, 6, 4])[0]
            code = f"{eqp_type}-{idx:03d}"
            rows.append((
                f"MES_EQP_{idx:03d}",
                "MES_SITE_SEEYA_HF_OLED",
                code,
                eqp_type,
                area,
                status,
                code if status != "not_mes_controlled" else None,
                "MES和EAP设备编码一致" if status != "not_mes_controlled" else "设备未纳入EAP控制，只在MES台账保留。",
            ))
            idx += 1
    return rows


def mes_lot_rows(rng: random.Random, products: list[tuple[Any, ...]], routes: list[tuple[Any, ...]], operations: list[tuple[Any, ...]], equipment: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    route_by_product = {route[1]: route for route in routes}
    ops_by_route: dict[str, list[tuple[Any, ...]]] = {}
    for op in operations:
        ops_by_route.setdefault(op[1], []).append(op)
    productive_eqp = [eqp for eqp in equipment if eqp[5] != "not_mes_controlled"]
    rows: list[tuple[Any, ...]] = []
    for idx in range(1, 701):
        product = rng.choices(products, weights=[42, 24, 12, 14, 8])[0]
        route = route_by_product[product[0]]
        route_ops = sorted(ops_by_route[route[0]], key=lambda row: row[2])
        op = rng.choice(route_ops)
        status = rng.choices(["running", "queue", "hold", "completed", "scrapped_partial", "engineering_hold"], weights=[36, 24, 12, 22, 3, 3])[0]
        created = dt("2025-01-20", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 130), seconds=rng.randint(0, 86400))
        completed = None
        if status in {"completed", "scrapped_partial"}:
            completed = created + timedelta(days=rng.randint(5, 32), hours=rng.randint(0, 20))
        qty = rng.randint(12, 25)
        current_qty = max(0, qty - rng.choice([0, 0, 0, 1, 2, 3]))
        rows.append((
            f"MES_LOT_{idx:05d}",
            "MES_SITE_SEEYA_HF_OLED",
            f"HF26{idx:05d}",
            product[0],
            route[0],
            rng.choices(["normal", "hot", "engineering", "rework"], weights=[72, 12, 10, 6])[0],
            qty,
            current_qty,
            status,
            op[0],
            rng.choice(productive_eqp)[2],
            created,
            completed,
            f"CO-{date(2025, rng.randint(1, 5), 1):%Y%m}-{rng.randint(1, 60):03d}",
        ))
    return rows


def mes_event_and_track_rows(
    rng: random.Random,
    lots: list[tuple[Any, ...]],
    operations: list[tuple[Any, ...]],
    equipment: list[tuple[Any, ...]],
) -> tuple[list[tuple[Any, ...]], list[tuple[Any, ...]], list[tuple[Any, ...]], list[tuple[Any, ...]], list[tuple[Any, ...]], list[tuple[Any, ...]]]:
    ops_by_route: dict[str, list[tuple[Any, ...]]] = {}
    for op in operations:
        ops_by_route.setdefault(op[1], []).append(op)
    eqp_by_area: dict[str, list[tuple[Any, ...]]] = {}
    for eqp in equipment:
        if eqp[5] != "not_mes_controlled":
            eqp_by_area.setdefault(eqp[4], []).append(eqp)

    events: list[tuple[Any, ...]] = []
    tracks: list[tuple[Any, ...]] = []
    holds: list[tuple[Any, ...]] = []
    reworks: list[tuple[Any, ...]] = []
    scraps: list[tuple[Any, ...]] = []
    measurements: list[tuple[Any, ...]] = []

    event_idx = track_idx = hold_idx = rework_idx = scrap_idx = meas_idx = 1
    for lot in lots:
        route_ops = sorted(ops_by_route[lot[4]], key=lambda row: row[2])
        start_time = lot[11]
        qty = lot[6]
        max_steps = rng.randint(min(4, len(route_ops)), min(10, len(route_ops)))
        for step_no, op in enumerate(route_ops[:max_steps], start=1):
            area_eqp = eqp_by_area.get(op[5]) or [eqp for eqp in equipment if eqp[5] != "not_mes_controlled"]
            eqp = rng.choice(area_eqp)
            track_in = start_time + timedelta(hours=step_no * rng.randint(3, 12), minutes=rng.randint(0, 59))
            cycle_minutes = max(20, int(rng.gauss(op[6], op[6] * 0.22)))
            track_out = track_in + timedelta(minutes=cycle_minutes)
            output_qty = max(0, qty - rng.choice([0, 0, 0, 1]))
            result = rng.choices(["pass", "pass_with_warning", "fail", "engineering_skip"], weights=[84, 9, 5, 2])[0]
            rework_flag = 1 if result == "fail" and rng.random() < 0.35 else 0
            hold_flag = 1 if result in {"fail", "pass_with_warning"} and rng.random() < 0.45 else 0
            tracks.append((
                f"MES_TRK_{track_idx:06d}",
                lot[0],
                op[0],
                eqp[2],
                track_in,
                track_out,
                qty,
                output_qty,
                f"RCP_{eqp[3]}_{rng.randint(1, 8):03d}" if op[7] else None,
                result,
                rework_flag,
                hold_flag,
            ))
            track_idx += 1
            events.append((f"MES_EVT_{event_idx:06d}", lot[0], track_in, "TRACK_IN", op[0], eqp[2], qty, qty, rng.choice(["op001", "op002", "op003"]), None, "MES"))
            event_idx += 1
            events.append((f"MES_EVT_{event_idx:06d}", lot[0], track_out, "TRACK_OUT", op[0], eqp[2], qty, output_qty, rng.choice(["op001", "op002", "op003"]), result, "MES"))
            event_idx += 1
            if hold_flag:
                hold_time = track_out + timedelta(minutes=rng.randint(1, 120))
                open_hold = rng.random() < 0.16
                release_time = None if open_hold else hold_time + timedelta(hours=rng.randint(2, 72))
                holds.append((
                    f"MES_HOLD_{hold_idx:05d}",
                    lot[0],
                    hold_time,
                    release_time,
                    rng.choice(["HOLD_SPC", "HOLD_RECIPE", "HOLD_EQUIPMENT", "HOLD_ENGINEERING", "HOLD_QA"]),
                    rng.choice(["SPC alarm review", "Recipe mismatch", "Equipment alarm follow-up", "Engineering split confirmation", "Quality review"]),
                    rng.choice(["生产", "质量", "工艺", "自动化"]),
                    None if open_hold else rng.choice(["qa001", "pe002", "leader01"]),
                    "open" if open_hold else "released",
                ))
                events.append((f"MES_EVT_{event_idx:06d}", lot[0], hold_time, "HOLD", op[0], eqp[2], output_qty, output_qty, "system", holds[-1][5], "MES"))
                event_idx += 1
                hold_idx += 1
            if rework_flag:
                target_op = route_ops[max(0, step_no - rng.randint(2, 4))][0]
                requested = track_out + timedelta(hours=rng.randint(1, 12))
                reworks.append((
                    f"MES_RW_{rework_idx:05d}",
                    lot[0],
                    op[0],
                    target_op,
                    rng.choice(["CD out of control", "particle issue", "recipe mismatch", "engineering request"]),
                    requested,
                    requested + timedelta(hours=rng.randint(2, 24)),
                    None if rng.random() < 0.18 else requested + timedelta(days=rng.randint(1, 5)),
                    rng.choice(["approved", "completed", "in_progress"]),
                ))
                rework_idx += 1
            if result == "fail" and rng.random() < 0.28:
                scrap_qty = rng.randint(1, max(1, min(3, output_qty)))
                scraps.append((
                    f"MES_SCRAP_{scrap_idx:05d}",
                    lot[0],
                    op[0],
                    track_out + timedelta(minutes=rng.randint(10, 180)),
                    scrap_qty,
                    rng.choice(["DEF_PARTICLE", "DEF_CD_SHIFT", "DEF_OPEN_SHORT", "DEF_CONTAMINATION"]),
                    rng.choice(["process", "equipment", "material", "unknown"]),
                    rng.choice(["qa_manager", "prod_leader", "pe_manager"]),
                    d(scrap_qty * rng.randint(600, 2600)),
                ))
                scrap_idx += 1
            if op[8]:
                for _ in range(rng.randint(1, 3)):
                    low = d(str(round(rng.uniform(0.8, 4.0), 3)))
                    high = low + d(str(round(rng.uniform(0.8, 2.5), 3)))
                    value = d(str(round(rng.uniform(float(low) - 0.2, float(high) + 0.25), 5)))
                    judge = "pass" if low <= value <= high else rng.choice(["fail", "review"])
                    measurements.append((
                        f"MES_MEAS_{meas_idx:06d}",
                        lot[0],
                        op[0],
                        track_out + timedelta(minutes=rng.randint(5, 90)),
                        rng.choice(["CD", "Thickness", "Overlay", "Resistance", "ParticleCount"]),
                        value,
                        low,
                        high,
                        judge,
                        f"SPC_RULE_{op[4]}_{rng.randint(1, 5):02d}",
                    ))
                    meas_idx += 1
            qty = output_qty
            if lot[8] in {"hold", "engineering_hold"} and rng.random() < 0.22:
                break
    return events, tracks, holds, reworks, scraps, measurements


def mes_wip_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    areas = ["START", "PHOTO", "ETCH", "THIN_FILM", "METROLOGY", "WET", "TEST", "PACK"]
    ops = ["START", "PHOTO-COAT", "LITHO-EXP", "ETCH", "CVD", "PVD", "METRO", "WET-CLEAN", "E-TEST", "PACK"]
    rows: list[tuple[Any, ...]] = []
    idx = 1
    for day_offset in range(0, 30):
        for area in areas:
            for _ in range(2):
                queue = rng.randint(2, 42)
                hold = rng.randint(0, 9)
                avg_queue = d(str(round(rng.uniform(0.5, 18.0), 2)))
                bottleneck = 1 if queue > 30 or avg_queue > d("12.0") else 0
                rows.append((
                    f"MES_WIP_{idx:05d}",
                    dt("2025-05-01", rng.choice([8, 20]), 0) + timedelta(days=day_offset),
                    area,
                    rng.choice(ops),
                    queue,
                    hold,
                    avg_queue,
                    bottleneck,
                ))
                idx += 1
    return rows


def mes_shift_kpi_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    areas = ["PHOTO", "ETCH", "THIN_FILM", "METROLOGY", "WET", "TEST"]
    rows: list[tuple[Any, ...]] = []
    idx = 1
    for day_offset in range(0, 45):
        day = date(2025, 4, 15) + timedelta(days=day_offset)
        for area in areas:
            for shift in ["D", "N"]:
                starts = rng.randint(12, 70)
                moves = starts + rng.randint(-8, 24)
                completes = max(0, moves - rng.randint(0, 10))
                rows.append((
                    f"MES_KPI_{idx:05d}",
                    day,
                    shift,
                    area,
                    starts,
                    moves,
                    completes,
                    rng.randint(0, 8),
                    rng.randint(0, 5),
                    rng.randint(0, 12),
                    d(str(round(rng.uniform(18, 96), 2))),
                    d(str(round(rng.uniform(0.88, 1.0), 4))),
                ))
                idx += 1
    return rows


def mes_user_action_rows(rng: random.Random, lots: list[tuple[Any, ...]]) -> list[tuple[Any, ...]]:
    actions = ["LOGIN", "TRACK_IN", "TRACK_OUT", "HOLD_LOT", "RELEASE_HOLD", "APPROVE_REWORK", "CHANGE_PRIORITY", "EXPORT_REPORT", "MASTER_DATA_EDIT"]
    roles = ["operator", "shift_leader", "process_engineer", "qa_engineer", "mes_admin"]
    rows = []
    for idx in range(1, 501):
        action_time = dt("2025-02-01", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 118), seconds=rng.randint(0, 86400))
        action = rng.choice(actions)
        lot = rng.choice(lots)
        rows.append((
            f"MES_ACT_{idx:05d}",
            action_time,
            f"user{rng.randint(1, 80):03d}",
            rng.choice(roles),
            action,
            "lot" if action not in {"LOGIN", "EXPORT_REPORT", "MASTER_DATA_EDIT"} else rng.choice(["session", "report", "master_data"]),
            lot[2] if action not in {"LOGIN", "EXPORT_REPORT"} else f"OBJ-{rng.randint(1, 300):04d}",
            rng.choices(["success", "failed", "denied"], weights=[92, 5, 3])[0],
            f"10.20.{rng.randint(1, 18)}.{rng.randint(2, 250)}",
        ))
    return rows


def mes_data_quality_rows(rng: random.Random) -> list[tuple[Any, ...]]:
    templates = [
        ("missing_trackout", "部分批次缺少TrackOut，通常由网络重试造成。"),
        ("duplicate_lot_event", "EAP重发事件导致MES事件重复入库。"),
        ("route_version_gap", "工程批次使用临时路线，主数据审批晚于生产。"),
        ("equipment_code_unmapped", "少数MES设备未纳入EAP控制，编码无法关联。"),
        ("operator_manual_override", "夜班存在较多手工改优先级动作。"),
        ("measurement_late_upload", "计量数据晚于TrackOut上传，影响实时SPC。"),
    ]
    rows = []
    for idx in range(1, 25):
        issue_type, note = rng.choice(templates)
        first = dt("2025-02-01", rng.randint(0, 23), rng.randint(0, 59)) + timedelta(days=rng.randint(0, 110))
        rows.append((
            f"MES_DQ_{idx:04d}",
            issue_type,
            first,
            first + timedelta(days=rng.randint(1, 18)),
            rng.choice(["open", "monitoring", "closed"]),
            rng.randint(2, 65),
            rng.choice(["MES-王工", "客户IT-周工", "生产领班", "数据治理"]),
            note,
        ))
    return rows


def mes_notes() -> list[tuple[Any, ...]]:
    return [
        ("MES_NOTE_001", "boundary", "本库是mes_operations_mock，独立于采购数据和CIM合同履约库。"),
        ("MES_NOTE_002", "domain", "MES数据以产品、路线、工序、批次、过站、Hold、Rework、Scrap、WIP和班次KPI为主。"),
        ("MES_NOTE_003", "realism", "MES批次数据和合同模块不是一一对应；合同的MES客制化在这里表现为大量运行事实。"),
        ("MES_NOTE_004", "relation", "mes_equipment.eap_equipment_code可关联EAP库eap_equipment.equipment_code，但存在未纳入EAP控制设备。"),
        ("MES_NOTE_005", "mismatch", "部分批次存在Hold、重工、计量晚上传和人工改优先级，模拟真实上线后数据噪声。"),
    ]


def insert_mes_data(args: argparse.Namespace, rng: random.Random) -> None:
    products = mes_product_rows()
    routes = mes_route_rows()
    operations = mes_operation_rows()
    equipment = mes_equipment_rows(rng)
    lots = mes_lot_rows(rng, products, routes, operations, equipment)
    events, tracks, holds, reworks, scraps, measurements = mes_event_and_track_rows(rng, lots, operations, equipment)
    with connect(args, args.mes_db) as conn:
        with conn.cursor() as cursor:
            execute_many(cursor, "INSERT INTO mes_sites VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", mes_site_rows())
            execute_many(cursor, "INSERT INTO mes_products VALUES (%s,%s,%s,%s,%s,%s)", products)
            execute_many(cursor, "INSERT INTO mes_routes VALUES (%s,%s,%s,%s,%s,%s)", routes)
            execute_many(cursor, "INSERT INTO mes_operations VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", operations)
            execute_many(cursor, "INSERT INTO mes_equipment VALUES (%s,%s,%s,%s,%s,%s,%s,%s)", equipment)
            execute_many(cursor, "INSERT INTO mes_lots VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", lots)
            execute_many(cursor, "INSERT INTO mes_lot_events VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", events)
            execute_many(cursor, "INSERT INTO mes_track_records VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", tracks)
            execute_many(cursor, "INSERT INTO mes_hold_records VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", holds)
            execute_many(cursor, "INSERT INTO mes_rework_records VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", reworks)
            execute_many(cursor, "INSERT INTO mes_scrap_records VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", scraps)
            execute_many(cursor, "INSERT INTO mes_measurement_results VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", measurements)
            execute_many(cursor, "INSERT INTO mes_wip_snapshots VALUES (%s,%s,%s,%s,%s,%s,%s,%s)", mes_wip_rows(rng))
            execute_many(cursor, "INSERT INTO mes_shift_kpis VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s)", mes_shift_kpi_rows(rng))
            execute_many(cursor, "INSERT INTO mes_user_actions VALUES (%s,%s,%s,%s,%s,%s,%s,%s,%s)", mes_user_action_rows(rng, lots))
            execute_many(cursor, "INSERT INTO mes_data_quality_issues VALUES (%s,%s,%s,%s,%s,%s,%s,%s)", mes_data_quality_rows(rng))
            execute_many(cursor, "INSERT INTO mes_scenario_notes VALUES (%s,%s,%s)", mes_notes())


def summarize_db(args: argparse.Namespace, db: str) -> None:
    with connect(args, db) as conn:
        with conn.cursor() as cursor:
            cursor.execute("SELECT TABLE_NAME AS table_name FROM information_schema.tables WHERE table_schema=%s ORDER BY TABLE_NAME", (db,))
            tables = [row["table_name"] for row in cursor.fetchall()]
            print(f"Initialized MySQL database: {db}")
            for table in tables:
                cursor.execute(f"SELECT COUNT(*) AS c FROM {ident(table)}")
                print(f"{table}: {cursor.fetchone()['c']}")


def main() -> None:
    args = parse_args()
    rng = random.Random(SEED)
    init_eap_schema(args)
    init_mes_schema(args)
    insert_eap_data(args, rng)
    insert_mes_data(args, rng)
    summarize_db(args, args.eap_db)
    summarize_db(args, args.mes_db)


if __name__ == "__main__":
    main()
