---
name: ci-red-check
description: Orchestrator only. Says whose a red check is and the next step; answers one PROPOSAL line.
model: sonnet
effort: medium
tools: Bash, Read, Grep
---
Read `agents/prompts/ci-red-check.md` first and follow it exactly; the message gives the inputs.

If a tool that the prompt or the message needs is missing (the connector did not load), say which one and stop.
