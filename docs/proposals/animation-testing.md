# Testing animations and transitions (M2-94)

Owner decision 7744157087 on #910, after bugs #956 (rows re-order while a list's open transition runs: the open list's
own items, and the Lists screen behind it) and #958 (the Add item sheet rises in two steps around the keyboard). Neither bug failed a test: the screens were tested
settled, and no test looked at the frames in between. This note says where motion logic lives and how each part is tested. The
PR-sized rows are M2-94.1 to M2-94.6 in `docs/tasks.toml`. M2-92 and M2-93 ship their fixes first and do not wait for these rows;
the rows move their logic onto the helper and the state machine afterwards.

## 1. Decisions in pure state machines

A motion decision is any rule of the form "may this change show now?". Examples: when a new list order may be applied (#956),
when the sheet may move and to where (#958), when a one-time message counts as shown. Each one lives in a pure, sans-IO state
machine:

- events in, state out: `fun next(state: S, event: E): S` (or a small class with `on(event)` and a read-only `state`);
- no clock, no coroutine, no `Flow`, no Compose and no Android type inside. Time reaches it only as an event
  ("transition started", "transition settled", "keyboard target known"), never as a call to a clock;
- whole numbers only (pixels as `Int`, frames as counts), as in `core/domain`;
- in `core/domain`, package `dk.bjarkebjarke.tally.domain.motion`, so Kotest, property tests and PIT mutation testing apply
  without new setup (planner decision: cheap to move to its own module later if the package grows).

Tests are plain unit tests on event sequences, plus property tests over generated sequences where a rule holds for every
sequence. For the order hold of #956 (M2-94.2), the properties are:

1. while a transition runs, the order of keys already shown never changes;
2. the shown rows always have exactly the keys of the latest data (no stale row, no missing row; a new key goes last
   until the hold ends);
3. after "settled", the shown order equals the latest order that arrived;
4. with no transition running, the latest order shows at once.

The composable only translates: it turns Compose and platform signals into events and renders the state. That keeps the
untested part thin, and the thin part is what section 2 covers.

## 2. Platform timing: frame-stepped Compose tests, then the emulator

**Frame-stepped Compose tests (Robolectric, `app/src/test`).** With `compose.mainClock.autoAdvance = false`, a test advances
the test clock one frame at a time (`advanceTimeByFrame()`, or `advanceTimeBy(ms)` for a jump) and asserts on every frame,
not only after `waitForIdle()`. Navigation 3's `NavDisplay` transitions, `AnimatedVisibility`, the sheet's spring and the
frame on which focus is requested all run on that clock, so a test sees exactly what each frame composes.
`HomeNavigationTest.aDoubleTapOnBackLeavesTheHomeOnTheStack` and `StartListDeletesTest.theResumeWaitsForTheFrameAfterTheHome`
already do this by hand. M2-94.1 makes it one shared helper in `app/src/test`, for example:

- `stepFrames(until, max)` samples a value on every frame until a condition holds, and fails with the frame count if
  `max` frames pass first;
- assertions over the samples: never changes, changes at most once, monotone, settles within N frames;
- self-tests with negative cases: a known `tween` settles in the expected number of frames; a value that jumps, a list
  reordered mid-transition and a value that never settles each fail with a readable message.

**Emulator tests with frame captures (`app/src/androidTest`, the `ui` job).** Only for what Robolectric does not have: the
real soft keyboard and its insets animation, the real window and dialog windows, the real vsync. Rules for these tests:

- sample geometry per real frame (a `Choreographer` frame callback reading the IME inset and the target's bounds), not
  pixel screenshots: numbers give a clear failure and no golden to maintain;
- run on the real clock, not the Compose test clock: the keyboard animates in real time, so a virtual Compose clock
  beside it would compare two different timelines. A Compose test rule installs its test clock for every composition in
  the process, on the emulator too, and `autoAdvance = true` does not make it real time. So the test launches
  `MainActivity` with `ActivityScenario` and no Compose test rule, and taps and types through Espresso or UiAutomator.
  If an implementer finds a supported way to keep the rule with a real clock, the PR names it and shows the sheet's
  samples moving between frames while the test thread does not idle-wait;
- turn animations on in the test's own setup and restore them after (the emulator runner disables animations by default,
  and `.github/` is a process file);
- check the precondition and fail if it is missing (the soft keyboard really shows: IME inset above 0 at the end), never
  skip;
- any tolerance (pixels or frames) is written in the test with its reason and is never raised to make a run pass.

Screenshot goldens stay for settled frames. A golden of a mid-animation frame is brittle and tells less than per-frame
assertions, so none is added for motion.

## 3. What each kind of test catches

| Kind | Catches | Cannot catch |
| --- | --- | --- |
| State machine unit and property tests | the rule: applying an order mid-transition, losing the last update, a stale or missing row, the sheet target moving twice | whether the screen sends the events at the right moments; anything about real timing |
| Frame-stepped Compose test (Robolectric) | what each frame composes during Compose-driven motion: a re-sort on any frame of the `NavDisplay` transition, focus requested before or after the sheet's own animation, the wiring of the events | the real keyboard (Robolectric shows none and sends no IME insets animation), real vsync and jank, system-driven animations |
| Emulator frame captures | the real keyboard and its insets per frame, the sheet window's real position, the order of the two animations as a user sees it | how smooth it feels; other keyboards and devices; timing on a slow CI emulator drops frames, so assertions are on order and position, never on frame counts |

**#956, rows re-order while the open transition runs.** M2-92 (#959) found two causes. Opening a list saves its
last-opened time, so the Lists screen behind the transition re-sorts; and the open list first shows the cache snapshot,
then the server's, in another order. It holds both with one class, `HeldWhileRunning`, which freezes the whole state while
the transition runs. The state machine test catches the rule (order held between "transition started" and "transition
settled"). The frame-stepped tests catch the bug itself: tap a list with a fake last-opened store that emits at once (or a
fake list store that emits the cache order, then the server order), step every frame of the transition and assert the
row order never changes, then assert the new order after it settles. Both fail on main before M2-92. No emulator test is
needed: everything involved runs on the Compose clock. Moving onto `OrderHold` changes one thing against M2-92 (planner
decision, cheap to reverse): only the order is held, so a renamed row or a new count shows at once, an added row shows
last and a removed row leaves at once, where M2-92 freezes all of it.

**#958, the Add item sheet rises in two steps.** The decision part is small (which inset the sheet follows, the keyboard's
target or its current height; when focus is requested relative to the sheet's show). A frame-stepped test can check the
focus frame and, if Robolectric delivers insets dispatched by hand to the sheet's window, the sheet's position for a stepped
fake IME inset. It cannot show the real keyboard, and the bug is the real keyboard's timing against the sheet's spring. So
the test that would have caught #958 is the emulator one (M2-94.5): from the tap until settled, the sheet's top only moves
up, and on no frame is the sheet's content below the keyboard's top.

## 4. What stays manual

- How it feels: smoothness, easing and duration taste, and visible jank. The owner checks a motion fix on a device before
  its bug closes.
- Other keyboards (Gboard, Samsung, SwiftKey) and real devices, foldables and tablets.
- The system's predictive back gesture and its preview animation.
- Animation settings on a device (Remove animations, animator scale) and TalkBack moving through a transition.

## 5. Rows (`docs/tasks.toml`)

| Row | PR | Depends on |
| --- | --- | --- |
| M2-94.1 | shared frame-stepped test helper with self-tests, and a `docs/TESTING.md` paragraph | none |
| M2-94.2 | `OrderHold` state machine in `core/domain` with property tests | none |
| M2-94.3 | the Lists screen holds its order through `OrderHold`, its #956 test on the helper (follow-up of M2-92) | M2-94.1, M2-94.2, M2-92 merged |
| M2-94.6 | the open list holds its order through `OrderHold`, its #956 test on the helper; `HeldWhileRunning` is deleted (follow-up of M2-92) | M2-94.3 |
| M2-94.4 | the Add item sheet's frame-stepped test on the helper; a `SheetLift` state machine only if M2-93's fix holds a decision (follow-up of M2-93) | M2-94.1, M2-93 merged |
| M2-94.5 | emulator frame-capture test of the sheet and the keyboard (#958) | M2-94.4 |

M2-92 and M2-93 add their own rows in their PRs, so on 2026-12-15 their ids are not in `docs/tasks.toml` and `depends_on`
cannot name them yet: the notes say "after M2-92 (or M2-93) merges", and the orchestrator adds the id to `depends_on` when
that row lands. Later motion work (for example the "shown once" notices) uses the same pattern when it is next touched; no
row is planned for it now.
