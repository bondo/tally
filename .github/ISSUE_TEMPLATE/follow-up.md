---
name: Follow-up (deferred review finding)
about: A review finding deferred by the decider (docs/FOLLOW-UPS.md); filed by the orchestrator or the implementer, not by hand
title: "[follow-up] <finding title>"
labels: follow-up
---

**Finding:** R9-03 (<severity>, area: <general|security-rules|sync-merge|release|process>)
**Where:** `path/File.kt:42`
**Source:** PR #<n>, review round <R>, batch <id>
**Problem:** <the reviewer's title and failing scenario, copied from the findings comment>
**Why deferred:** <which part of docs/FOLLOW-UPS.md section 2 applies; the reviewer's recommend_reason>
**Suggested fix:** <one paragraph; files and the shape of the change>
**Burn down in:** <Mx> (the milestone's `Mx-FU` task must close this or re-defer it)
**Owner OK:** <"not required", or "owner decision 7325527346" for a major or a protected area>
**Decided by:** <orchestrator or implementer session id>
