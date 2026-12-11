# Orchestrator handover point, re-run with the handover columns (M1-211)

Analysis only, for the owner (decisions 7485531888 item 2 on #663 and 7563137748 on #733). No rule, `DECISIONS.md` or
`agents/roles.yaml` change is made here. Follows `orchestrator-handover-point.md` (M1-209).

## Data and its limit

**This rests on 6 rows, not the ~10 planned** (start-now decision 7563137748). Six points cannot fit a curve with a
meaningful error band; read every number below as a direction, not a measurement. The 5 earlier orchestrator rows have no
handover columns and are context only. Rows are the orchestrator `# metrics:session` rows of #663, #720 and #733, 1M window.

| Session (ending) | Result | Cost USD | First check-in % | Handover % | Check-in turns | USD per handover % | Added % per check-in |
|---|---|---|---|---|---|---|---|
| ...jisbhZyxc | done | 7.19 | 38 | 55 | 2 | 0.13 | 8.5 |
| ...jsYVPFVZ | handed over | 19.33 | 22 | 38 | 4 | 0.51 | 4.0 |
| ...g9HRU9cZ | handover | 28.24 | 15 | 46 | 19 | 0.61 | 1.6 |
| ...jNFcEP3V | handover | 25.72 | 13 | 45 | 7 | 0.57 | 4.6 |
| ...jB2vuHAJ | done | 30.42 | 15 | 49 | 11 | 0.62 | 3.1 |
| ...ii1iuzxp | handover | 23.79 | 16 | 45 | 8 | 0.53 | 3.6 |

Added % per check-in is (handover - first check-in) / check-in turns. Pooled over all six rows it is 3.1 points (159 points over 51 turns);
excluding the 2-turn row it is 2.9 (142 over 49). The 2-turn row (`jisbhZyxc`) is a short session that ended at 55 % after one check-in
gap; its 8.5 is one gap, not a rate, and its $0.13 per % is a short, cheap session, not a cheap context point. It is kept in the table and left out of the means.

## Findings

1. **Cost per context %.** The five longer rows cost $0.51 to $0.62 per handover % (mean about $0.57; pooled $0.57 per point on
   $127.5 over 223 points). The M1-209 sessions at 24 to 33 % cost $0.29 to $0.49 (about $0.41 on average).
2. **The price per point is rising with context, as M1-209 suggested.** Mean cost went from about $11.8 at 29 % (M1-209) to
   about $25.5 at about 45 % (these rows): roughly $0.9 per added point between them. That compares two sets of sessions with different work, so it is
   an upper-bound-style indication, not a marginal cost; it points the same way as M1-209's $0.62 per point past 30 %, and higher.
3. **A check-in adds about 3 points** (range 1.6 to 4.6 over the five longer rows). Starting from a first check-in at 13 to 22 %, a handover at 30 %
   comes after about 3 to 6 check-ins, at 50 % after about 9 to 12. The first check-in itself is 13 to 22 % (the startup read), so about a third of a 50 % session
   is fixed overhead before any work.
4. **Handover % is clustered**: four of six handed over at 45 to 49 %, because 50 % was the rule. The data holds nothing between 30 and 38
   and only one row above 49. So it cannot say whether 30 % or 50 % is better; it can only show what 50 % costs.
5. **A fit of cost on handover %** (five longer rows) has slope about $1.0 per point and a negative intercept (about -$19), as in M1-209: no
   visible fresh-start overhead. With the 2-turn row in, the slope turns negative (-$0.6). That is how little 6 rows can hold.

## What this implies for the handover point (owner decides)

- The direction of M1-209 holds: cost per context point is higher at 45 % than at 24 to 33 %, and nothing here shows a fresh-start cost
  that would argue for a later handover. If cost per context % is the measure, a point near 30 to 35 % is cheaper per point.
- Cost per point is not the goal. The rows hold no work per point (tasks, PRs), and a 30 % rule means more handovers (each repays the startup read of 13 to 22 %).
  Whether that fixed overhead beats the higher per-turn price is not answerable from these columns.
- Keeping 50 % is defensible on these rows. Moving to 30 to 35 % is supported by direction only. Neither is supported by a measured optimum.
- To firm it up: wait for about 10 rows, and, to see a curve at all, hand over at a varied point (e.g. a few at 35 %, a few at 50 %) for a stretch. Add throughput
  (tasks done) to the row if the question is work per cost.
