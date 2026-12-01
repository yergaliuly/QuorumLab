# M8 Deep Validation Implementation Plan

> **For agentic workers:** use superpowers:executing-plans inline, task by task. One agent/branch follows the user's workflow; no extra review agents or permission handoff. Persist progress in EXECUTION_LEDGER and the plan workspace.

**Goal:** Close T01–T18 with independent external checking, real fault evidence, measured benchmarks and honest coverage.

**Architecture:** A Go Porcupine executable consumes a versioned history independent from production KV. Existing Testcontainers grows a reusable directed-proxy cluster harness. Java quorum-bench drives the real HTTP API and records operations/metrics/manifests; adapter counters expose measured I/O/network costs.

**Tech Stack:** Java21/Gradle9.9.0/JUnit5, existing Jackson2.21.9/Testcontainers2.0.5, Go1.27.4/Porcupine1.3.1, Toxiproxy2.13.0 pinned image digest, JaCoCo0.8.16.

**Spec:** [M8 design](../specs/2026-12-01-deep-validation-design.md).

## Global Constraints

- Fixed three voters/quorum2; preserve persist-before-response/current-term commit/committed-only apply and session retry semantics.
- All published results measured; timeout/INCONCLUSIVE/unexecuted cells never PASS. No physical power-loss claim.
- Windows checkout/VS Code, fresh ext4 snapshots for filesystem checks, isolated Docker resources only, no computer use.
- One feat/m8-validation branch, local tests then authorized push/PR/merge; keep user learning notes current.
- Benchmark matrix1/8/32/64 ×128B/1KiB/64KiB ×0/50/95%GET ×none/leader-failure, explicit warmup/duration/budgets.

## Review Focus

- An unknown operation can take effect after the apparent timeout and before a later read; never truncate its logical interval (Task1).
- Session/global revision state prevents unsafe per-key checker partitioning (Task1).
- A proxy cut must affect the intended directed link; verify actual partition and absence of minority success (Task2).
- ENOSPC must come from a real bounded test filesystem and never touch unrelated containers/host disks (Task2).
- Retries or HTTP200 with RETRY body must not inflate successful throughput; a partial matrix needs an incomplete report (Task3).

## Task 1: External history format and Porcupine

Files: `quorum-checker/.../ExternalHistory.java`, `ExternalHistoryCodec.java`, matching tests; `validation/porcupine/{go.mod,go.sum,main.go,model.go,history.go,*_test.go,README.md}`; `scripts/test-porcupine.sh`; test fixtures under validation/porcupine/testdata. Add Jackson only to checker adapter, not core. Record whether added checker dependency changes M7 fingerprint and revalidate fixtures explicitly.

Interfaces: `ExternalHistory(schema,maxSessions,List<Operation>)`; each operation has id/call/optional return/command/result. JSON command uses stable fields and base64; no Java implementation class names. CLI `quorum-checker --history path --report newpath --html newpath --timeout-ms N`; output includes verdict/model/tool/dependencies/elapsed/counts. Unknown end extends beyond all observed events.

- [x] RED Java codec fixtures: roundtrip known/unknown, malformed/null/duplicate IDs/invalid intervals/value bounds. RED Go model: GET/PUT/DELETE/CAS/tombstone, cached CAS after overwrite, request conflict/out-of-order/session limit, stale read negative.
- [x] Implement external format and independent pure Go state model, no production Java execution. Nondeterministic unknown successor includes omission and legal application; revision candidates preserve observed constraints.
- [x] Test unknown committed-before-later-read, unknown no-effect, unknown after timeout before later-write, negative lost acknowledged PUT, counterfeit cached CAS, insufficient budget -> INCONCLUSIVE. Cross-check short histories against Java checker, including negative fixtures.
- [x] Install verified Go locally in WSL, pin go.mod/sum, build/check portable executable; save reports and HTML. Explicit missing executable must fail the required gate.
- [x] Run unit/external tests; update progress and docs with actual semantics/failures.

## Task 2: Real directed-network and ENOSPC cluster gates

Files: `quorum-integration/.../ProxiedCluster.java`, `NetworkFaultIntegrationTest.java`, `DiskFullIntegrationTest.java`, history recorder helpers; modify integration build/workflow only as needed. Testcontainers GenericContainer + existing HTTP JSON are sufficient; no production debug endpoint.

Interfaces: harness owns nodes/proxy/network, `endpoint`, `leader(excluded)`, `cut(from,to)`, `isolate`, `heal`, `latency`, `packetLoss`, `kill`, `restart`, bounded `commit`, `status`, artifact preservation and close. Every proxy maps one directed peer channel. Test resources must be uniquely named and closed through owned handles.

- [x] RED tests: acknowledged PUT/leader isolation, minority GET/PUT reject, majority advances, conflicting old suffix repaired, delayed/lossy channel reconnect, snapshot catch-up after lag, restart all preserves replies/dedup.
- [x] Pin actual Toxiproxy digest; implement harness and fault APIs using real TCP proxy control. Assert control response and observable effects, not only test titles.
- [x] Real ENOSPC: dedicated small tmpfs within a test container, fill only known test filesystem, assert actual no-space error, no success, FAILED diagnostic, healthy majority continues. Distinguish tmpfs error handling from ext4 durability.
- [x] Save concurrent client histories before cleanup, check with Porcupine, retain failures. Run on root Docker in fresh ext4 snapshot; update T01–T18 evidence table.

## Task 3: Runtime metrics and actual benchmark matrix

Files: `quorum-bench/.../{BenchMain,BenchConfig,WorkloadRunner,OperationRecorder,BenchReport,MetricsSampler}.java`, tests; narrowly extend storage/runtime/transport metrics at actual I/O boundaries; `scripts/benchmark-wsl.sh`, bench config/results docs.

Interfaces: immutable config with endpoints/concurrency/readPercent/valueBytes/warmup/duration/seed/deadline; per-client retry-safe sequence; per-operation logical call/return + duration/attempts/outcome; report computes quantiles from raw terminal samples. New output directories only. Fault controller is lab-only, with timed leader failure and observed election/recovery events.

- [x] RED workload/report tests: count only completed successes; identical mutation bytes on unknown retry; monotonic seq; exact percentile fixtures; timeout/unexecuted matrix cannot PASS; invalid bounds/endpoints rejected.
- [x] Add measured counters/timing distributions for actual WAL force/persist/network bytes and node resource samples. Verify counters at real boundaries; no clocks/metrics dependencies in pure core.
- [x] Implement bounded driver + raw CSV/JSONL + manifest/hash/report, capture hardware/OS/JVM/storage/config and fault timing; external-check captured histories under explicit budgets.
- [x] Execute all72 cells with fixed warmup/measurement settings, retain raw results/counts. Profile target1KiB/concurrency32 if p95/throughput misses orientation; explain limits without weakening consistency.
- [x] Reproduce selected cells and validate report math from raw data, save portable summary artifacts and exact commands.

## Task 4: Coverage, acceptance and release gate

Files: Gradle JaCoCo wiring/core report, relevant uncovered-transition tests, CI external-checker/fault gates, ADR-010/validation+benchmark docs, ROADMAP/ACCEPTANCE/PROJECT_STATE.

- [x] Produce real core coverage with JaCoCo0.8.16. Target90%line/80%branch on actual classes; add meaningful missing tests and rerun only affected/final gates.
- [x] Revalidate/update M7 fixtures on changed production class fingerprint, verify exact trace semantics and preserve historical evidence. Run actual10000 if meaningful model behavior changed; otherwise keep prior campaign provenance distinct from new build.
- [x] Audit every T01–T18 against executed positive/negative evidence. No known unresolved safety/linearizability violation; missing/INCONCLUSIVE gates stay open.
- [x] Final clean Windows, fresh ext4, Docker faults, Porcupine, raw benchmark/coverage verification, actionlint/link/source review. Persist limitations and learning topics.
- [x] Commit/push coherent M8 PR, exact-head CI then merge/main CI. PR12 merged e5b042e, all three CI runs success; v0.8.0 evidence release published. Continue M9 dashboard/demo/human reproduction; full project goal remains active.
