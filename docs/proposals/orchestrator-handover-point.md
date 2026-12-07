# Orchestrator cost per hour against the handover point (M1-209)

Analysis only, for the owner (decision 7464932794 on #663). No rule or `agents/roles.yaml` change is made here.

## Data and method

Nine orchestrators of 2026-12-06 and 07 on a 1M window (#108 to #112, #114 to #117). Cost is the session's `metrics:session` row
(state issues #640, #657, #663). Hours run from the session's own `handover-ack` to its own `handover-released` comment (the release to its successor),
so they are wall-clock including idle waits. Context % is the figure in the session's own handover comment.
Left out: #107 and #113 (400k window, 61 % and 92 %), #118 (no row yet), earlier sessions (no times or percentages).

| Session | Minutes | Cost USD | Context at handover | USD per hour | USD per context % |
|---|---|---|---|---|---|
| #108 | 94 | 15.25 | 33 % | 9.7 | 0.46 |
| #109 | 79 | 13.73 | 31 % | 10.4 | 0.44 |
| #110 | 69 | 12.96 | 29.4 % | 11.3 | 0.44 |
| #111 | 53 | 12.26 | 27.6 % | 13.9 | 0.44 |
| #112 | 55 | 13.77 | 30.5 % | 15.0 | 0.45 |
| #114 | 32 | 8.29 | 24 % | 15.5 | 0.35 |
| #115 | 97 | 9.55 | 28 % | 5.9 | 0.34 |
| #116 | 51 | 8.41 | 29 % | 9.9 | 0.29 |
| #117 | 620 | 22.86 | 47 % | 2.2 | 0.49 |

## Findings

1. **Cost per hour does not measure the handover point.** The eight sessions at 24 to 33 % average about $10.7 per hour
   (total cost over total hours) and $11.8 per session. #117, at 47 %, cost $2.2 per hour. That is low because it spent most of
   its 10 hours waiting (overnight), not because the later handover is cheaper. Hours measure how busy the orchestrator was.
2. **Cost follows context reached.** Per context % the eight 24 to 33 % sessions cost $0.29 to $0.46, #117 $0.49. Cache reads
   dominate (23 to 81 M tokens per session), and each turn re-reads the whole context, so a turn costs more the fuller the context is.
3. **The marginal cost rises.** Going from the 29 % mean to #117's 47 % added $11.1 for 18 points ($0.62 per context point, with #117's idle overnight check-ins included), against $0.41
   per point for the first 29. Each context point past 30 % costs about 50 % more than before it.
4. **The price of a handover is small.** The cheapest sessions (#114, #116, about 24 to 29 %) cost $8.3 to $8.4 in all, including
   reading the state and writing the handover. A handover buys back context at a lower price per turn.
5. **Not measurable here:** work done per % (the rows hold no throughput), and the quality loss in a long context. #113 ran to 92 %
   because of a misread window (400k, not 1M), and cost $0.15 per point at 380k only because the window was smaller.

## Proposal (for the owner to decide)

- The rows favour a handover point of about **30 %** of a 1M window: #117's marginal cost past 30 % is about 50 % higher, and the rows show
  no measurable fresh-start overhead (a fit of cost against context % has a negative intercept, about -11.5 for the eight sessions and -7.0 with #117),
  so nothing in the data argues for a point above 30 %. A band of 35 to 40 % would be a judgment call, not a finding. With one 47 % data point and
  eight at 24 to 33 %, the curve between 33 and 47 % is not observed.
- If the owner wants to keep 50 %, the cost is a higher per-turn price; the gain is fewer handovers. The rows cannot show which wins.
- To settle it, record in each handover row: `context_pct_at_handover` and the number of check-in turns, then rerun this analysis over about
  10 sessions at 40 %. A follow-up task would add those fields (tooling, process files).

Changing the 50 % of decision 7465274043 needs the owner's decision and a tooling PR (`agents/prompts/orchestrator-card.md` step 15,
`docs/ORCHESTRATION.md` §5, §8.1).
