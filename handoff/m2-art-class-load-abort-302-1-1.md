# Handoff: M2-302.1.1 (branch m2/art-class-load-abort-302-1-1)

Delete this file in the PR's final commit (squash merge keeps it off `main`).

## Goal
Find why ART aborts while it loads a class of the gRPC connection after a restart (`docs/tasks.toml`, row M2-302.1.1).

## Done
- Saved the evidence of run 52648981783, artifact repeat-failure-4-1 (expires 2027-01-13), below.

## Next (in order)
1. Find the cause: the release build's DEX (`okio.Sink` and its interfaces), ART's check, what ran just before the restart.

## Saved evidence
Head of the run: 8f26153fa849544e1364f92bb56c8f65a5dc4949 (`processdeath`, benchmark build, API 34 x86_64, ART BuildId
b6dc79e02101ea00827a35a55ab6597a), emulator 4, repeat 7.

```
00:58:55.174  9030  first process of the repeat starts
00:59:00.546  9030  D ProfileInstaller: Installing profile for dk.bjarkebjarke.tally
00:59:01.431  9150  the restarted process starts (same code path /data/app/~~Wh98ygrKbv7M9FvtO31hfg==/...)
00:59:01.593  9150  9202 F class_linker.cc:5729] Check failed: super_iface != nullptr okio.Sink iface #1
00:59:01.671  9150  9202 F libc: Fatal signal 6 (SIGABRT), tid 9202 (grpc-default-ex)
```

Aborting thread `grpc-default-executor-2` (Runnable, code run by nterp from `oat/x86_64/base.vdex`, no compiled code):
`ClassLinker::InitializeDefaultInterfaceRecursive+431` < `InitializeClass` < `EnsureInitialized` < `NterpAllocateObject` <
`OkHttpClientTransport.start:33` < `ForwardingConnectionClientTransport.start:5` (twice) <
`InternalSubchannel.startNewTransport:257` < `InternalSubchannel$2.run:102` < `SynchronizationContext.drain:24` <
`SynchronizationContext.execute:4` < `com.google.firebase.auth.zzv.run:825` < `ThreadPoolExecutor`.
r8-map-id 46e707891105e3fbe68630a5a0e5525d1dbd2257d3974006d293db0ff27f20a6.

The test then failed with `did not come back to its task`; the second test of the repeat passed.

## Commands to resume
```
git fetch origin m2/art-class-load-abort-302-1-1 && git checkout m2/art-class-load-abort-302-1-1
scripts/install-hooks.sh
scripts/verify.sh
```

## Waiting on the owner
- none
