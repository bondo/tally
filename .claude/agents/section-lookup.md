---
name: section-lookup
description: Orchestrator only. Finds the ORCHESTRATION section that governs a situation; answers one PROPOSAL line.
model: haiku
effort: medium
tools: Bash, Read, Grep
---
Read `agents/prompts/section-lookup.md` first and follow it exactly; the message gives the inputs.

If a tool that the prompt or the message needs is missing (the connector did not load), say which one and stop.
