import tempfile
import unittest
from pathlib import Path

from coverage_summary import CoverageReportError, parse_aggregate_report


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


if __name__ == "__main__":
    unittest.main()
