#!/usr/bin/env python3
"""Validate and summarize the JaCoCo report-aggregate XML."""

from __future__ import annotations

import argparse
import json
import sys
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path

MAVEN_NS = "{http://maven.apache.org/POM/4.0.0}"


class CoverageReportError(ValueError):
    """Raised when an aggregate report is incomplete or invalid."""


@dataclass(frozen=True)
class ModuleCoverage:
    missed_lines: int
    covered_lines: int

    @property
    def total_lines(self) -> int:
        return self.missed_lines + self.covered_lines

    @property
    def coverage_percent(self) -> float:
        if not self.total_lines:
            return 100.0
        return self.covered_lines * 100.0 / self.total_lines


@dataclass(frozen=True)
class AggregateCoverage:
    missed_lines: int
    covered_lines: int
    modules: dict[str, ModuleCoverage]

    @property
    def total_lines(self) -> int:
        return self.missed_lines + self.covered_lines

    @property
    def coverage_percent(self) -> float:
        if not self.total_lines:
            return 0.0
        return self.covered_lines * 100.0 / self.total_lines


def _line_counter(element: ET.Element) -> tuple[int, int] | None:
    counter = next(
        (item for item in element.findall("counter") if item.get("type") == "LINE"),
        None,
    )
    if counter is None:
        return None
    try:
        return int(counter.attrib["missed"]), int(counter.attrib["covered"])
    except (KeyError, ValueError) as exc:
        raise CoverageReportError("Contador LINE inválido en reporte JaCoCo") from exc


def parse_aggregate_report(
    report_path: Path, expected_modules: set[str]
) -> AggregateCoverage:
    """Read module groups and verify no expected module disappeared from the report."""
    try:
        root = ET.parse(report_path).getroot()
    except (ET.ParseError, OSError) as exc:
        raise CoverageReportError(f"No se pudo leer el reporte JaCoCo: {exc}") from exc

    root_counts = _line_counter(root)
    if root_counts is None:
        raise CoverageReportError("El reporte JaCoCo no contiene contador LINE global")

    modules: dict[str, ModuleCoverage] = {}
    for group in root.findall(".//group"):
        name = group.get("name")
        if not name or name not in expected_modules:
            continue
        counts = _line_counter(group)
        if counts is None:
            raise CoverageReportError(f"El módulo {name} no tiene contador LINE")
        if name in modules:
            raise CoverageReportError(f"El módulo {name} aparece más de una vez")
        modules[name] = ModuleCoverage(missed_lines=counts[0], covered_lines=counts[1])

    missing = expected_modules - modules.keys()
    if missing:
        raise CoverageReportError(
            "Faltan módulos en el reporte JaCoCo: " + ", ".join(sorted(missing))
        )

    module_missed = sum(module.missed_lines for module in modules.values())
    module_covered = sum(module.covered_lines for module in modules.values())
    if root_counts != (module_missed, module_covered):
        raise CoverageReportError(
            "Los contadores globales no coinciden con la suma de módulos: "
            f"global={root_counts}, módulos={(module_missed, module_covered)}"
        )

    if root_counts == (0, 0):
        raise CoverageReportError("El reporte JaCoCo no contiene líneas ejecutables")
    return AggregateCoverage(
        missed_lines=module_missed,
        covered_lines=module_covered,
        modules=dict(sorted(modules.items())),
    )


def parse_lcov_report(report_path: Path) -> ModuleCoverage:
    """Parse an LCOV report and validate its per-file LF/LH totals."""
    try:
        lines = report_path.read_text(encoding="utf-8").splitlines()
    except OSError as exc:
        raise CoverageReportError(f"No se pudo leer LCOV: {exc}") from exc

    source: str | None = None
    line_hits: dict[tuple[str, int], int] = {}
    record_lines: dict[int, int] = {}
    record_lf: int | None = None
    record_lh: int | None = None

    def finish_record() -> None:
        nonlocal source, record_lines, record_lf, record_lh
        if source is None:
            if record_lines or record_lf is not None or record_lh is not None:
                raise CoverageReportError("Registro LCOV sin ruta SF")
            return
        if record_lf is not None and record_lf != len(record_lines):
            raise CoverageReportError(f"LF/LH no coincide con DA para {source}")
        covered = sum(hits > 0 for hits in record_lines.values())
        if record_lh is not None and record_lh != covered:
            raise CoverageReportError(f"LF/LH no coincide con DA para {source}")
        for number, hits in record_lines.items():
            key = (source, number)
            line_hits[key] = max(line_hits.get(key, 0), hits)
        source = None
        record_lines = {}
        record_lf = None
        record_lh = None

    for raw_line in lines:
        if raw_line.startswith("SF:"):
            if source is not None:
                finish_record()
            source = raw_line[3:]
            if not source:
                raise CoverageReportError("Ruta SF vacía en LCOV")
        elif raw_line.startswith("DA:"):
            try:
                number, hits, *_ = raw_line[3:].split(",")
                line_number = int(number)
                hit_count = int(hits)
            except (ValueError, TypeError) as exc:
                raise CoverageReportError("Entrada DA inválida en LCOV") from exc
            if source is None or line_number < 1 or hit_count < 0:
                raise CoverageReportError("Entrada DA inválida en LCOV")
            if line_number in record_lines:
                raise CoverageReportError(f"Línea DA duplicada para {source}:{line_number}")
            record_lines[line_number] = hit_count
        elif raw_line.startswith("LF:"):
            try:
                record_lf = int(raw_line[3:])
            except ValueError as exc:
                raise CoverageReportError("Contador LF inválido en LCOV") from exc
        elif raw_line.startswith("LH:"):
            try:
                record_lh = int(raw_line[3:])
            except ValueError as exc:
                raise CoverageReportError("Contador LH inválido en LCOV") from exc
        elif raw_line == "end_of_record":
            finish_record()

    if source is not None or record_lines or record_lf is not None or record_lh is not None:
        finish_record()
    if not line_hits:
        raise CoverageReportError("LCOV no contiene líneas ejecutables")

    covered = sum(hits > 0 for hits in line_hits.values())
    return ModuleCoverage(missed_lines=len(line_hits) - covered, covered_lines=covered)


def combine_coverage(
    backend: AggregateCoverage, frontend: ModuleCoverage
) -> AggregateCoverage:
    """Combine Java and frontend line totals using executable-line weighting."""
    modules = dict(backend.modules)
    modules["frontend"] = frontend
    return AggregateCoverage(
        missed_lines=backend.missed_lines + frontend.missed_lines,
        covered_lines=backend.covered_lines + frontend.covered_lines,
        modules=dict(sorted(modules.items())),
    )


def discover_production_modules(root_pom: Path) -> set[str]:
    """Find Maven JAR modules that contain Java production sources."""
    expected: set[str] = set()
    visited: set[Path] = set()

    def visit(pom_path: Path) -> None:
        pom_path = pom_path.resolve()
        if pom_path in visited:
            return
        visited.add(pom_path)
        try:
            project = ET.parse(pom_path).getroot()
        except (ET.ParseError, OSError) as exc:
            raise CoverageReportError(f"No se pudo leer el POM {pom_path}: {exc}") from exc

        artifact = project.findtext(f"{MAVEN_NS}artifactId")
        packaging = project.findtext(f"{MAVEN_NS}packaging", default="jar")
        source_dir = pom_path.parent / "src" / "main" / "java"
        if packaging == "jar" and artifact and any(source_dir.rglob("*.java")):
            expected.add(artifact)

        for module in project.findall(f"{MAVEN_NS}modules/{MAVEN_NS}module"):
            if module.text:
                visit(pom_path.parent / module.text / "pom.xml")

    visit(root_pom)
    if not expected:
        raise CoverageReportError(f"No hay módulos Java productivos en {root_pom}")
    return expected


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--report", type=Path, required=True, help="JaCoCo aggregate XML")
    parser.add_argument("--root-pom", type=Path, default=Path("pom.xml"))
    parser.add_argument("--threshold", type=float, help="Falla si la cobertura global es menor")
    parser.add_argument("--backend-threshold", type=float, help="Mínimo de cobertura Java")
    parser.add_argument("--frontend-threshold", type=float, help="Mínimo de cobertura TypeScript")
    parser.add_argument("--frontend-lcov", type=Path, help="LCOV del frontend para el total combinado")
    args = parser.parse_args()

    try:
        modules = discover_production_modules(args.root_pom)
        backend = parse_aggregate_report(args.report, modules)
        frontend = parse_lcov_report(args.frontend_lcov) if args.frontend_lcov else None
        result = combine_coverage(backend, frontend) if frontend else backend
    except CoverageReportError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2

    payload = {
        "coveredLines": result.covered_lines,
        "missedLines": result.missed_lines,
        "totalLines": result.total_lines,
        "coveragePercent": round(result.coverage_percent, 2),
        "moduleCount": len(result.modules),
        "modules": {
            name: {
                "coveredLines": module.covered_lines,
                "missedLines": module.missed_lines,
                "totalLines": module.total_lines,
                "coveragePercent": round(module.coverage_percent, 2),
            }
            for name, module in result.modules.items()
        },
    }
    if frontend:
        payload["backendCoveragePercent"] = round(backend.coverage_percent, 2)
        payload["frontendCoveragePercent"] = round(frontend.coverage_percent, 2)
    print(json.dumps(payload, indent=2, ensure_ascii=False))
    if args.threshold is not None and result.coverage_percent < args.threshold:
        print(
            f"ERROR: cobertura global {result.coverage_percent:.2f}% < {args.threshold:.2f}%",
            file=sys.stderr,
        )
        return 1
    if args.backend_threshold is not None and backend.coverage_percent < args.backend_threshold:
        print(
            f"ERROR: cobertura Java {backend.coverage_percent:.2f}% < {args.backend_threshold:.2f}%",
            file=sys.stderr,
        )
        return 1
    if args.frontend_threshold is not None:
        if frontend is None:
            print("ERROR: se requiere --frontend-lcov para validar su umbral", file=sys.stderr)
            return 2
        if frontend.coverage_percent < args.frontend_threshold:
            print(
                f"ERROR: cobertura frontend {frontend.coverage_percent:.2f}% < {args.frontend_threshold:.2f}%",
                file=sys.stderr,
            )
            return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
