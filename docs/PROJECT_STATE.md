# Состояние QuorumLab

Обновлено: 1 декабря 2026 года, Asia/Qyzylorda.

**Действующее поручение 2026-12-01:** довести v1 до всех gates M0–M9. Пользователь прямо разрешил ассистенту push, PR и merge; прежние запреты push ниже — исторические и заменены этим разрешением. Computer use запрещён, предпочтение одного агента сохраняется. Лицензия MIT выбрана пользователем. Активная цель и текущая работа — [EXECUTION_LEDGER](EXECUTION_LEDGER.md).

M6 PR #10 принят ассистентом через GitHub CLI yergaliuly: merge `e1c46292c1cc2df75341913b84aa19933be5a4a9`; PR CI 46649692131 / push 46649681673 / main 46650404395 success Ubuntu/Windows, Docker gate в Ubuntu success. GitHub connector write возвращал 403; используется CLI. M7 PR11 merged2aa11b6: PR46658533944/push46658520634/main46659099019 success Ubuntu/Windows/Docker. Extra GitHub nightly46659268921 также10000/10000PASS. M8 PR12 merged e5b042e738b37c195d84243f3ebb517f32020819; push46689009679/PR46689426062/main46690751485 success. Релиз v0.8.0 опубликован с проверенным SHA256 архивом. Текущая ветка feat/m9-showcase. Полный проект пока не завершён.

## Цель и текущий объём

Создать инженерный портфолио-проект: Java KV-store с собственной реализацией Raft, устойчивым хранением и воспроизводимой симуляцией отказов. Главный критерий — корректность, подтверждённая тестами в явно заданной модели отказов.

M0–M7 завершены, включая PR/main CI и actual10000 seeds локально/GitHub. M8 реализован и локально проверен: Windows436 passed/42 Linux skips, fresh ext4run-g2APVOFI520/520, Docker5/5, external2/2 (100 cross-check histories), Go22/22, Linux core coverage99.36%line/85.98%branch. Все72 workload combinations и22958 operations повторно проверены последним Porcupine; raw CSV/metrics/hash пересчитаны независимо. Target47.2writes/s,p95=2476ms, repeat46.0/2460ms; ориентиры не достигнуты, JFR profile опубликован с ограничениями. [Evidence](evidence/m8/README.md), [benchmark results](BENCHMARKS.md), [ADR-010](adr/0010-independent-validation-and-measurements.md). Remote M8 push/PR/main CI success, PR12 merged; [релиз v0.8.0](https://github.com/yergaliuly/QuorumLab/releases/tag/v0.8.0). M9 начат: [дизайн](superpowers/specs/2026-12-01-showcase-design.md), [план](superpowers/plans/2026-12-01-m9-showcase.md). Все60 payload files M7fixtures совпали после rerun; текущий fingerprint10bab371, только manifests обновлены. Полный проект ещё не завершён.

## Учебный формат

Работа идёт небольшими шагами: цель и понятия → реализация ассистентом → тесты и проверка → объяснение результата на примере → следующий шаг. Ассистент выполняет обычные локальные команды сам. С 2026-12-01 ассистент отправляет проверенные срезы на GitHub, создаёт PR и выполняет merge после CI по прямому разрешению пользователя. Чтение файлов, подготовка кода, тестирование и ведение документации выполняются без computer use.

Для каждой новой технологии нужно объяснять её общее назначение и конкретную роль в QuorumLab. Код разбирается через данные, переходы состояния и эффекты. Объяснения даются по мере работы и после каждого этапа. Если возникла ошибка, объяснить симптом, причину, исправление и проверку; если ошибки не было, не выдумывать её.

**Пройденные темы:** обзор M0, java/javac/Git, Java и Kotlin DSL, VS Code, main/origin/PR, `.gitignore`, коммит и push, переносы строк и отличие автора от HTTPS-аккаунта; Wrapper/checksum, модули, toolchain/release 21, test classpath, JUnit Platform/Jupiter и CI matrix. Новый разбор — interface/record/sealed, Optional, валидация DTO, событие/эффект, порт адаптера, term/vote/commit metadata, ID операции и incarnation, виртуальное время, PriorityQueue/Comparator/FIFO, generic payload, Gradle api-зависимость, RED → GREEN. Пример persist-before-response дан как контракт будущего алгоритма, не реализованное голосование. Материал — [CORE_AND_SCHEDULER](CORE_AND_SCHEDULER.md).

**Организация Git:** одна связная задача — одна активная рабочая ветка и PR; связанные код, тесты, документация и исправления остаются вместе. Не создавать ветки по файлам; крупный milestone можно разделить на несколько законченных срезов.

**Дополнительно пройдено в финальном срезе:** ADR и различие целевых гарантий/свидетельств, compile/runtime/test classpath, bytecode-правила ArchUnit, method call vs method reference, отрицательные fixtures и реальные probes, WSL2/ext4 vs `/mnt/c`, Bash/rsync/mktemp, source snapshot/manifest, влияние Gradle build cache на проверку окружения. Учебный материал — [M0_GUARDRAILS](M0_GUARDRAILS.md).

**Пройдено в первом срезе M1:** WAL и различие codec/persistence, binary framing, big-endian, ByteBuffer position/limit/duplicate/flip, CRC32C, strict UTF-8, defensive copy и equality массивов, golden vectors vs roundtrip, incomplete vs corruption. Запись/force/checkpoint/replay пока обсуждены как следующие задачи, а не реализованные технологии. Материал — [WAL_CODEC](WAL_CODEC.md).

**Пройдено в QL-006:** FileChannel и short reads/writes, force(true), atomic move и отдельный directory force, checkpoint byte offset vs Raft commitIndex, atomic batch, неизвестный исход ошибки, poison/reopen, streaming replay и логические инварианты, UUID/CRC metadata, advisory FileLock и same-JVM registry, event queue, disk model vs process halt vs power loss. Разобраны реальные ошибки lock-дескрипторов и JUnit /tmp на tmpfs. Материал — [WAL_STORAGE](WAL_STORAGE.md), решение — [ADR-003](adr/0003-wal-checkpoint-and-recovery.md).

**Пройдено в M2:** follower/candidate/leader/failed, term vs OperationId/incarnation, большинство 2/3 и Set голосов, lexicographic log freshness, randomized timeout и seeded RNG, heartbeat election-only, current vs durable state, сериализация persist и отмена старого ответа, stale timers/completions, split vote, partition/heal, лидеры разных terms, виртуальный driver и trace, 100 seeded fault trials, реальный restart с WAL. Материал — [ELECTIONS](ELECTIONS.md), [ADR-004](adr/0004-deterministic-leader-election.md).

**Пройдено в M3:** index/term и четыре стадии admission → durable log → durable commit → apply; prev consistency, conflict repair, matchIndex/nextIndex, stop-and-wait и request correlation, current-term commit/NO_OP/Figure 8, atomic PersistBatch, ordered apply/replay, safety oracle и mutation probe. Материал — [REPLICATION](REPLICATION.md), решение — [ADR-005](adr/0005-durable-log-replication.md).

**Пройдено в M4:** deterministic KV apply, revisions/tombstones/ABA, canonical command/SHA-256, session last-response cache, unknown outcomes и immutable retry, bounded history checking с независимой моделью и jqwik generation/shrinking. Материал — [KV_AND_CLIENT](KV_AND_CLIENT.md), [ADR-006](adr/0006-kv-session-and-client-semantics.md).

**Пройдено в M5:** Protobuf generation и gRPC receipt vs durable Raft response; event-loop ownership/threads/bounded queues/workers; persisted boot incarnation и compatibility fingerprint; HTTP/JSON/Base64/percent-encoded UTF-8, headers/status codes, body-inclusive deadline; Docker image/volume/bridge/localhost publication, Testcontainers и отдельные JVM. Разобраны actual HTTP body timeout bug, Docker internal-network port issue и необходимость неизменной replay-конфигурации. Материалы — [REAL_CLUSTER](REAL_CLUSTER.md), [RUNNING](RUNNING.md), [ADR-007](adr/0007-real-node-network-and-identity.md).

**Пройдено в M6:** global index vs list offset, restored lastApplied, streaming canonical snapshot и golden vector, CRC32C vs SHA-256, immutable generations/manifest/format marker, file force vs directory force, root lock, publication barrier, sequential chunks/retry/reset, final ack после durable KV restore, suffix retention, stale completion и vote freshness во время install. Найдена и исправлена cleanup ошибка incoming.tmp. Два negative probes подтвердили защиту final ack/vote. Материалы — [SNAPSHOTS](SNAPSHOTS.md), [ADR-008](adr/0008-snapshot-generations-and-installation.md).

## Что закреплено

**M9 в работе:** ветка `feat/m9-showcase`; React19.3.1/TypeScript7.0.2/Vite8.4.0/Vitest5.1.2, Node24.22.1. Java `quorum-lab` использует M8 fixture, loopback HTTP controller и exact replay. Финальные local gatesrun4f: Windows444passed/42Linuxskips, fresh ext4528/528, Docker6/6, external2/2, core463/466lines и564/656branches; standalone demo15/15 с актуальной Go-моделью,8calls/2unknown,10MATCH/PASS. ПоследующийrunP1 с IPv4 launchfix:528/528 и отдельное Windows-host-driven demo15/15. Исходные логи — [evidence](evidence/m9/README.md).

**Ручная приёмка и UX:** после исправления Windows→WSL connection refused пользователь подтвердил работу; его `user-review-002` demo PASS с GET200/PorcupineOk/MATCHPASS. Пользователь отклонил перегруженный UI, выбрал тёмный технический стиль, затем подтвердил внешний вид и попросил сократить текст. Выполнены frontend-design/brainstorming/writing-plans в рамках существующего M9: наглядные три сервера, понятный сценарий, скрываемая диагностика, русские объяснения и сокращённый первый экран.18UI tests/typecheck/build PASS; HTML/JS/CSS/API8787 доступны из Windows, delivered assets SHA совпали. Визуальное направление подтверждено человеком, последняя правка текста доставлена; keyboard/narrow-window human feedback отсутствует. [Отчёт](evidence/m9/human-review.md), [дизайн](superpowers/specs/2026-12-01-showcase-usability-design.md). Computer use не использовался. Следующее: финальная сверка документов/diff, PR CI, merge/main CI и релиз после закрытия human gate. M9 ещё не отправлен; полный проект не завершён.

**Учебный разбор UX:** progressive disclosure — основной экран отвечает «что происходит», подробности открываются по запросу; React условно показывает стадии по реальному состоянию, TypeScript задаёт формы данных, Vitest/jsdom проверяет действия и результат без браузера. Исправлена реальная ошибка объяснения ручного recovery: текст мог показывать200 при фактическомGET100; теперь значение извлекается из ответа, regression RED→GREEN. Полный успех требует всех15шагов,200,Ok иMATCH/PASS, одного DONE недостаточно.

**Новые учебные темы M9:** React state/components, TypeScript compile-time vs runtime JSON validation, safe integer indexes, Vite static assets, Node/npm lockfile, Vitest/jsdom vs browser acceptance; same-origin/Host/Origin/CSP, bounded HTTP input, command executor/observer, unknown retry и raw provenance. Ошибки реализации: неверное имя Bytes.toByteArray исправлено на существующий toArray; package-private artifact reader заменён локальным bounded reader; доступное имя кнопки включало подсказку — задан aria-label; TS7 потребовал vite/client declarations для CSS imports. Подтверждение — соответствующие compile/UI/Java tests.

**Пройдено в M7/M8:** точные event traces и build fingerprint, сохранённые regressions, различие executed seeds/лимита времени; внешний Porcupine и отдельная Go-модель, строгий JSON/Unicode, открытые intervals unknown outcome; Testcontainers fixtures/Toxiproxy directed links, потеря ответа CAS и сохранённая session, реальный ENOSPC; раздельные WAL persist/file-force/directory-force метрики, cumulative bounded histogram, serialized RPC payload bytes и process CPU/RSS. M8 gates пройдены, все72 workload cells и profile завершены. [VALIDATION](VALIDATION.md).

- Сохранены без изменения полная спецификация v1.0 и поясняющий исходный текст.
- Составлены обзор архитектуры, список пробелов в контрактах, дорожная карта M0–M9 и локальный backlog QL-001…QL-012.
- Сохранена прослеживаемость 15 FR, 10 NFR, 10 safety-инвариантов, 3 условий liveness и 18 обязательных сценариев.
- Созданы README и инструкции для продолжения работы в новом чате.

Это фиксация предоставленного замысла. Она не означает, что пользователь отдельно утвердил каждый контракт или что корректность спецификации доказана. Именование исходника `verified` само по себе не является результатом аудита.

## Фактическое состояние

| Область | Состояние |
|---|---|
| Подготовка документации | Выполнена |
| M0 Foundation | Завершён 15 ноября: локальные проверки и CI финального PR #3/main прошли, ADR/контракты/стенд/guards готовы |
| M1 Storage | Завершён: локальные gates + PR #5 merged eabf1b3, CI PR/main Ubuntu/Windows success |
| M2 Election | Завершён: PR #6 merged 6e05e41; PR CI 43721366893 и main CI 43721479610 — Ubuntu/Windows success |
| M3 Replication | Завершён: PR #7 merged 005ed0f; CI PR 43724749466 / main 46624778212 success |
| M4 KV/Client | Завершён: PR #8 merged 3173d82; PR/push/main CI success Ubuntu/Windows |
| M5 Real Cluster | Завершён: PR #9 merged 4fa9570, PR/push/main CI success; Windows318+24, ext4356/356, Docker1/1, Compose smoke |
| M6 Snapshot | Завершён: PR10 merged e1c4629, PR/push/main CI success; Windows348+41, ext4431/431, Docker1/1 |
| M7 Chaos Lab | Завершён: PR11 merged2aa11b6, PR/push/main CI success; Windows416+41, Linux499/499, actual10000/10000 локально и GitHub nightly |
| M8–M9 | M8 принят: PR12/main CI success, v0.8.0 evidence published. M9 dashboard/demo реализованы, финальная проверка и human acceptance выполняются |
| QL-001 | Выполнено в объёме M0: ADR-001 фиксирует scope/API baseline/failure model, отложенные вопросы привязаны к M1/M4+ |
| QL-002 | Выполнено: PR #1 merged, реальный CI 42643809327 Ubuntu/Windows success |
| QL-003 | Начальный объём выполнен: RaftCore, события/эффекты, DTO голосования/HardState, порты; ADR-002 задаёт ordering. Расширение log/apply/snapshot в M1–M6 |
| QL-004 | Выполнено: scheduler с `(timeNanos, insertionOrder)`, 8 тестов |
| QL-005 | Выполнено: PR #4 merged d00dcd7, codec d49e521; CI PR/push/main прошли Ubuntu/Windows |
| QL-006 | Выполнено: PR #5 merged eabf1b3, CI PR 43718265515 / main 43718416419 success |
| QL-007…QL-009 | Выполнены, CI/merge M2 подтверждены; классы расширены и переименованы в RaftNode/RaftSimulation в M3 |
| QL-010…QL-012 | Реализованы и локально проверены: AppendEntries/durable repair, nextIndex/matchIndex, current-term commit, Figure 8 |
| Локальный Git | Один связный срез feat/m9-showcase отe5b042e; push/PR/merge разрешены пользователем, ещё не выполнены для M9 |
| GitHub | PR12 mergede5b042e, PR/main CI success; M7 additional nightly46659268921 success |
| Автор коммитов | Локально: `yergaliuly <244538599+yergaliuly@users.noreply.github.com>`; глобальный автор других проектов не изменён |
| HTTPS-доступ к GitHub | Локальный Git Credential Manager содержит yergaliuly; его credential проверен через GitHub API `/user` и `/repos/yergaliuly/QuorumLab`, login совпал и `permissions.push=true` |
| Java/JDK и Git | Локальная проверка: Temurin OpenJDK 21.0.12.1, javac 21.0.12.1; Git работает, main и origin/main совпали после push |
| Редактор | VS Code; пользователь подтвердил установку предложенных расширений Java |
| Gradle/Docker/WSL окружение | Wrapper Gradle 9.9.0; WSL2 Ubuntu/OpenJDK 21; ext4 стенд `/home/amateru/quorumlab-lab`. WAL tests создают данные внутри ext4 source snapshot/build/tmp/test-files, будущие node data — отдельный `data/`. Проверены force/recovery/process halt; физический power loss не проверен |
| Код, сборка и тесты продукта | Java product + simulator/checkers/bench; M8 Windows436passed+42skips, Linux520/520, Docker5/5, Go22/22,72benchmarks. Полные данные — evidence/m8 |

## Текущий учебный шаг

Стартовый коммит содержит сохранённые исходники и проектную документацию, `.gitignore` и `.gitattributes`. В `.gitignore` исключены Gradle/build output, локальные IDE-настройки, будущие node_modules/dist, data/logs/tmp, heap dumps и `.env`; сохранена возможность отслеживать Gradle Wrapper, `.env.example`, общие рекомендации расширений VS Code и test fixtures. `.gitattributes` задаёт LF для поддерживаемой документации и запрещает конверсию двух исходных файлов, чтобы сохранить их байты.

Проверены 15 примеров исключаемых путей и 9 примеров сохраняемых путей. Первая проверочная команда дала ложное расхождение: PowerShell передавал строки в stdin с CRLF, Git воспринимал CR как часть пути. Диагностика `git check-ignore --verbose` выявила причину; повторная проверка передавала каждый путь аргументом и прошла. Правила `.gitignore` менять для этого не потребовалось. Это ошибка проверочной команды, не приложения.

Автор коммита и аутентификация проверены отдельно. Устаревшее глобальное имя автора не означало вход под тем аккаунтом: GCM перечислил только yergaliuly, его локальная учётная запись подтвердилась через API. Для QuorumLab настроены локальные `user.name`, noreply `user.email` и `credential.https://github.com.username`; глобальные настройки пользователь может заменить предложенными командами. Токены в файлы и вывод проверки не записывались. Push не выполнялся.

Срез сборки M0 выполнен по прямому запросу пользователя. План — [2026-11-07-m0-build](superpowers/plans/2026-11-07-m0-build.md), учебное объяснение — [BUILD](BUILD.md). Wrapper закрепляет Gradle 9.9.0 и SHA-256; JUnit BOM/Jupiter 5.14.4 подключены только для тестов. Core runtimeClasspath пуст. В корне настроены агрегирующие clean/test/check/build для десяти Java-модулей; dashboard и proto пока содержат README будущих этапов.

Проверки: Windows `clean test build` — успешно, все десять module build tasks выполнены. Временный init script добавлял JUnit probe с Java 21 record pattern/switch и проверкой JVM: намеренное ожидание 22 вызвало assertion failure, после исправления на 21 тест прошёл Windows и WSL Linux. Probe и его логи находятся в игнорируемом `tmp/build-setup/`; в обычном build probe отсутствует. Полный Linux build прошёл и с probe, и без него. Workflow проверен `actionlint 1.7.12`; Actions закреплены SHA, права read-only, матрица Ubuntu/Windows, лимит 20 минут. Staged review: 29 изменённых файлов, 21 локальная ссылка корректна, Wrapper JAR совпал с официальным SHA-256, Git mode gradlew — 100755, временных файлов в индексе нет.

Это была проверка wiring инструментов, не Raft: в сборочном срезе постоянных тестов было 0. Позже пользователь отправил ветку и принял [PR #1](https://github.com/yergaliuly/QuorumLab/pull/1); 9 ноября подтверждён [CI 42643809327](https://github.com/yergaliuly/QuorumLab/actions/runs/42643809327), оба jobs успешны. Выполнены fetch, fast-forward main и удаление уже merged локальной ветки. Удалённая старая ветка не удалялась. WSL build из `/mnt/c` не закрывает Linux durability gate для M1.

### Контракты и scheduler, 9 ноября

По прямому запросу создана одна ветка `feat/m0-core-contracts`. План — [2026-11-09-m0-core-contracts](superpowers/plans/2026-11-09-m0-core-contracts.md); решения — [ADR-002](adr/0002-core-events-and-virtual-time.md). Новых библиотек нет: Java 21, существующие Gradle/JUnit. Работа выполнена одним агентом.

Core теперь содержит `RaftCore.step`, sealed RaftEvent/Effect/RaftRpc, immutable NodeId/OperationId/HardState и TimerKind. Порты — Storage, Transport, MonotonicClock, RandomSource. Поддержан только начальный словарь голосования, сохранения метаданных и таймеров. Persist ID различает incarnation/sequence; runtime должен проверять ожидаемую операцию и текущее состояние перед зависимым ответом. Сами storage/runtime и реализация RaftCore отсутствуют.

Scheduler использует JDK PriorityQueue: сначала deadline в наносекундах, затем монотонный insertionOrder. Добавление не двигает время; извлечение одного события двигает его до deadline. Время начинается с 0. Равновременные события идут FIFO; отрицательное/прошлое время, null и overflow отвергаются до изменения состояния. Нет sleep, потока, callbacks, сети, диска или полной replay/fault-инфраструктуры.

Проверки: сначала RED — 32 из 36 core-случаев обнаружили отсутствующую валидацию, все 8 scheduler-тестов обнаружили временные заглушки. После реализации Windows и WSL `clean test build` прошли: 36 core + 8 scheduler, failures/errors/skipped = 0. Проверены runtimeClasspath (core без зависимостей, simulator только core) и фактические XML-отчёты. Это 44 тестовых случая в двух классах, включая параметризованные проверки. Ошибок готового алгоритма не обнаружено: его пока нет; RED был запланированной проверкой тестов до реализации.

Непроверенные границы: реальные выборы, persist-before-response, исполнение защиты от stale completion, restart, сеть/диск, полные T-01…T-18 и seeded RNG. Одинаковые входы дают одинаковую очередь, но это ещё не полная воспроизводимость распределённой системы. Архитектурное правило добавлено следующим срезом ниже.

После пользовательского push подтверждены [PR #2](https://github.com/yergaliuly/QuorumLab/pull/2), merge `4a34a3f`, [PR CI](https://github.com/yergaliuly/QuorumLab/actions/runs/42648502160) и [main CI](https://github.com/yergaliuly/QuorumLab/actions/runs/42649004223). В обоих runs оба jobs и шаг `Build and test all Java modules` завершились успешно. Merge не изменил дерево исходников относительно проверенного `cea2186`, поэтому повторный локальный build не запускался. После временного отказа GitHub-коннектора окончательный статус main подтверждён публичным GitHub REST API через PowerShell; сбоя сборки не было.

### Архитектурные правила и WSL, 9 ноября

План — [2026-11-09-m0-guardrails](superpowers/plans/2026-11-09-m0-guardrails.md). ADR-001 сохраняет существующий scope, линейризуемый API baseline и модель отказов; O-04…O-12 остаются явно отложенными по этапам. ArchUnit 1.5.1 добавлен только к тестам core, используется обычный JUnit 5 без нового engine. Gradle verifyCoreClasspath запрещает compile/runtime dependencies, четыре правила импортируют все production classes core и запрещают внешние типы, I/O, wall clock, concurrency и скрытый RNG. Test fixtures не исполняют свои опасные методы, только анализируются.

Проверки RED: 11 запрещённых fixtures сначала не обнаруживались; затем правила обнаружили все. Временный main-класс вне пакета core с `System::nanoTime` сделал обычный root test красным. Отдельные compileOnly/runtimeOnly probes показали отказ даже для неиспользуемой JUnit dependency. Production probe удалён; init script и логи остались только в игнорируемом tmp и не подключаются обычным build.

Windows clean/test/build прошёл, 60 случаев без failures/errors/skips. Скрипт `scripts/test-wsl.sh` создал из текущего checkout отдельный source snapshot на ext4, без `.git`/tmp/старых build outputs, и отдельный будущий data-dir. Попытка выбрать `/mnt/c` отвергнута по фактическому FSTYPE=9p. Первый Linux build переиспользовал часть cache; скрипт изменён на `--no-build-cache`, после чего выполнен свежий успешный прогон всех 60 случаев. Скачанные зависимости по-прежнему кэшируются.

Финальное свидетельство: `/home/amateru/quorumlab-lab/runs/run-XGIWiigS/`, source SHA-256 manifest проверен, XML-отчёты показывают ноль ошибок/пропусков и новый запуск всех четырёх test suites. В environment.txt указан исходный HEAD 4a34a3f и dirty status, поэтому проверенный код определяется manifest, а не приписывается старому коммиту. После этого обновлялась только документация. Это подготовка Linux-стенда, не проверка power loss или WAL durability.

### Закрытие M0 и начало M1, 15 ноября

Пользователь принял [PR #3](https://github.com/yergaliuly/QuorumLab/pull/3). Проверены [PR CI](https://github.com/yergaliuly/QuorumLab/actions/runs/42657904435) и [main CI](https://github.com/yergaliuly/QuorumLab/actions/runs/43712610759): оба jobs и build/test steps успешны, main run completed/success. Merge 9d16be8 не изменил дерево относительно 27eba87. M0 gate закрыт; новую локальную сборку только ради merge не повторяли.

Для M1 выполнен узкий разбор существующего WAL-направления через brainstorming Superpowers и [план QL-005](superpowers/plans/2026-11-15-m1-wal-codec.md). Общая оболочка уже задана ТЗ; конкретные wire IDs, big-endian, 1 MiB limit и payload schemas зафиксированы как решения реализации в [дизайне v1](superpowers/specs/2026-11-15-wal-codec-design.md). Сравнены opaque payload-first и typed codec; выбран typed codec для четырёх операций с проверкой полей, без новых внешних библиотек. Это не повторное согласование стека и не изменение исходного объёма v1.

Реализованы WalRecord (SetHardState, AppendEntry, TruncateSuffix, SetCommitIndex), WalCodec и WalFormatException. CRC32C покрывает header+payload, decode не потребляет вход при incomplete/error, UTF-8 строгий, command bytes защищены копиями. SET_HARD_STATE содержит term/vote, commit — отдельная операция; будущий Storage должен подтвердить нужный persist batch целиком. Codec не исполняет replay, не обрезает tail и не знает durable checkpoint.

RED: до реализации 69 новых случаев падали на заглушках/невалидируемых records/mutable arrays. GREEN: новый набор прошёл, затем полный Windows и свежий WSL/ext4 build — 129 случаев без failures/errors/skips. Шесть golden vectors независимы от codec/JDK CRC, один тест дополнительно выполняет 200 generated roundtrips. Это 129 JUnit-случаев, не 329. Storage runtimeClasspath — только core, архитектурные guards core прошли.

Linux-свидетельство `/home/amateru/quorumlab-lab/runs/run-3rvmZSXH/`: новый прогон всех шести suites без build cache, source.sha256 проверен, `.git`/tmp не скопированы. HEAD снимка 9d16be8 + незакоммиченный срез, точный код определён manifest. После прогона менялась документация. Файловая durability и T-12/T-13/T-17 ещё не проверялись; нового CI нет до пользовательского push.

## Следующие шаги

Активная цель — полная v1, без остановки на M4. Ассистент выполняет commit/push/PR M4, ждёт CI exact head, делает merge и проверяет main. Затем M5: versioned gRPC/Protobuf peers, HTTP client/server, serialized runtime, identity/bounded queues/status/metrics, три JVM и Docker Compose. Дальнейшие gates M6–M9 в [EXECUTION_LEDGER](EXECUTION_LEDGER.md); отмечать только фактические проверки.

## Договорённости по объёму

Опорный замысел из файлов: одна группа, три узла, линейризуемые KV-операции, WAL и snapshots, клиентская дедупликация, чистое ядро и общий алгоритм для симулятора/реального runtime. Dashboard — после M4–M8. Оптимизация ReadIndex — последующее отдельное решение, стартовый GET идёт через Raft-log.

Срок 12–20 недель в ТЗ — ориентир автора, не согласованный календарный план. Выбраны Gradle 9.9.0/JUnit 5.14.4/Java 21/ArchUnit 1.5.1 и WSL Ubuntu/ext4-стенд. Методика M1 crash/durability описана ADR-003: модель диска плюс реальные filesystem/process tests. Лицензия и HTTP-adapter ещё не выбраны.

## Проверки подготовки

Проверено 2026-11-06: обе копии совпадают с исходниками по SHA-256; в документации присутствуют 10 этапов, 12 задач, 15 FR, 10 NFR, 10 S, 3 L и 18 T. Все 13 локальных Markdown-ссылок разрешаются; 9 файлов читаются как UTF-8, кодовые блоки сбалансированы. Каталог `.git` и файлы приложения не создавались. Это проверка полноты фиксации, не проверка работающей распределённой системы.

## Журнал

| Дата | Результат | Следующий шаг |
|---|---|---|
| 2026-11-06 | Изучены оба материала, сохранены исходники и проектная память; реализация не начиналась | При следующем запросе — согласование недостающих решений M0 и план фундамента |
| 2026-11-06 | По прямому запросу закреплены запрет computer use и учебный формат с самостоятельной практикой пользователя | Начать M0 с объяснения цели первого шага и инструкций пользователю |
| 2026-11-07 | Пользователь начал M0 в учебном формате; первый шаг — самостоятельная проверка Java/JDK и Git | Получить и разобрать вывод трёх команд; затем определить необходимую настройку окружения |
| 2026-11-07 | Пользователь подтвердил Java 21/Git и расширения VS Code, создал GitHub; connector подтвердил пустой публичный репозиторий | Самостоятельные git init/remote add и разбор status/remote -v |
| 2026-11-07 | Пользователь поручил ассистенту код, тесты, проверки и локальный Git, оставив push себе; выполнены init main и настройка origin, результат проверен | Подготовить первый локальный коммит документации; объяснить PR для одиночной разработки |
| 2026-11-07 | Подготовлен стартовый коммит документации, `.gitignore` и `.gitattributes`; локальный автор исправлен, HTTPS-аккаунт yergaliuly и право push проверены | Пользователь выполняет `git push -u origin main`; затем продолжаем M0 |
| 2026-11-07 | Push `f502b72` подтверждён через GitHub API; закреплён запрет префикса codex; создана ветка feat/m0-foundation; проверена Java 21 | Уточнить дизайн первого среза M0, затем создать воспроизводимую Gradle-сборку |
| 2026-11-07 | Настроены Wrapper, десять Java-модулей, Java 21/JUnit и CI; Windows/WSL сборки и временный JUnit probe прошли; actionlint прошёл | Пользовательский push ветки и фактический CI; затем контракты ядра и scheduler |
| 2026-11-09 | Пользователь принял PR #1; подтверждены merge 3a0b5ee и успешный CI Ubuntu/Windows; локальный main обновлён. Согласовано объединять связные изменения в одной ветке/PR | Контракты ядра, простой scheduler и тесты одной задачей |
| 2026-11-09 | В feat/m0-core-contracts реализованы начальные DTO/порты и scheduler; 44 случая проходят Windows/WSL; ADR-002 и учебное объяснение записаны | Пользовательский push и CI; затем ADR-001 и архитектурные правила M0 |
| 2026-11-09 | Пользователь принял PR #2; PR/main CI прошли Ubuntu/Windows на cea2186/4a34a3f. Локальный main обновлён, merged локальная ветка удалена; статус и границы M0 уточнены | Следующий единый срез: ADR-001, архитектурные проверки и выбор Linux-стенда перед M1 |
| 2026-11-09 | По прямому запросу в chore/m0-architecture-guardrails оформлен ADR-001, добавлены Gradle/ArchUnit guards и скрипт WSL/ext4-стенда; 60 случаев проходят Windows и свежий Linux-прогон | Пользовательский push/PR, новый CI и завершение M0; далее O-04/WAL codec M1 |
| 2026-11-15 | Пользователь принял PR #3; CI PR/main на Ubuntu/Windows подтверждён, main обновлён до 9d16be8. M0 gate закрыт | По запросу пользователя начат M1 |
| 2026-11-15 | В feat/m1-wal-codec реализован QL-005: формат, четыре операции, CRC32C codec; 69 новых/129 общих случаев проходят Windows и WSL/ext4 | Пользовательский push/CI; затем persist batch, checkpoint и recovery QL-006 |
| 2026-11-15 | Подтверждён push d49e521 и открытый PR #4; PR CI 43715288132 completed/success, оба jobs и build/test steps успешны. Push CI тоже прошёл оба jobs | Пользовательский merge PR #4; затем дизайн и реализация QL-006. Новая реализация этим запросом не начиналась |

### Файловый WAL, 15 ноября

Пользователь принял PR #4; проверены merge d00dcd7 и оба успешных jobs main CI 43715944608. Main обновлён без изменения исходников кодека, создана одна ветка feat/m1-durable-wal. Реализованы FileWal/NioWalIo, immutable WalState с replay validation, WalMetadata header/checkpoint, WalStorage bridge и fault model. План — [QL-006](superpowers/plans/2026-11-15-m1-durable-wal.md), архитектура — ADR-003; новых зависимостей нет. Работа выполнена одним агентом.

18 state/metadata и 43 protocol/bridge tests прошли RED → GREEN. Первый Linux run нашёл lock bug (закрытие второго дескриптора снимало OS lock первого) и неправильный test data location (/tmp=tmpfs). Исправлены предварительным JVM registry и java.io.tmpdir внутри build; regression включает отдельную JVM и проверку filesystem.

Финальные clean test build: Windows — 190 выполненных + 8 skipped Linux methods, WSL/ext4 — 212 выполненных, failures/errors/skipped=0. Свидетельство run-aBKvD37K: все 11 suites запускались без build cache, test data на ext4, 15 JVM halt boundaries и реальный ENOSPC через /dev/full. 100 seeded history steps внутри одного теста совпали с reference. Код после этого прогона не менялся, дополнена документация. Предупреждение Gradle о старом registering-синтаксисе в существующем quorum-core/build.gradle.kts остаётся техническим долгом перед Gradle 10, сборку не ломает.

Локальный M1 gate выполнен. Новый remote CI ещё не запускался; пользователь делает push. Следующий содержательный этап после CI/merge — M2. Нет доказательства hardware power loss, реализации Raft/RPC ordering/трёхузлового runtime, snapshot или segment rotation.

### M2: выборы лидера, 15 ноября

По запросу пользователя проверен merge PR #5 eabf1b3 и CI PR 43718265515/main 43718416419: completed/success, Ubuntu/Windows jobs success. Дерево merge совпало с проверенным cd826e1; main fast-forward, создана одна ветка feat/m2-leader-election. M1 закрыт. M2 выполнялся одним агентом по [плану](superpowers/plans/2026-11-15-m2-leader-election.md), детали в ADR-004.

ElectionCore реализует роли, RequestVote/log freshness, membership, term/self-vote до RequestVote, vote до granted response, Set голосов, step-down, timer IDs и FAILED. Current/durable metadata разделены; higher-term event не ждёт I/O для step-down, но следующий persist и dependent send ждут matching completion. Временный Heartbeat election-only, не AppendEntries/quorum proof. SeededRandomSource и ElectionSimulation исполняют effects через M0 scheduler; persistent metadata, write/completion delay, crash outcomes, isolate/heal/restart и trace. quorum-integration впервые содержит Java tests с test-only dependencies core/storage.

26 core и 14 simulator cases прошли RED → GREEN; дополнительных непредвиденных ошибок не обнаружено. Полный Windows build: 230 executed + 12 Linux methods skipped, 0 failures/errors. Fresh WSL run-WVW1bqw8: 256/256, 0 failures/errors/skips, без build cache; storage и integration test data подтверждены как ext4. Включены 100 seeded fault trials, repeatable trace и 4 настоящих WAL integration tests. Core architecture/classpath guards прошли. После прогона менялась только документация.

Локальный gate M2 выполнен; remote CI этого среза ещё не было. Push выполняет пользователь. Следующий этап после его CI/merge — M3 (полноценный AppendEntries, replication/commit/apply), не real network M5. Старое предупреждение Gradle registering перед Gradle 10 остаётся без изменений.

### Закрытие M2 и локальный M3, 15 ноября

Проверены [PR #6](https://github.com/yergaliuly/QuorumLab/pull/6), [PR CI](https://github.com/yergaliuly/QuorumLab/actions/runs/43721366893) и [main CI](https://github.com/yergaliuly/QuorumLab/actions/runs/43721479610): оба jobs Ubuntu/Windows success. Main fast-forward до merge 6e05e41; одна новая ветка feat/m3-log-replication. Push не выполнялся.

Расширены существующие алгоритм/стенд до RaftNode/RaftSimulation; сохранены 26 M2 core и 14 M2 simulation cases. AppendEntries заменил временный heartbeat. Добавлены immutable LogEntry/RaftState, atomic PersistBatch и bridge FileWal, progress/request correlation, NO_OP/current-term commit, durable commit-before-apply, явные admission outcomes и ordered replay. Никакой реальной сети или KV пока нет. [План](superpowers/plans/2026-11-15-m3-log-replication.md) и [дизайн](superpowers/specs/2026-11-15-log-replication-design.md).

Проверки: 4 новых contract + 16 core + 6 simulator + 5 Linux integration = 31 новый JUnit case. Два seeded smoke tests (старый election и новый replication) выполняют по 100 trials внутри отдельных cases. Figure 8 адаптирован к трём voters. При временном отключении current-term guard unit и simulation tests оба упали: expected commit=0, actual=2. Guard восстановлен до финальных сборок.

Реальная ошибка разработки: helper seed в новом integration test не объявил IOException от FileWal.persist; компилятор остановил сборку. Добавлено throws IOException; итоговый integration compile и все 9 Linux integration tests прошли. Других непредвиденных failures алгоритма в этих прогонах не было.

Windows clean test build SUCCESS: XML 273 registered / 256 non-skipped / 17 skipped, failures/errors=0; финальный build использовал 7 FROM-CACHE tasks (ранее проверенные результаты). WSL scripts/test-wsl.sh: свежий ext4 snapshot `/home/amateru/quorumlab-lab/runs/run-AIH1CRxD/`, 287/287 cases, failures/errors/skipped=0, 33 tasks (22 executed, 11 up-to-date), без build cache. XML storage/integration подтверждает ext4 и module build/tmp/test-files. Source HEAD 6e05e41 + dirty M3; точный код определяется source.sha256. После сборок менялась только документация. Manifest/ссылки проверяются перед локальным коммитом.

Финальная сверка: 104 файла Linux manifest целы, 69 исполняемых/config files совпали с Windows checkout, 131 локальная Markdown-ссылка разрешается; исходные TECHNICAL_SPECIFICATION и PROJECT_CONTEXT.original не менялись. Работа выполнена одним агентом, без computer use.

Границы: 3 in-process cores с тремя настоящими WAL проверены, но не 3 отдельных node processes. Consumer пока собирает committed entries, не исполняет KV. Snapshots, client success/dedup/linearizability и hardware power loss остаются будущими gates. Существующее предупреждение Gradle о delegated task syntax для Gradle 10 не связано с M3.

### M4 local gate, 1 декабря 2026

Введены quorum-kv (Bytes/commands/codec/state machine/image), quorum-client (session/retry/transport port), quorum-checker (independent bounded history search), KvSimulation и real-WAL KV recovery tests. Дисковый формат WAL и pure RaftCore не менялись. [План](superpowers/plans/2026-12-01-m4-kv-client.md), [дизайн](superpowers/specs/2026-12-01-kv-client-design.md).

Новые cases: KV 18 (включая одну jqwik property с 500 trials), client 8, checker 9, simulation 11 (один case включает 30 failover histories), integration 2. Всего новых 48, Linux 335/335. Windows clean test build --no-build-cache: 42 tasks executed, XML 321 registered / 302 non-skipped / 19 skipped. Fresh WSL run-KyofCJpe: 42 tasks (31 executed, 11 up-to-date), без cache, 25 suites, failures/errors/skipped=0; storage/integration temp files на ext4.

RED на отсутствии новых API → GREEN. Отрицательный image-validation test выявил допустимость невозможного cached success с revision=0/read value; проверка Session усилена, тест прошёл. Намеренный dedup mutation probe дал две ошибки: repeated PUT revision=3 вместо 1 и repeated CAS OK вместо прежнего CAS_MISMATCH. Исходный guard восстановлен до финальных сборок. После сборки менялась только документация; manifest и source links сверяются перед commit.

Лицензия MIT выбрана пользователем и добавлена. Новое разрешение push/PR/merge записано в AGENTS.md. CI M4 и real HTTP/gRPC/process tests ещё впереди; внутренний checker не заменяет Porcupine и не доказывает все возможные histories. Goal остаётся active до остальных gates.

### M4 remote / M5 local gate, 1 декабря 2026

M4 принят PR #8, merge 3173d82, CI PR/push/main прошли. M5 теперь реализует настоящий node distribution, Protobuf/gRPC, HTTP/SDK, bounded serialized runtime, durable identity/config compatibility, structured logs и metrics. Core/WAL record formats не менялись. [План](superpowers/plans/2026-12-01-m5-real-cluster.md), [разбор](REAL_CLUSTER.md), [запуск](RUNNING.md).

Local final: Windows 342 registered / 318 non-skipped / 24 Linux skips, 34 suites, 60 executed tasks; WSL ext4 run-zNumkfzU 356/356, 34 suites, 49 executed/11 up-to-date; оба без build cache, failures/errors=0. Отдельный Docker gate 1/1 прошёл на image 5b9a6971dbee. Compose smoke подтвердил localhost bindings, non-root UID, ext4 volumes, API/dedup и полный graceful restart. Ошибка checkpoint write дала FAILED без success, оставшаяся пара работала. Slow request body закрыт за 5.789s в фактической container JVM.

Реальные исправления: whole-body HTTP deadline, Docker bridge вместо internal без host mapping, постоянная semantics/membership compatibility. После final builds меняется только документация; source manifest и links сверяются перед commit. M5 ждёт remote CI/merge. Затем M6: snapshot format/store/manifest, log compaction/rotation, InstallSnapshot и crash matrix. Полная v1 ещё не закончена; цель остаётся active.

Пройдено M7: фазы disk write/force/publication/completion, seeded network/drop/duplicate/reorder, FIFO pause и incarnation, полный canonical trace/base64, fingerprint actual classes, exact replay, unknown client history, MATCH vs PASS, exhaustive jqwik и учёт фактически выполненных seeds. Подробности и реальные ошибки — [CHAOS_LAB](CHAOS_LAB.md). Local gates закрыты; до merge M7 завершённым не считать.
