import tempfile
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

from coverage_summary import (
    AggregateCoverage,
    CoverageReportError,
    discover_production_modules,
    parse_aggregate_report,
    parse_lcov_report,
    combine_coverage,
)


class ParseAggregateReportTests(unittest.TestCase):
    def write_report(self, content: str) -> Path:
        directory = tempfile.TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        report = Path(directory.name) / "jacoco.xml"
        report.write_text(content, encoding="utf-8")
        return report

    def test_calculates_weighted_line_coverage_and_module_breakdown(self):
        report = self.write_report(
            '<report name="aggregate">'
            '<group name="clinerya-core"><counter type="LINE" missed="3" covered="7"/></group>'
            '<group name="clinerya-users-domain"><counter type="LINE" missed="1" covered="9"/></group>'
            '<counter type="LINE" missed="4" covered="16"/>'
            '</report>'
        )

        result = parse_aggregate_report(
            report, {"clinerya-core", "clinerya-users-domain"}
        )

        self.assertEqual((result.covered_lines, result.total_lines), (16, 20))
        self.assertEqual(result.coverage_percent, 80.0)
        self.assertEqual(result.modules["clinerya-core"].coverage_percent, 70.0)
        self.assertEqual(result.modules["clinerya-users-domain"].coverage_percent, 90.0)

    def test_rejects_report_missing_expected_module(self):
        report = self.write_report(
            '<report name="aggregate">'
            '<group name="clinerya-core"><counter type="LINE" missed="0" covered="4"/></group>'
            '<counter type="LINE" missed="0" covered="4"/>'
            '</report>'
        )

        with self.assertRaisesRegex(CoverageReportError, "clinerya-patients-domain"):
            parse_aggregate_report(
                report, {"clinerya-core", "clinerya-patients-domain"}
            )

    def test_rejects_report_without_line_counters(self):
        report = self.write_report('<report name="aggregate"/>')

        with self.assertRaisesRegex(CoverageReportError, "LINE"):
            parse_aggregate_report(report, {"clinerya-core"})

    def test_discovers_nested_java_artifacts_and_skips_empty_jars(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "pom.xml").write_text(
                '<project xmlns="http://maven.apache.org/POM/4.0.0">'
                '<packaging>pom</packaging><artifactId>root</artifactId>'
                '<modules><module>services</module></modules></project>',
                encoding="utf-8",
            )
            services = root / "services"
            services.mkdir()
            (services / "pom.xml").write_text(
                '<project xmlns="http://maven.apache.org/POM/4.0.0">'
                '<packaging>pom</packaging><artifactId>services</artifactId>'
                '<modules><module>core</module><module>empty</module></modules></project>',
                encoding="utf-8",
            )
            core = services / "core"
            (core / "src/main/java/com/example").mkdir(parents=True)
            (core / "pom.xml").write_text(
                '<project xmlns="http://maven.apache.org/POM/4.0.0">'
                '<artifactId>core-domain</artifactId><packaging>jar</packaging></project>',
                encoding="utf-8",
            )
            (core / "src/main/java/com/example/Core.java").write_text("class Core {}", encoding="utf-8")
            empty = services / "empty"
            empty.mkdir()
            (empty / "pom.xml").write_text(
                '<project xmlns="http://maven.apache.org/POM/4.0.0">'
                '<artifactId>empty-adapter</artifactId><packaging>jar</packaging></project>',
                encoding="utf-8",
            )

            self.assertEqual(discover_production_modules(root / "pom.xml"), {"core-domain"})

    def test_coverage_module_depends_on_all_java_production_artifacts(self):
        repository = Path(__file__).resolve().parents[3]
        expected = discover_production_modules(repository / "pom.xml")
        coverage_pom = ET.parse(repository / "clinerya-coverage" / "pom.xml").getroot()
        namespace = {"m": "http://maven.apache.org/POM/4.0.0"}
        dependencies = {
            node.text
            for node in coverage_pom.findall("m:dependencies/m:dependency/m:artifactId", namespace)
        }

        self.assertEqual(dependencies, expected)


class FrontendCoverageReportTests(unittest.TestCase):
    def test_parses_lcov_lines_and_weights_combined_stacks(self):
        with tempfile.TemporaryDirectory() as temporary:
            report = Path(temporary) / "lcov.info"
            report.write_text(
                "TN:\nSF:src/a.ts\nDA:1,4\nDA:2,0\nLF:2\nLH:1\nend_of_record\n"
                "TN:\nSF:src/b.ts\nDA:1,3\nLF:1\nLH:1\nend_of_record\n",
                encoding="utf-8",
            )
            frontend = parse_lcov_report(report)

        combined = combine_coverage(
            AggregateCoverage(8, 2, {}), frontend
        )
        self.assertEqual((frontend.covered_lines, frontend.total_lines), (2, 3))
        self.assertEqual((combined.covered_lines, combined.total_lines), (4, 13))
        self.assertAlmostEqual(combined.coverage_percent, 100 * 4 / 13)

    def test_rejects_lcov_with_no_executable_lines(self):
        with tempfile.TemporaryDirectory() as temporary:
            report = Path(temporary) / "lcov.info"
            report.write_text("TN:\nSF:src/empty.ts\nend_of_record\n", encoding="utf-8")
            with self.assertRaisesRegex(CoverageReportError, "líneas ejecutables"):
                parse_lcov_report(report)

    def test_rejects_lcov_when_hit_summary_disagrees_with_line_data(self):
        with tempfile.TemporaryDirectory() as temporary:
            report = Path(temporary) / "lcov.info"
            report.write_text(
                "TN:\nSF:src/a.ts\nDA:1,1\nLF:2\nLH:1\nend_of_record\n",
                encoding="utf-8",
            )
            with self.assertRaisesRegex(CoverageReportError, "LF/LH"):
                parse_lcov_report(report)


if __name__ == "__main__":
    unittest.main()
