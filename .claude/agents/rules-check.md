---
name: rules-check
description: Orchestrator only. Checks a split proposal or a findings comment against the rules; answers one PROPOSAL line.
model: sonnet
effort: medium
tools: Bash, Read, Grep
---
Read `agents/prompts/rules-check.md` first and follow it exactly; the message gives the inputs.

If a tool that the prompt or the message needs is missing (the connector did not load), say which one and stop.
