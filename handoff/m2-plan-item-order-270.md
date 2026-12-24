# Handoff: M2-270, plan for "My order" (branch m2/plan-item-order-270)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Fix round 1 of the plan review of #1487 (docs and rows only). The review is comment 8040480056 there. The plan: `docs/milestones/M2.md` section 9, and the rows M2-270 to M2-270.13 and M2-O5 in `docs/tasks.toml`.

## Done
- Plan, rows and PR at 1947de3a; `scripts/verify.sh --fast` passed there. None of the findings is fixed in the plan or the rows yet.
- PR body: "For the owner" no longer asks whose order it is, and says that the recommendation on where to move would change the owner's answer 2. The round 1 row is in the review table.

## Next (in order)
1. Read "Decisions made" below, the review comment, and `docs/milestones/M3.md` with the rows M3-24.x on `origin/m3/plan-change-log-24` (#1486). Merge `origin/main` in.
2. Fix the findings below, the nit too. `scripts/verify.sh --fast`, then plain `git push`.
3. Bring the PR body in line, delete this file, post a WORKER-RESULT on #1487 and stop.

## Decisions made
- Orchestrator #217 (session_013srDQgj1D78r3w4kxHGDxW, message of 2026-12-24T17:08Z): fix every finding above nit except R1-01, and the nit if small. R1-01 waits for the owner, who has been asked and had not answered then. "Does Undo take back a move" stays open, as recommended.
  For R1-02, write in this plan what the change log (#1486) must do with a move entry; the plan that merges later adds the other half. M2-O5 is reserved.
- Whose order it is: the list's, settled by answers 1 and 2 of 8038637539. K7, 9.7 item 1, the note in M2-270.1 and the "each person's own order choice" branch in M2-270.2 still treat it as open: change them.

## Open findings
All open. The proposals are the first planner's and nobody has reviewed them.
- R1-01 major, waits for the owner. If moving in today's order stays (their answer 2): the four moves sit in a menu of the row, with no handle there. A list never started: the start batch, then the move. A list started before: proposal, switch to the existing My order and put the item directly below the row that was above it.
  The other way, a new `start` over the old one, throws away an order someone made by hand and needs another rule. The phone then reads the order document on that tap; offline without it, a message says it needs a connection. Touches 9.1, K7, K8, K13, 9.5, 9.7, ITEM-08.1 and .3 to .5, M2-270.1, .5, .6 and .9.
- R1-02 major. Proposal for K16, K17, M2-270.12 and .13: `before` and `after` are always there, with `place` as their only key, and without that key when there is no place; the entry carries `name`; one named mark says it is a move. The first build of the log skips marked entries and does not count them for a page (H17, H20, M3-24.3 and .4 of #1486).
  #1486's planner took this over into its M3.md H12, H17 and H20 (message of 2026-12-24T17:21Z; check it on that branch) and named the mark `move: true`: use that name. Its log reads marked entries but leaves them out of the 20 shown, with at most five reads per log per tap (M3-24.2, M3-24.4.1).
  Its M3-08 refuses `move` and `place` as unknown keys until M2-270.12 allows them, so that row must say so. What is left for this plan is K16, K17, M2-270.12 and .13.
  H4's lookup leaves move entries out, with the review's scenario (d) as a named test in M2-270.13. Say what an app with M3-17 and without .13 does with such an entry.
- R1-03 minor: M2-270.4 also depends on M2-270.1 (the row, the table of 9.8, and the sentence that it waits for nothing).
- R1-04 minor. Proposal: M2-270.11 to .13 with ITEM-08.15 and .16 go to M3 from the start, if the orchestrator hands out M3 ids (an id's prefix is its milestone); else 9.8 says that parking also moves the tags of the untraced ITEM-08 lines, and to which milestone.
- R1-05 minor: in 9.5, "the worst case M3 already warns of" is wrong, as M3's 50,000 does not have the order listener. Give the sum of the three plans and what keeps it under the limit (M3-24.6 before M2-270.8, if it can come loose from M3-16), and add the order listener to what M3-22 checks.
- R1-06 minor: `start` holds every item of the list in today's order whatever filter is on, and needs a whole copy (as many items as `itemCount`), else a message says it needs a connection. 9.2, K8, and both cases in M2-270.6.
- R1-07 minor: M2-270.11 depends on .9, not .10, and comes before dragging; the first useful build is then the one after .11.
- R1-08 minor: split M2-270.6 into the builders, shapes and fixture that nothing calls yet, then choosing and moving with the emulator tests.
- R1-09 nit: one sentence on M4's packing lists and trips; drop the waits for #1459 (merged) and the ITEM-08 collision note in M2-270.1 (their story is LIST-08). M4 also numbers its decisions K.

## Commands to resume
```
git fetch origin m2/plan-item-order-270 && git checkout m2/plan-item-order-270
scripts/install-hooks.sh
python3 scripts/tasks.py validate && python3 scripts/trace_check.py check
scripts/verify.sh --fast
```

## Facts that save time
- With a cold Gradle cache `verify.sh --fast` took about 20 minutes, and the pre-push hook 5 to 10. Run them in the background with nothing heavy beside them.
- The guard refuses inline shell code that writes a file and names a protected script: use the Write tool for such text.
- The rules draft and the simulation behind 9.2 and K4 were never committed; both are below, so a reviewer can run them. The emulator jar downloads here, and `npm ci` works in a copy of `firebase/`; the copy needs `docs/PLAN.md` beside that folder.
- Seen on the emulator: as a place, "a,b", 5, true, null and NaN pass the draft's check; 1.5, a map, a list and a time are refused.

Rules draft, the added parts. The first function goes with the other paths, the update shape is the last one of `updatesList`, and the match goes inside `match /lists/{lid}`:
```
function handDoc(lid) {
  return /databases/$(database)/documents/lists/$(lid)/order/hand;
}
function validHand(o) {
  return o.keys().hasOnly(['start', 'startedAt', 'placed']) && o.keys().hasAll(['start', 'startedAt', 'placed'])
    && o.start is string && o.start.size() <= 40000 && o.start.matches('([A-Za-z0-9]{20})*')
    && o.placed is map && o.placed.size() <= 4000
    && (o.placed.size() == 0
      || (o.placed.keys().join(',').size() == o.placed.size() * 21 - 1
        && o.placed.keys().join(',').matches('[A-Za-z0-9]{20}(,[A-Za-z0-9]{20})*')
        && o.placed.values().join(',').matches('[0-9A-Za-z]{0,49}[1-9A-Za-z](,[0-9A-Za-z]{0,49}[1-9A-Za-z])*')));
}
function ordersList(list) {
  return !deleting(list) && followsList(list);
}

|| (changed.hasOnly(['sort', 'updatedAt']) && after.get('sort', null) in ['HAND', 'KIND']
  && !deleting(before) && followsList(before)
  && ('sort' in before || existsAfter(handDoc(lid))))

match /order/hand {
  allow get: if signedIn() && followsList(get(listDoc(lid)).data);
  allow create: if signedIn() && validHand(request.resource.data)
    && request.resource.data.startedAt == request.time && ordersList(get(listDoc(lid)).data);
  allow update: if signedIn() && validHand(request.resource.data)
    && request.resource.data.diff(resource.data).affectedKeys().hasOnly(['placed'])
    && ordersList(get(listDoc(lid)).data);
  allow delete: if signedIn() && deleting(get(listDoc(lid)).data) && followsList(get(listDoc(lid)).data);
}
```

The places. The simulation called `move` on 2,000 items whose first places are `G`, three digits, `V`, with a cap of 50 and the check that the places stay in order:
```python
D = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
V = {c: i for i, c in enumerate(D)}
STEP = 7

def num(s, L):  # s as a whole number of L digits
    n = 0
    for i in range(L):
        n = n * 62 + (V[s[i]] if i < len(s) else 0)
    return n

def txt(n, L):
    o = []
    for _ in range(L):
        n, r = divmod(n, 62)
        o.append(D[r])
    return "".join(reversed(o)).rstrip("0")

def spread(a, b, k, cap):  # k places strictly between a and b ('' = start, None = end), shortest length; None past the cap
    for L in range(1, cap + 1):
        lo = num(a, L)
        hi = num(b, L) if b is not None else 62 ** L
        top = hi if (b is not None and len(b) > L) else hi - 1
        c = top - lo
        if c >= k:
            return [txt(lo + (c + 1) * (i + 1) // (k + 1), L) for i in range(k)]
    return None

def place_for(a, b, k, cap, slack):
    if k == 1 and b is None and a:
        n = num(a, STEP) + 1
        if n < 62 ** STEP:
            return [txt(n, STEP)]
    if k == 1 and a == "" and b is not None:
        n = num(b, STEP) - 1
        if n > 0:
            return [txt(n, STEP)]
    return spread(a, b, k, cap if k == 1 else cap - slack)

def move(order, place, i, j, cap):  # the item at i goes to index j (after its removal); answers how many places it wrote
    x = order.pop(i)
    order.insert(j, x)
    lo = hi = j
    turn = 0
    while True:
        a = place[order[lo - 1]] if lo > 0 else ""
        b = place[order[hi + 1]] if hi + 1 < len(order) else None
        if b is None or a < b:
            s = place_for(a, b, hi - lo + 1, cap, 5)
            if s:
                break
        if (turn % 2 == 0 and hi + 1 < len(order)) or lo == 0:
            hi += 1
        else:
            lo -= 1
        turn += 1
    for t, p in zip(order[lo:hi + 1], s):
        place[t] = p
    return hi - lo + 1
```

## Waiting on the owner
- Asked by the orchestrator: R1-01, and whether Undo takes back a move. M2-O5 comes later, for the design.
