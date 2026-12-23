"""Reads YAML for the check scripts and their tests (M2-194). Stub: the failing tests come first."""

from typing import Any

import yaml

C_LOADER: type[Any] | None = getattr(yaml, "CSafeLoader", None)


def safe_load(text: str) -> Any:
    raise NotImplementedError("M2-194")
