"""Reads YAML for the check scripts and their tests (M2-194): yaml.safe_load's result, mostly through libyaml.

PyYAML has two parsers. libyaml's (CSafeLoader) is many times faster, but it is not the same parser: it takes some texts the Python one refuses
and reads a few others as a different value. So the Python parser still reads
  * a text with a tab, a byte order mark or a block scalar header with a comment glued to it,
  * a document with `?` in a plain scalar inside [] or {}, a bare `!` tag, or nesting past MAX_DEPTH (it gives up first),
  * whatever libyaml raises on (the error is then the Python parser's too),
  * everything, when PyYAML was built without libyaml.
The result and the errors are therefore yaml.safe_load's; scripts/test_yaml_load.py compares the two.
"""

import re
from typing import Any

import yaml

C_LOADER: type[Any] | None = getattr(yaml, "CSafeLoader", None)
MAX_DEPTH = 100
_NULL = "tag:yaml.org,2002:null"
_PYTHON_ONLY = re.compile("\t|\ufeff|[|>][-+0-9]*#")


class _Differs(Exception):
    pass


def _check(root: Any) -> None:
    """Raises _Differs for a composed document the two parsers can read differently."""
    todo, seen = [(root, False, 0)], set()
    while todo:
        node, in_flow, depth = todo.pop()
        if depth > MAX_DEPTH:
            raise _Differs
        if isinstance(node, yaml.ScalarNode):
            # plain (no quotes): a `?` inside [] or {} is refused by the Python parser; an empty one that is not null had a bare `!`
            if not node.style and ((in_flow and "?" in node.value) or (not node.value and node.tag != _NULL)):
                raise _Differs
            continue
        if id(node) in seen:  # an alias, possibly of a node that contains it
            continue
        seen.add(id(node))
        for item in node.value:  # what is written inside [] or {} is flow itself, so only the parent's style counts
            todo += [(child, bool(node.flow_style), depth + 1) for child in (item if isinstance(item, tuple) else (item,))]


def safe_load(text: str) -> Any:
    """What yaml.safe_load(text) returns or raises."""
    if C_LOADER is not None and not _PYTHON_ONLY.search(text):
        try:
            loader = C_LOADER(text)  # raises on a lone surrogate
            try:
                node = loader.get_single_node()
                if node is None:
                    return None
                _check(node)
                return loader.construct_document(node)
            finally:
                loader.dispose()
        except (_Differs, yaml.YAMLError, UnicodeError):
            pass  # the Python parser decides
    return yaml.load(text, Loader=yaml.SafeLoader)
