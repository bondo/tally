"""The off switch of the Play internal workflow (M6-05, owner decision 7436548042): whether to build the AAB and whether to upload it.

Run by the workflow's first step (M6-03) with no arguments. Input is presence only, never a value: for each name N below, the step's
env: sets HAS_N to `${{ secrets.N != '' }}` or `${{ vars.N != '' }}`, which GitHub renders as the text true or false; PLAY_EVENT is
`push` for a tested commit of main and `workflow_dispatch` for a manual run (M2-208). Output: `build=` and `upload=true|false` in $GITHUB_OUTPUT, one line
appended to $GITHUB_STEP_SUMMARY and, when a name is missing, a ::notice:: naming each missing name with its owner to-do. A gate that
is off exits 0, so the run ends green until the owner's setup exists. Bad input (a HAS_ variable missing or not exactly true or
false, another event, no runner files, a runner file that cannot be opened) exits 1 with an ::error:: that names the variable but never
echoes what it held, and writes no decision. Python standard library only.
"""

import os
import sys
from collections.abc import Mapping
from contextlib import ExitStack
from dataclasses import dataclass
from typing import TextIO


@dataclass(frozen=True)
class Group:
    names: tuple[str, ...]
    kind: str  # "secret" or "variable", as the owner adds it
    todo: str  # the owner to-do that sets it up
    upload: bool  # needed for the upload; otherwise for the build


GROUPS = (
    Group(("PLAY_UPLOAD_KEYSTORE_B64", "PLAY_UPLOAD_KEYSTORE_PASSWORD"), "secret", "MO-O10", upload=False),
    Group(("GOOGLE_SERVICES_JSON",), "secret", "M1-O1", upload=False),
    Group(("WIF_PROVIDER", "PLAY_WIF_SERVICE_ACCOUNT"), "variable", "MO-O12", upload=True),
)
NAMES = tuple(name for group in GROUPS for name in group.names)
ENV_NAMES = tuple(f"HAS_{name}" for name in NAMES)
PUSH, DISPATCH = "push", "workflow_dispatch"
EVENTS = (PUSH, DISPATCH)
TITLE = "Play internal track setup incomplete"  # the build may be on with only the upload off


class GateError(Exception):
    """Bad input. The text names the variable and never holds a value."""


@dataclass(frozen=True)
class Decision:
    build: bool
    upload: bool
    message: str  # the job-summary line, and the notice text
    notice: bool  # a name is missing


def _missing_text(group: Group, present: Mapping[str, bool]) -> str:
    missing = [name for name in group.names if not present[name]]
    have = [name for name in group.names if present[name]]
    kind = group.kind if len(missing) == 1 else f"{group.kind}s"
    names = " and ".join(missing)
    if have:  # one name of a pair without the other: a typo or an unfinished setup, said as such
        return f"{kind} {names} (half-set pair: {' and '.join(have)} is set without it; owner to-do {group.todo})"
    return f"{kind} {names} (owner to-do {group.todo})"


def decide(present: Mapping[str, bool], event: str) -> Decision:
    if event not in EVENTS:
        raise GateError("PLAY_EVENT is not push or workflow_dispatch")
    if set(present) != set(NAMES):
        raise GateError("the presence mapping does not hold exactly the gate's names")
    build = all(present[name] for group in GROUPS if not group.upload for name in group.names)
    upload_ready = all(present[name] for group in GROUPS if group.upload for name in group.names)
    upload = build and event == PUSH and upload_ready
    if not build:  # first: a manual run that builds nothing keeps no AAB either (R1-01)
        why = f"{event}; nothing is built"
    elif event == DISPATCH:
        why = f"{event}; a manual run uploads nothing and keeps the AAB as an artifact"
    else:
        why = event
    message = f"Play internal track: build {'on' if build else 'off'}, upload {'on' if upload else 'off'} ({why})."
    missing = [_missing_text(group, present) for group in GROUPS if not all(present[name] for name in group.names)]
    if missing:
        message += f" Missing: {'; '.join(missing)}."
    return Decision(build, upload, message, bool(missing))


def read_presence(env: Mapping[str, str]) -> dict[str, bool]:
    present = {}
    for group in GROUPS:
        context = "secrets" if group.kind == "secret" else "vars"
        for name in group.names:
            var = f"HAS_{name}"
            value = env.get(var)
            if value is None:
                raise GateError(f"{var} is not set: the gate step's env: must give it as ${{{{ {context}.{name} != '' }}}}")
            if value not in ("true", "false"):
                raise GateError(f"{var} is not exactly true or false: give presence only, never a value")
            present[name] = value == "true"
    return present


def run(env: Mapping[str, str], out: TextIO) -> int:
    try:
        output, summary = env.get("GITHUB_OUTPUT"), env.get("GITHUB_STEP_SUMMARY")
        if not output:
            raise GateError("GITHUB_OUTPUT is not set: run this as a workflow step")
        if not summary:
            raise GateError("GITHUB_STEP_SUMMARY is not set: run this as a workflow step")
        d = decide(read_presence(env), env.get("PLAY_EVENT", ""))
    except GateError as e:
        print(f"::error title=Play gate::{e}", file=out)
        return 1
    # Both files open before either is written. Issue 611: one that cannot be opened (a directory, no permission), written or closed
    # (a full disk) is the ::error:: line, like every other bad input, never a traceback; the path and the system's text are not echoed.
    try:
        with ExitStack() as files:
            opened: dict[str, TextIO] = {}
            for var, path in (("GITHUB_OUTPUT", output), ("GITHUB_STEP_SUMMARY", summary)):
                try:
                    opened[var] = files.enter_context(open(path, "a", encoding="utf-8"))
                except OSError:
                    print(f"::error title=Play gate::{var} cannot be opened for writing", file=out)
                    return 1
            opened["GITHUB_OUTPUT"].write(f"build={str(d.build).lower()}\nupload={str(d.upload).lower()}\n")
            opened["GITHUB_STEP_SUMMARY"].write(d.message + "\n")
    except OSError:
        print("::error title=Play gate::GITHUB_OUTPUT or GITHUB_STEP_SUMMARY cannot be written", file=out)
        return 1
    if d.notice:
        print(f"::notice title={TITLE}::{d.message}", file=out)
    return 0


def main(argv: list[str]) -> int:
    if argv:
        print("usage: python3 -I scripts/play_gate.py   (no arguments; input is the HAS_* and GITHUB_* environment)", file=sys.stderr)
        return 2
    return run(os.environ, sys.stdout)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
