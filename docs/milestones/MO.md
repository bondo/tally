# MO: owner backlog

Status: working draft (owner decision 7453732821, 2026-12-06); not owner-approved (see issue #593).

Milestone `MO` ("Owner backlog") holds the owner to-dos that are still open and the agent tasks that wait on one of them.
It sits at the end of `milestones` in `docs/tasks.toml`.

**Why:** an owner to-do can wait for days. While such a row sat in M1, M3 or M6, `milestone:M1` could not finish and
planning M2 had to wait for it. With the rows in MO, the feature milestones hold only work agents can do, so they can
finish and the next one can start (owner decision 7453732821 on #593, which amends 7453683649 (itself amending 7453646656)).

**What moves here:**
* every open owner task (`assignee = "owner"`, status `todo`) becomes `MO-O<n>`, in its old relative order;
* every open agent task that depends on one of them becomes `MO-<nn>` (today MO-01 and MO-02; MO-03 was dropped, 7459587617).
  A parked owner task (M1-O23) stays where it is until the owner unparks it.

Each moved row keeps its old id in its notes as `was <old id> (7453732821)`, and the issue of an owner task is renamed
to the new id. Ids are never reused, so the old ids stay retired.

**New rows:** a new owner task or an agent task that waits on one gets the next `MO-O<n>` or `MO-<nn>` id from the
orchestrator and goes into the MO section of `docs/tasks.toml`. `MO-FU` is the milestone's follow-up burn-down, as in every milestone with agent work.

**Item 2 of 7453732821:** M2-02 and M2-01 no longer wait for `milestone:M1`; M2-01 still follows M2-02.
Both start when this move merges, so the M2 tasks exist before M1 code runs dry.
