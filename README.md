# QuorumLab

Учебный инженерный проект: распределённое key-value хранилище на Java 21 с собственной реализацией Raft, дисковым журналом и детерминированной лабораторией отказов.

Главный результат — проверяемая корректность в заданной модели сбоев. Проект не предназначен для критичных данных или публичного production-развёртывания.

**Статус на 1 декабря 2026:** M0–M7 приняты с успешным CI, последний PR #11; Chaos Lab выполнил10000 seeds локально и в GitHub Actions с одинаковыми raw rows. M8 реализован и локально проверен: Linux520/520, Docker5/5, Go22/22, external cross-check100 histories, core coverage99,36%line/85,98%branch;72 workload combinations/22958operations повторно прошли Porcupine. M8 PR/main CI ещё впереди, dashboard следует в M9. [Свидетельства](docs/evidence/m8/README.md).

## Сборка

Нужен JDK 21; первый запуск загружает Gradle и зависимости. В PowerShell из корня проекта:

```powershell
.\gradlew.bat clean test build
```

На Linux: `./gradlew clean test build`. Глобальная установка Gradle не нужна. Обычный build проверяет все Java-модули; Docker cluster gate выполняется отдельно и обязателен в Ubuntu CI. На Windows выполняются portable tests, Linux filesystem/process/integration tests явно skipped. Подробности — в [руководстве по сборке](docs/BUILD.md).

Для отдельного Linux-стенда из Windows checkout: `wsl.exe -d Ubuntu --exec bash scripts/test-wsl.sh`. Скрипт создаёт свежий снимок на ext4 внутри WSL и выполняет полный build без переиспользования кэша результатов. Окружение, manifest и отчёт сохраняются в `$HOME/quorumlab-lab/runs/`; WAL test files создаются в `quorum-storage/build/tmp/test-files` снимка, будущие node data отделены в `data/`. [Подробности и примеры](docs/M0_GUARDRAILS.md).

## Документация

| Документ | Что в нём |
|---|---|
| [Состояние проекта](docs/PROJECT_STATE.md) | Цель, границы текущего задания, сделанное и следующий шаг; читать при продолжении |
| [Сборка и CI](docs/BUILD.md) | Wrapper, Java toolchain, модули, JUnit и GitHub Actions с примерами |
| [Контракты и scheduler](docs/CORE_AND_SCHEDULER.md) | Первые Java-типы, события/эффекты, виртуальное время и разбор тестов |
| [Архитектурные проверки и WSL](docs/M0_GUARDRAILS.md) | ArchUnit, защита classpath, Linux/ext4-стенд и свидетельства проверок |
| [Формат WAL и codec](docs/WAL_CODEC.md) | Четыре операции, ByteBuffer/CRC32C, неполные и повреждённые записи, тесты |
| [Файловый WAL и recovery](docs/WAL_STORAGE.md) | FileChannel/force, checkpoint, atomic batch, replay, сбои и найденные ошибки |
| [Выборы лидера](docs/ELECTIONS.md) | Роли/term, majority, persistence barrier, seeded simulator и restart с WAL |
| [Репликация и commit](docs/REPLICATION.md) | AppendEntries, progress, NO_OP/current-term rule, durable apply и примеры |
| [ADR-005](docs/adr/0005-durable-log-replication.md) | Сериализация log persistence, корреляция RPC, границы apply/admission |
| [KV и клиент](docs/KV_AND_CLIENT.md) | Значение команд, revisions/ABA, dedup/retry и проверка историй |
| [ADR-006](docs/adr/0006-kv-session-and-client-semantics.md) | Контракты KV/session/unknown outcome и bounded checker |
| [Запуск кластера](docs/RUNNING.md) | Docker Compose/WSL, HTTP API, конфигурация, остановка с сохранением данных |
| [Реальный runtime и сеть](docs/REAL_CLUSTER.md) | gRPC/Protobuf, event loop/workers, HTTP/deadlines, Docker и найденные ошибки |
| [ADR-007](docs/adr/0007-real-node-network-and-identity.md) | Transport receipt, persistent identity/config compatibility, bounded runtime |
| [Snapshots и compaction](docs/SNAPSHOTS.md) | Global indexes, generation manifest, streaming format, chunks, restore и cached CAS |
| [ADR-008](docs/adr/0008-snapshot-generations-and-installation.md) | Atomic publication, install barrier, wire v2 и recovery policy |
| [Chaos Lab](docs/CHAOS_LAB.md) | Virtual disk/network, pause, полные traces, replay, CLI и seed campaigns |
| [ADR-009](docs/adr/0009-deterministic-chaos-and-replay.md) | Разделение фаз, канонические артефакты, fingerprint и честный учёт gates |
| [Независимая проверка и реальные faults](docs/VALIDATION.md) | Porcupine, unknown outcomes, Toxiproxy, ENOSPC и coverage |
| [Benchmark methodology/results](docs/BENCHMARKS.md) |72 сценария, raw data, повтор, JFR и недостигнутые ориентиры |
| [ADR-010](docs/adr/0010-independent-validation-and-measurements.md) | Модель checker, search constraints, измерения и происхождение результатов |
| [ADR-001](docs/adr/0001-scope-consistency-and-failure-model.md) | Границы v1, согласованность, модель отказов и отложенные решения |
| [ADR-002](docs/adr/0002-core-events-and-virtual-time.md) | Решения об идентификаторах, persist completion и порядке событий |
| [ADR-003](docs/adr/0003-wal-checkpoint-and-recovery.md) | Протокол сохранения WAL, recovery policy, границы гарантий |
| [ADR-004](docs/adr/0004-deterministic-leader-election.md) | Детерминированные выборы, pending persist и границы heartbeat M2 |
| [Опорное ТЗ v1.0](docs/TECHNICAL_SPECIFICATION.md) | Полная неизменённая копия предоставленной спецификации |
| [Архитектура и нерешённые вопросы](docs/PROJECT_BRIEF.md) | Стек из материалов, модули, существенные ограничения и решения перед кодом |
| [Дорожная карта](docs/ROADMAP.md) | M0–M9, зависимости, результаты этапов и первые 12 задач |
| [Матрица приёмки](docs/ACCEPTANCE.md) | Привязка требований и обязательных сценариев к этапам, целевые проверки |
| [Происхождение материалов](docs/sources/README.md) | Оригиналы, их назначение и правила интерпретации |

## Границы первой версии

Одна Raft-группа из трёх постоянных voting nodes; quorum — два узла. Операции PUT, GET, DELETE и CAS; собственные WAL, HardState и snapshots; восстановление и проверка историй операций. Ядро не зависит от сети, файловой системы, системного времени и Spring.

Последовательность: фундамент → storage → выборы → репликация → KV и клиент → реальный кластер → snapshots → расширенная симуляция → глубокая проверка → dashboard и демонстрация. Минимальный симулятор развивается с первых этапов.

Реальный кластер со snapshots запускается по [RUNNING](docs/RUNNING.md), Chaos Lab — по [руководству](docs/CHAOS_LAB.md). Результаты deep validation доступны по ссылкам выше; dashboard и демонстрация остаются в M9. На локальном target32clients/1KiB достигнуты47,2writes/s и p95=2476ms; ориентиры100writes/s и200ms не достигнуты, гарантии записи ради них не ослаблялись.

Лицензия кода проекта — [MIT](LICENSE). Зависимости сохраняют собственные лицензии.
