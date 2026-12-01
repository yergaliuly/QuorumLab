# M8: внешний checker, реальные faults и измерения

Основание: TECHNICAL_SPECIFICATION §8.4–8.5/Definition of Done, ROADMAP M8. M7 PR11 merged2aa11b6 после exact-head PR/push CI success, включая Docker. Main/nightly проверяются отдельно. Одна ветка feat/m8-validation, один агент, без computer use. Поручение завершить v1 уже разрешает реализацию/проверки/push/merge; перечисленные ниже решения — выбор ассистента внутри согласованного scope, не отдельные ответы пользователя.

## Варианты и выбор

Для внешней проверки рассмотрены Porcupine (отдельный Go executable), Knossos/Jepsen (Clojure/JVM плюс более широкий orchestration stack) и ещё один Java checker. Выбран Porcupine v1.3.1: независимая реализация поиска и отдельная Go-модель, небольшой локальный инструмент; Jepsen добавил бы лишнюю инфраструктуру для одного трёхузлового стенда. Второй собственный Java checker не закрывает требование внешнего checker. Основной backend остаётся Java21.

Для faults выбран Toxiproxy2.13.0 через существующий Testcontainers2.0.5/HTTP control API: шесть направленных peer links плюс отдельный client response proxy при необходимости. Linux tc/netem потребовал бы дополнительных capabilities и изменения host network; in-process fake transport уже есть в M7 и не заменяет реальные gRPC/TCP проверки. Toxiproxy container/peer ports остаются в private Docker bridge, control/client HTTP опубликованы только loopback.

Для benchmark выбран свой небольшой Java driver в существующем quorum-bench: он использует настоящий HTTP SDK и сохраняет session/retry semantics, историю и node metrics. JMH полезен для локальных методов, но не заменяет нагрузку на три JVM с диском и сетью; Gatling добавил бы framework без необходимости для ограниченной матрицы. Никаких изменений fsync/consistency ради скорости.

## External history contract

Versioned JSON history — независимый interchange format: maxSessions, monotonic logical invocation/completion order, command fields/value base64/clientId/sequence, optional result. Один recorder назначает уникальные event positions при invocation и observed terminal completion; физические nanos отдельно служат latency. Не путать timestamp ties Porcupine closed intervals и строго упорядоченные логические события.

Go specification независимо реализует key cells/tombstones, global increasing revision, session last-sequence/command/cached result, GET/PUT/DELETE/CAS и SESSION_LIMIT. Нельзя partition по key: session и revision связывают разные ключи. Unknown outcomes задаются открытым interval до конца observed history и nondeterministic successors: unchanged state (операция могла не исполниться) либо допустимое исполнение. Unknown mutation revision перебирает observed result/expected revisions и минимальный следующий revision; нельзя трактовать timeout как failure/no-effect или обрезать interval временем timeout. Positive/negative fixtures должны отличать эти ошибки. Unknown checker result/timeout — INCONCLUSIVE, не PASS.

Porcupine adapter выводит JSON verdict/elapsed/operation counts/model version/dependency version и HTML visualization. Длинные histories имеют явный checker deadline; несократившийся поиск не доказывает нарушение. Cross-check коротких deterministic histories с существующим exhaustive Java checker; реальный concurrent/fault workload проверяется Go-моделью, а не только сравнением конечных KV.

Go1.27.4 ставится только в пользовательский WSL toolchain directory, официальный archive+SHA проверяется; Java development продолжает работать из Windows/VS Code. go.mod/go.sum фиксируют Porcupine v1.3.1 (tag commit97cd067defd99df172053ba7f4ca5bbae57fe446). Тестовый/CI runner требует явного executable path и не выдаёт отсутствие Go/checker за success.

## Реальные network/disk gates

Общий тестовый Docker harness создаёт ровно три node containers с отдельными данными, Toxiproxy и private network; закрывает только созданные им ресурсы. Node configs направляют каждый outbound peer RPC через отдельный proxy, сохраняя identity/membership/application fingerprint. Проверяются задержки, разрыв, asymmetric partition, потери TCP данных, старый leader с конфликтующим uncommitted suffix, minority PUT/GET, majority recovery, lagging snapshot catch-up, lost client reply/dedup и все-node restart.

T-17 проверяется настоящим ENOSPC на ограниченном tmpfs внутри отдельного тестового контейнера: сначала нормальный cluster, затем заполнение только его test data filesystem, запись через HTTP, FAILED+diagnostic+никакого false success. Этот случай доказывает обработку ENOSPC, не durability tmpfs. ext4 FileWal/snapshot process-halt tests продолжают отдельно доказывать заявленные software filesystem boundaries.

Каждый fault history/diagnostic сохраняется до cleanup. Метки тестов/acceptance matrix связывают T01–T18 с выполненными тестами и условиями; уже существующие Figure8/WAL corruption/snapshot halt tests не дублируются без нового риска.

## Benchmark/metrics

Матрица: concurrency1/8/32/64 × значения128B/1KiB/64KiB × GET доли0/50/95% × no-fault/leader-failure. Каждый cell имеет warmup и измеряемый интервал, фиксированный workload seed, bounded operation deadlines и отдельные per-op rows. Длительность/число завершённых операций публикуются; это локальный стенд, не универсальный performance claim. Failed/unknown/retried attempts не входят в successful throughput. Клиент с unknown mutation повторяет тот же request ID/bytes перед новой sequence.

Результаты: successful reads/writes/s, median/p95/p99 terminal-operation latency, retry counts, unknown outcomes, queue depth samples, CPU time/utilization и RAM process/container samples, durable WAL/fsync timings, transport bytes, election/recovery durations. Byte metric явно указывает слой (encoded command/RPC/storage delta), не выдаёт HTTP payload за disk write amplification. Новые счётчики располагаются в adapters; pure RaftCore не получает clock/I/O dependencies.

Manifest хранит CPU/RAM/storage/OS/WSL/Docker/JVM, node configs, tool versions, Git/source fingerprint, seed/warmup/duration/concurrency/ratios/value sizes и raw artifact hashes. Средние fsync/persist duration не подменяют latency distribution; unavailable метрики явно отмечаются. Если ориентир p95≤200ms /100 writes/s для1KiB+32clients не достигнут, публикуется факт и profile bottleneck.

## Coverage и закрытие

JaCoCo0.8.16 — test instrumentation; core report объединяет соответствующие unit/simulator/integration execution data с явным provenance. Ориентиры ≥90% line и ≥80% branch проверяются на действительных core classes без исключения неудобных ветвей. Добавляются meaningful tests по uncovered transitions, не тесты ради зеркалирования реализации.

Изменения adapter metrics меняют module class fingerprint M7. Saved traces обновляются осознанным replay на новом build; изменения manifest не маскируют отличающиеся события. Исторические M7 evidence/fingerprint сохраняются в Git. Финальные gates — Windows clean, fresh ext4, обязательный Docker, внешний checker, actual benchmarks/coverage, review, exact-head PR/main CI. M9 остаётся следующей частью общей цели.

## Проверенные первоисточники

- [Porcupine](https://github.com/anishathalye/porcupine), [v1.3.1 model API](https://github.com/anishathalye/porcupine/blob/v1.3.1/model.go): pure model, interval semantics, nondeterministic states и timeout verdict.
- [Toxiproxy2.13.0](https://github.com/Shopify/toxiproxy/tree/v2.13.0), [Testcontainers integration](https://java.testcontainers.org/modules/toxiproxy/): TCP fault proxy и control API; версии проверены GitHub API1декабря2026.
- [JaCoCo releases](https://www.jacoco.org/jacoco/trunk/doc/changes.html):0.8.16 от24октября2026.
- [Go downloads](https://go.dev/dl/?mode=json):go1.27.4 linux-amd64 SHA2567226736c2339719cda28fbf3a54d71aa63bcefe376e98cef00034268dab24840.
