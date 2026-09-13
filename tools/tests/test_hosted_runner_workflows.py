###############################################################################
# Copyright (C) 2026, Leo Galambos
# All rights reserved.
#
# Redistribution and use in source and binary forms, with or without
# modification, are permitted provided that the conditions in LICENSE are met.
###############################################################################

"""Policy tests for GitHub-hosted distribution workflows."""

from __future__ import annotations

from pathlib import Path


REPOSITORY = Path(__file__).resolve().parents[2]
WORKFLOWS = REPOSITORY / ".github" / "workflows"


def test_workflows_do_not_require_a_persistent_runner() -> None:
    sources = "\n".join(
        path.read_text(encoding="utf-8") for path in sorted(WORKFLOWS.glob("*.yml"))
    )

    assert "self-hosted" not in sources
    assert "trusted-release" not in sources
    assert "docker/setup-qemu-action" not in sources
    assert not (REPOSITORY / ".github" / "actionlint.yaml").exists()


def test_c_wheels_use_native_isolated_linux_jobs() -> None:
    source = (WORKFLOWS / "python-c-release.yml").read_text(encoding="utf-8")

    for artifact in (
        "manylinux-x86-64",
        "musllinux-x86-64",
        "manylinux-arm64",
        "musllinux-arm64",
    ):
        assert f"artifact: {artifact}" in source
    assert source.count("runner: ubuntu-24.04-arm") == 2
    assert "cp314-musllinux_aarch64" in source
