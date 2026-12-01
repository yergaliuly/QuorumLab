# План M6

Основание: [дизайн](../specs/2026-12-01-snapshots-design.md), ROADMAP M6 / O-10 / T-14/T-15. Один агент, одна ветка/PR; тесты опасных переходов до реализации.

1. Snapshot descriptor и base-aware RaftState/WalState/FileWal overloads; streaming KV snapshot codec с CRC/SHA и bounds. Сохранить старые M1/WAL format tests.
2. Persistent generation store/root lock/manifest, local save и chunk staging/validation. Atomic switch, poison/fail-closed recovery, cleanup только собственных obsolete files. Ext4 crash matrix.
3. Pure core snapshot events/effects/RPC: local checkpoint barrier, chunks/read correlation, follower install/stale/suffix, leader progress только после final durable ack. Добавить regression tests higher-term/in-flight/stale completion.
4. Runtime capture/restore/storage worker, Protobuf mapping, config thresholds/status; simulator adapter и real follower catch-up/restart/dedup tests.
5. Review crash/order/index boundaries; clean Windows, fresh WSL/ext4, Docker gates. Negative probes для недолговечной публикации и final ack.
6. ADR-008/учебный разбор/ledger/state/acceptance; один commit/PR, exact-head CI/merge/main. Затем M7 полный chaos lab.
