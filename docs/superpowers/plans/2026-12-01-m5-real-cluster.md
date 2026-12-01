# План M5

Основание: [дизайн](../specs/2026-12-01-real-cluster-design.md), M5 ROADMAP. Выполнение inline одним агентом, TDD для поведения, self-review и обязательные gates. Push/PR/merge разрешены пользователем.

1. Protobuf schema, envelope mapper, bounded asynchronous gRPC transport. Тесты roundtrip/невалидных сообщений и настоящих sockets.
2. NodeConfig, durable identity/boot counter, serialized runtime, WAL/apply workers, timers, bounded admission и completion. Тесты конфигурации/identity/stop/recovery.
3. HTTP API + HTTP SDK adapter: строгие входные данные, ошибки, timeout semantics, status/metrics. Проверка реальных запросов.
4. NodeMain/application distribution, localhost examples, три JVM integration tests, Docker Compose isolated network. Failover, majority loss, retries, полный restart.
5. Review границ durability/response/backpressure/lifecycle; Windows clean build, свежий WSL ext4 snapshot, Docker gate. Исправления в этой же ветке.
6. ADR/учебное объяснение/PROJECT_STATE/ROADMAP/ACCEPTANCE/LEDGER. Коммит, push, один PR, CI exact head, merge, проверка main. Затем M6.
