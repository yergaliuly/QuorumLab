# Архитектура v1

QuorumLab — три постоянных voting nodes, собственный Raft, in-memory KV state machine, файловые WAL/checkpoint/snapshots. Majority=2. Чистое ядро не знает о часах, потоках, сети или файловой системе.

```mermaid
flowchart LR
  UI[React dashboard] --> Lab[Local Java lab adapter]
  Lab --> Fixture[Testcontainers and Toxiproxy]
  Lab --> Replay[Deterministic simulator and exact replay]
  Client[Client SDK / HTTP] --> Runtime[NodeRuntime event loop]
  Runtime --> Core[Pure Java RaftCore]
  Core --> Effects[Ordered effects]
  Effects --> Disk[WAL / checkpoint / snapshots]
  Effects --> Transport[gRPC peers]
  Effects --> KV[Deterministic KV apply]
  Disk --> Completion[Persist completion event]
  Completion --> Runtime
  KV --> Result[Committed result]
  Result --> Client
```

`quorum-core` — JDK-only state transitions. `quorum-storage` реализует disk adapters и отдельно virtual WAL для симуляции. `quorum-kv` — детерминированные команды, revisions/tombstones/session cache. `quorum-transport` — Protobuf/gRPC; `quorum-node` владеет event loop, bounded queues и I/O workers; `quorum-client` — immutable retry/HTTP codec. `quorum-simulator` — virtual clock/network/disk/full trace; `quorum-checker` и отдельный `validation/porcupine` — независимые KV models. `quorum-integration`/`quorum-bench` проверяют реальные процессы и измеряют результаты. `quorum-lab` использует тестовую инфраструктуру для локального демо; production node не зависит от dashboard/lab/Testcontainers.

Для PUT100 входом служит canonical command с UUID/sequence. Leader добавляет entry, получает собственное durable persistence и quorum replication, затем сохраняет commit и применяет committed prefix. Только после этого клиент получает результат. HTTP enqueue и gRPC transport receipt не являются подтверждением записи. Если ответ потерялся, клиент повторяет те же bytes/ID; state machine возвращает cached result, если request соответствует сохранённой session.

Snapshot содержит applied prefix и KV/session state. Публикация immutable generation/manifest предшествует compaction. InstallSnapshot final ack разрешён после durable publication и восстановления state machine. Полный порядок, схемы файлов и реальные crash tests — [SNAPSHOTS](SNAPSHOTS.md), [WAL_STORAGE](WAL_STORAGE.md).

Наблюдаемость находится в адаптерах. Dashboard не меняет protocol, не управляет production-узлами по debug RPC и не вводит второй алгоритм консенсуса. Отдельные модели checker намеренно не вызывают KV implementation как oracle.

Границы гарантий: [CONSISTENCY](CONSISTENCY.md), [FAILURE_MODEL](FAILURE_MODEL.md). Подробные решения — [ADR001](adr/0001-scope-consistency-and-failure-model.md) … [ADR011](adr/0011-local-showcase-and-evidence.md).
