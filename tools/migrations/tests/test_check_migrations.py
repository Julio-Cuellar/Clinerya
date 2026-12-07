import unittest

from check_migrations import (
    LEGACY_MAX_INTEGER_VERSION,
    MigrationFile,
    Violation,
    check_migrations,
    parse_migration_name,
)


def mig(name: str) -> MigrationFile:
    parsed = parse_migration_name(name)
    assert parsed is not None, name
    return parsed


class ParseMigrationNameTests(unittest.TestCase):
    def test_parses_legacy_integer_version(self):
        parsed = mig("V76__billing_clinic_entitlements.sql")
        self.assertEqual(parsed.version, (76,))
        self.assertFalse(parsed.is_timestamp)

    def test_parses_timestamp_version(self):
        parsed = mig("V20261207_1530__billing_algo.sql")
        self.assertEqual(parsed.version, (20261207, 1530))
        self.assertTrue(parsed.is_timestamp)

    def test_timestamp_versions_sort_after_every_legacy_version(self):
        self.assertGreater(mig("V20261207_1530__x.sql").version, mig("V81__x.sql").version)

    def test_ignores_files_that_are_not_versioned_migrations(self):
        self.assertIsNone(parse_migration_name("README.md"))
        self.assertIsNone(parse_migration_name("R__repeatable.sql"))
        self.assertIsNone(parse_migration_name("V12_sin_doble_guion.sql"))


class DuplicateVersionTests(unittest.TestCase):
    def test_reports_two_files_with_the_same_version(self):
        violations = check_migrations(
            current=["V55__a.sql", "V55__b.sql", "V56__c.sql"],
            base=None,
            added=[],
            changed=[],
        )
        self.assertEqual([v.code for v in violations], ["duplicate-version"])
        self.assertIn("V55__a.sql", violations[0].message)
        self.assertIn("V55__b.sql", violations[0].message)

    def test_no_violations_when_versions_are_unique(self):
        self.assertEqual(
            check_migrations(current=["V1__a.sql", "V2__b.sql"], base=None, added=[], changed=[]),
            [],
        )


class NewMigrationTests(unittest.TestCase):
    base = ["V53__a.sql", "V54__b.sql"]

    def run_check(self, added, current=None, changed=()):
        return check_migrations(
            current=current if current is not None else self.base + list(added),
            base=self.base,
            added=list(added),
            changed=list(changed),
        )

    def test_accepts_new_legacy_version_above_base_max(self):
        self.assertEqual(self.run_check(["V55__c.sql"]), [])

    def test_accepts_new_timestamp_version(self):
        self.assertEqual(self.run_check(["V20261207_1530__c.sql"]), [])

    def test_rejects_version_not_greater_than_base_max(self):
        violations = self.run_check(["V10__c.sql"])
        self.assertEqual([v.code for v in violations], ["not-above-base"])

    def test_rejects_new_integer_version_above_legacy_ceiling(self):
        violations = self.run_check([f"V{LEGACY_MAX_INTEGER_VERSION + 1}__c.sql"])
        self.assertEqual([v.code for v in violations], ["use-timestamp"])

    def test_rejects_new_file_that_is_not_a_versioned_migration(self):
        violations = self.run_check(["no_version.sql"])
        self.assertEqual([v.code for v in violations], ["invalid-name"])

    def test_legacy_ceiling_matches_last_integer_migration(self):
        self.assertEqual(LEGACY_MAX_INTEGER_VERSION, 81)


class ImmutabilityTests(unittest.TestCase):
    def test_rejects_modified_or_deleted_migration_already_in_base(self):
        violations = check_migrations(
            current=["V54__b.sql"],
            base=["V53__a.sql", "V54__b.sql"],
            added=[],
            changed=["V53__a.sql"],
        )
        self.assertEqual([v.code for v in violations], ["modified-existing"])
        self.assertIn("V53__a.sql", violations[0].message)


class ViolationTests(unittest.TestCase):
    def test_violation_is_printable(self):
        self.assertIn("duplicate-version", str(Violation("duplicate-version", "msg")))


if __name__ == "__main__":
    unittest.main()
