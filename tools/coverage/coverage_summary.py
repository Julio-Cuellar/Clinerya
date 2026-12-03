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
    args = parser.parse_args()

    try:
        modules = discover_production_modules(args.root_pom)
        result = parse_aggregate_report(args.report, modules)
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
    print(json.dumps(payload, indent=2, ensure_ascii=False))
    if args.threshold is not None and result.coverage_percent < args.threshold:
        print(
            f"ERROR: cobertura global {result.coverage_percent:.2f}% < {args.threshold:.2f}%",
            file=sys.stderr,
        )
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
