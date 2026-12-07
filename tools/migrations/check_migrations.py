#!/usr/bin/env python3
"""Valida las migraciones Flyway para evitar choques entre ramas.

Reglas (ver Confluence, "Reglas del proyecto", sección 1.7.1):

* No puede haber dos migraciones con la misma versión.
* Una migración nueva debe tener una versión mayor que la más alta de la
  rama base (``--base-ref``).
* Las migraciones nuevas usan versión por marca de tiempo
  ``V<AAAAMMDD>_<HHMM>__nombre.sql``. Solo se admiten versiones enteras hasta
  ``LEGACY_MAX_INTEGER_VERSION``, que cubre las migraciones históricas.
* Una migración que ya existe en la rama base no se modifica ni se elimina.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

DEFAULT_MIGRATIONS_DIR = "clinerya-app/src/main/resources/db/migration"

# Última versión entera permitida. A partir de aquí las migraciones nuevas
# usan marca de tiempo (que siempre es mayor, p. ej. 20261207 > 81).
LEGACY_MAX_INTEGER_VERSION = 81

_NAME = re.compile(r"^V(?P<version>\d+(?:[._]\d+)*)__(?P<description>.+)\.sql$")
_TIMESTAMP_MIN_FIRST_PART = 10_000_000  # 8 dígitos: AAAAMMDD


@dataclass(frozen=True)
class MigrationFile:
    name: str
    version: tuple[int, ...]

    @property
    def is_timestamp(self) -> bool:
        return self.version[0] >= _TIMESTAMP_MIN_FIRST_PART


@dataclass(frozen=True)
class Violation:
    code: str
    message: str

    def __str__(self) -> str:
        return f"[{self.code}] {self.message}"


def parse_migration_name(name: str) -> MigrationFile | None:
    """Devuelve la migración versionada o ``None`` si el nombre no lo es."""
    match = _NAME.match(name)
    if match is None:
        return None
    parts = tuple(int(part) for part in re.split(r"[._]", match.group("version")))
    return MigrationFile(name=name, version=parts)


def check_migrations(
    current: list[str],
    base: list[str] | None,
    added: list[str],
    changed: list[str],
) -> list[Violation]:
    """Aplica las reglas y devuelve las violaciones encontradas.

    ``current``: archivos de migración en la rama actual.
    ``base``: archivos en la rama base, o ``None`` si no se compara.
    ``added``: archivos nuevos respecto a la base.
    ``changed``: archivos de la base modificados o eliminados.
    """
    violations: list[Violation] = []

    by_version: dict[tuple[int, ...], list[str]] = {}
    for name in current:
        parsed = parse_migration_name(name)
        if parsed is not None:
            by_version.setdefault(parsed.version, []).append(name)
    for names in by_version.values():
        if len(names) > 1:
            violations.append(
                Violation("duplicate-version", "Versión repetida: " + ", ".join(sorted(names)))
            )

    for name in changed:
        violations.append(
            Violation(
                "modified-existing",
                f"{name} ya existe en la rama base y no se puede modificar ni eliminar; "
                "crea una migración correctiva nueva.",
            )
        )

    base_versions = [m.version for m in map(parse_migration_name, base or []) if m is not None]
    base_max = max(base_versions) if base_versions else None

    for name in added:
        parsed = parse_migration_name(name)
        if parsed is None:
            violations.append(
                Violation(
                    "invalid-name",
                    f"{name} no cumple V<versión>__descripcion.sql; Flyway lo ignoraría o fallaría.",
                )
            )
            continue
        if base_max is not None and parsed.version <= base_max:
            violations.append(
                Violation(
                    "not-above-base",
                    f"{name} no es mayor que la versión más alta de la rama base "
                    f"({'.'.join(map(str, base_max))}). Renómbrala con una marca de tiempo.",
                )
            )
        if not parsed.is_timestamp and parsed.version[0] > LEGACY_MAX_INTEGER_VERSION:
            violations.append(
                Violation(
                    "use-timestamp",
                    f"{name} usa una versión entera mayor que V{LEGACY_MAX_INTEGER_VERSION}; "
                    "usa V<AAAAMMDD>_<HHMM>__nombre.sql.",
                )
            )

    return violations


def _git(*args: str) -> str:
    return subprocess.run(
        ["git", *args], check=True, capture_output=True, text=True
    ).stdout


def _list_base(base_ref: str, directory: str) -> list[str]:
    output = _git("ls-tree", "--name-only", base_ref, f"{directory.rstrip('/')}/")
    return [Path(line).name for line in output.splitlines() if line]


def _diff_against_base(base_ref: str, directory: str) -> tuple[list[str], list[str]]:
    """Devuelve (agregados, modificados o eliminados) desde el ancestro común."""
    output = _git(
        "diff", "--name-status", "--no-renames", f"{base_ref}...HEAD", "--", directory
    )
    added: list[str] = []
    changed: list[str] = []
    for line in output.splitlines():
        status, _, path = line.partition("\t")
        name = Path(path).name
        if status == "A":
            added.append(name)
        elif status in ("M", "D"):
            changed.append(name)
    return added, changed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--dir", default=DEFAULT_MIGRATIONS_DIR, help="Carpeta de migraciones")
    parser.add_argument(
        "--base-ref",
        help="Rama base (p. ej. origin/main). Sin ella solo se revisan versiones duplicadas.",
    )
    args = parser.parse_args(argv)

    directory = Path(args.dir)
    current = sorted(p.name for p in directory.glob("*.sql"))

    base: list[str] | None = None
    added: list[str] = []
    changed: list[str] = []
    if args.base_ref:
        try:
            base = _list_base(args.base_ref, args.dir)
            added, changed = _diff_against_base(args.base_ref, args.dir)
        except subprocess.CalledProcessError as error:
            print(f"No se pudo comparar con {args.base_ref}: {error.stderr.strip()}", file=sys.stderr)
            return 2

    violations = check_migrations(current, base, added, changed)
    for violation in violations:
        print(violation, file=sys.stderr)
    if violations:
        print(f"{len(violations)} problema(s) en las migraciones.", file=sys.stderr)
        return 1
    print(f"Migraciones OK ({len(current)} archivos, {len(added)} nuevos).")
    return 0


if __name__ == "__main__":
    sys.exit(main())
