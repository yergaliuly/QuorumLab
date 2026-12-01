# M5: реальные процессы и сеть

Продолжение утверждённого v1 по поручению полного завершения от 2026-12-01. Pure Java core и семантика M4 сохраняются. PR M4 #8 принят: merge 3173d82; PR CI 46628902768 и push CI 46628795985 success Ubuntu/Windows.

## Решения

- Protobuf v1 описывает envelope clusterId/from/to/version/configuration fingerprint и четыре существующих Raft RPC. Fingerprint связывает fixed voters и KV schema/maxSessions. gRPC unary Deliver возвращает только факт приёма в очередь. VoteResponse/AppendResponse идут отдельными сообщениями после соответствующих durable effects. Это не смешивает transport receipt и Raft acknowledgement.
- gRPC Java 1.86.0 + protobuf Java/protoc 4.36.2 + Gradle protobuf plugin 0.10.1. Версии проверены по Maven metadata и официальным release pages. Generated sources остаются в build. Core не зависит от этих библиотек.
- Долгоживущие каналы с deadline и ограниченным числом in-flight calls; gRPC reconnect, Raft retry. Version, cluster, membership, recipient и размеры проверяются до core.
- Один event loop владеет RaftNode. Отдельные последовательные workers исполняют WAL/apply; completion нельзя терять при перегрузке. Входящие RPC и новые client requests ограничены очередями; перегрузка явная. Таймер предыдущего поколения отменяется, core дополнительно проверяет OperationId.
- Успех HTTP разрешён только после ApplyCompleted для соответствующей index/term/command. Timeout после admission означает OUTCOME_UNKNOWN; команда может позже примениться. Повтор использует тот же clientId/sequence/payload.
- Node data содержит wal/ и durable identity (cluster/node/фиксированные voter IDs/KV schema/maxSessions/boot counter). WAL lock сериализует запуск; boot counter обновляется через temp/force/atomic move/directory force до открытия сети. Адреса не являются постоянной membership identity. Semantics нельзя менять при replay существующего dataDir.
- JDK HttpServer + Jackson 2.21.9 LTS: API v1, строгие bounded JSON bodies, Base64 values, UUID/sequence headers; HTTP client adapter для существующего SDK. Spring здесь добавил бы лишний контейнер без необходимой функции; ручной JSON усложнил бы корректную обработку строк.
- Конфигурация Java properties, localhost по умолчанию; bind вне loopback требует явного isolatedNetwork=true. Docker Compose публикует HTTP только на 127.0.0.1. ClusterId не является аутентификацией; публичный неаутентифицированный кластер не поддерживается.
- Структурированные JSON logs и диагностические status/metrics: роль, term, leader, durable commit, applied, очереди, RPC/errors, latency, WAL failures. Status не является linearizable read.

## Gate

Codec validation и реальная gRPC доставка; startup identity/lock/restart; API/SDK retry; три JVM с отдельными dataDir/портами. Kill leader → пара продолжает; потеря majority → нет ложного success; возврат старого лидера и полный restart сохраняют подтверждённое. Docker Compose проверяется отдельно на изолированной сети WSL Docker. Windows unit/transport/API и Linux/ext4 полный gate + CI. Физический power loss не заявляется.

Snapshots/InstallSnapshot остаются M6, расширенные network/disk fault campaigns и performance M7–M8. Не подменять их наличием сетевого адаптера.
