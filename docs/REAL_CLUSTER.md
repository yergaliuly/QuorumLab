# M5: как работает настоящий кластер

Раньше симулятор доставлял Java objects через виртуальную очередь. Теперь те же RaftEvent приходят из gRPC, WAL worker и таймеров реального процесса. Алгоритм core не получил сетевых или файловых зависимостей.

```mermaid
flowchart LR
    Client --> HTTP
    HTTP --> Loop[Очередь и event loop]
    Loop --> Core[Pure RaftCore]
    Core -->|Persist effect| WAL[WAL worker]
    WAL -->|PersistCompleted| Loop
    Core -->|Apply effect| KV[KV worker]
    KV -->|ApplyCompleted| Loop
    Core -->|SendRpc| GRPC[gRPC adapter]
    GRPC --> Peers[Другие узлы]
    Peers --> GRPC
    GRPC --> Loop
    Loop -->|Результат после apply| HTTP
```

## Путь одного PUT

Клиент посылает `PUT /v1/kv/course` с `X-Client-Id`, `X-Request-Seq: 1` и `{"valueBase64":"SmF2YQ=="}` — байтами слова Java. HTTP адаптер проверяет вход и создаёт KvCommand. Если выбран follower, ответ NOT_LEADER может содержать адрес лидера. SDK повторит тот же запрос на известном endpoint.

Event loop передаёт Propose в RaftNode. ProposalQueued означает только назначенные index/term. WAL worker записывает атомарный batch и возвращает PersistCompleted после force/checkpoint. Лидер посылает AppendEntries. Follower получает gRPC Envelope и подтверждает Receipt: это только очередь. После своей дисковой записи follower отправляет отдельный AppendResponse. Когда durable большинство 2/3 подтвердило запись текущего term, лидер сохраняет commitIndex, запускает apply и получает KvResult. Только matching ApplyCompleted разрешает HTTP OK.

Если ответ потерялся, клиент знает не «операция не была выполнена», а «исход неизвестен». Тот же clientId/seq/payload возвращает сохранённый session result; новая sequence до разрешения предыдущей запрещена SDK. GET тоже проходит через log, поэтому старый лидер без большинства не обслуживает успешное локальное чтение.

## Что делают технологии

| Технология | Общее назначение | Роль в QuorumLab |
|---|---|---|
| Protobuf | Схема бинарных сообщений и генерация типов | Envelope/RequestVote/AppendEntries; несовместимые version/config отклоняются |
| gRPC Java + Netty | RPC поверх HTTP/2, каналы, deadlines/reconnect | Обмен peer envelopes; один долгоживущий канал на peer, ≤64 in-flight calls |
| ArrayBlockingQueue / executors | Ограниченные очереди и исполнение на потоках | Один владелец core, отдельные WAL/apply workers, явная перегрузка |
| CompletableFuture | Будущий результат асинхронной работы | HTTP ждёт apply, не блокируя event loop; timeout не отменяет Raft запись |
| JDK HttpServer | HTTP server в Java runtime | KV API/status/metrics; ограниченные workers и request bodies |
| Jackson | Корректный JSON parser/serializer | Строгие поля/числа/duplicate-key detection и structured logs |
| JDK HttpClient | HTTP client с async body subscription | SDK transport; общий deadline и bounded response body |
| Docker / Compose | Изоляция процессов/сети и декларативный запуск | Три Linux voters с отдельными volumes, localhost API |
| Testcontainers | Управление временными Docker fixtures из тестов | Настоящие kill/restart/отказ записи, cleanup только тестовых ресурсов |

Данные command и Raft record остаются нашими собственными форматами. gRPC не реализует консенсус, Docker не реализует durability, Jackson не определяет семантику CAS.

## Ошибки, найденные проверками

- HTTP transport первоначально возвращал InputStream после headers; чтение body могло ждать дольше deadline. Test server задержал body, тест реально упал. Bounded BodySubscriber + timeout всей future/cancel исправили это.
- Docker internal network на стенде оставляла published port без binding. Контрольный опыт отличался только флагом internal. Отдельная bridge-сеть с явным 127.0.0.1 binding решила проблему без публикации peer ports.
- Review выявил: maxSessions влияет на deterministic replay. Теперь этот параметр сохраняется в identity, а совместимость semantics/membership проверяется и на сети. Отрицательные тесты запрещают запуск с изменённым лимитом и приём несовместимого envelope.
- Ошибки компиляции при соединении модулей (сигнатура Transport, static CommandCodec, неоднозначный Network import, capture local variable) исправлены по точному сообщению компилятора; они не выдаются за ошибки Raft.

## Что именно подтверждают тесты

Socket tests проверяют настоящий gRPC и HTTP; ext4 tests — identity/locks/WAL/runtime; ProcessClusterTest запускает три отдельных JVM, kill лидера, потерю большинства, возвращение узлов, полный restart, 64 KiB value и независимую проверку короткой истории. Docker gate отдельно проверяет сеть/volumes/non-root UID и ошибку checkpoint записи: узел переходит FAILED, не выдаёт success, другая пара продолжает.

Это ещё не полный chaos/performance gate. Snapshots/compaction идут в M6, расширенные fault campaigns и внешний checker/benchmarks — M7–M8. Команды запуска — [RUNNING](RUNNING.md), решение — [ADR-007](adr/0007-real-node-network-and-identity.md), фактические итоги — [EXECUTION_LEDGER](EXECUTION_LEDGER.md).

Официальные материалы: [gRPC Java 1.86.0](https://github.com/grpc/grpc-java/releases/tag/v1.86.0), [Protobuf 36.2](https://github.com/protocolbuffers/protobuf/releases/tag/v36.2), [Gradle Protobuf plugin](https://github.com/google/protobuf-gradle-plugin), [Jackson 2.21](https://github.com/FasterXML/jackson/wiki/Jackson-Release-2.21), [JDK HttpServer](https://docs.oracle.com/en/java/javase/21/docs/api/jdk.httpserver/module-summary.html), [Testcontainers networking](https://java.testcontainers.org/features/networking/), [Docker bridge](https://docs.docker.com/engine/network/drivers/bridge/).
