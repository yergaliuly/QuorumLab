# Методика измерений M8

Нагрузку создаёт `quorum-bench` на Java21 через настоящий HTTP `KvClient`. Каждый cell получает свежие три JVM/volumes/private network. `ProxiedCluster` общий с integration tests; порты API/control доступны только localhost. Snapshot threshold10000 entries и16MiB bytes, maxSessions1000, heartbeat75ms/election800–1600ms/request1500ms, heap каждой node64–256MiB. Точные configs и Docker image IDs сохраняются для каждого запуска.

Матрица full: concurrency1/8/32/64 × value128B/1KiB/64KiB × GET0/50/95% × none/leader-failure =72cells. Значения GET% — вероятность выбора команды, не обещание точного отношения завершений. На16 общих ключах `key-0`…`key-15` сначала выполняется setup, затем warmup, затем измерение. Каждый клиент имеет отдельный SDK/session и seededRandom; значение фиксировано для клиента. Workload seed не делает реальное расписание потоков детерминированным.

По умолчанию warmup2s, измерение5s; эти короткие локальные окна подходят для сравнения условий этого стенда, не для универсального capacity claim. Для более долгого запуска используются `QUORUMLAB_WARMUP_MS`/`QUORUMLAB_DURATION_MS`. В fault-cell лидер отключается примерно на середине измерения. Время команды kill, наблюдаемого нового лидера и первого подтверждённого ответа от оставшегося узла записываются отдельно. Это наблюдения конкретного прогона, не bounded election guarantee.

HTTP attempt ограничен2s, logical operation budget8s. Retry использует тот же UUID/sequence/canonical bytes через `KvClient`. После неизвестного исхода клиент не начинает новую mutation. Полная история включает setup/warmup и операции с неизвестным исходом; иначе внешний checker начинал бы с неверного пустого состояния. Porcupine получает отдельный5s бюджет. `Unknown`/ошибка checker не считаются COMPLETE.

## Что означают числа

- Throughput: только успешные GET/PUT, **ответы которых пришли внутри измеряемого окна**, делённые на длительность окна. Ошибки/unknown/retries не становятся успешными записями. GET KEY_NOT_FOUND — корректно выполненное чтение.
- Median/p95/p99: nearest-rank по успешным logical calls, начатым в окне. Поздние ответы после конца окна входят в latency и отдельно в `drainedSuccesses`; они исключены из throughput. Так медленные запросы не исчезают из хвоста распределения.
- `operations.csv`: все setup/warmup/measure calls, monotonic start/end/latency, attempts, outcome/code/revision и последний endpoint. История JSON отдельно задаёт уникальные логические invocation/response positions; неизвестный исход остаётся открытым.
- `metrics.jsonl`: фактические status observations примерно каждые200ms. Недоступный узел остаётся строкой с error, не пропадает. CPU — накопленное process CPU time;100% соответствует одному ядру. RSS — Linux VmRSS, не только Java heap. `sumMaxRssBytes` — сумма максимумов отдельных узлов, не одномоментный пик всего стенда.
- WAL bytes — возвращённые NIO read/write bytes для WAL/checkpoint. Не включены snapshot/manifest/identity, filesystem metadata и физические записи SSD. RPC bytes — сериализованные protobuf attempts/accepted payload, не HTTP/2/TCP framing/retransmissions. Bytes/op указывает именно этот слой.
- File force/directory force/persist имеют отдельные cumulative histograms с64 power-of-two buckets. `p95UpperBoundNanos` — верхняя граница соответствующего bucket, **не точный p95**. Latency запросов рассчитывается по исходным отдельным samples и не имеет этого округления.
- Metrics deltas взяты из samples: после kill последние миллисекунды счётчиков погибшего узла могут отсутствовать. Полные raw observations позволяют видеть это ограничение.

## Воспроизведение

1. В Windows checkout выполнить `wsl … bash scripts/test-wsl.sh` по [RUNNING](RUNNING.md). Перейти в напечатанный свежий ext4 `source` snapshot, доступный Docker user/root.
2. Обеспечить Go toolchain из `scripts/setup-validation-go.sh` либо задать `QUORUMLAB_GO` на проверенный Go1.27.4.
3. Выполнить `bash scripts/benchmark-wsl.sh /absolute/new/output full`. Script проверяет source SHA и ext4, собирает node/driver, запускает72cell. Для проверки wiring есть `smoke`, `fault-smoke`; `target` =32clients/1KiB/0%GET/no-fault.
4. Выполнить `python3 scripts/verify-bench.py /absolute/new/output`: независимый пересчёт из CSV/history, проверка percentiles/counts/матрицы/внешних verdicts и SHA всех artifacts.
5. Negative regression: `bash scripts/test-bench-failure.sh /absolute/new/negative-output`. Намеренно failing checker должен оставить INCOMPLETE+cause+raw data+checksums.

Для продолжения остановленной матрицы есть `full-from-N` (offset0…71) в **новом** output. Это отдельный прогон оставшихся combinations; исходный INCOMPLETE сохраняется. `python3 scripts/combine-bench.py NEW_AGGREGATE CHECKER ORIGINAL_RUN SUFFIX_RUN` проверяет raw data обоих источников, требует72 уникальных комбинации с одинаковыми warmup/duration/seed/runtime images, копирует данные в переносимый aggregate и заново проверяет каждую исходную историю. `measurement.json` сохраняется до checker, без неподтверждённого verdict.

После объединения `python3 scripts/verify-bench.py NEW_AGGREGATE` независимо проверяет все copied raw rows/metrics, hashes, источник каждой части и повторные verdicts. В `combine-bench.py` можно передать больше двух fragments; пропущенная или повторная комбинация вызывает ошибку.

Отдельное профилирование target: `bash scripts/profile-bench.sh /absolute/new/profile-output`. JFR встроен в JVM и записывает фактические stack samples, FileForce и другие события. Instrumented image сохраняет heap64–256MiB и добавляет20s recording со старта каждой node; workload имеет5s warmup/40s measurement. Профиль включает setup/warmup и начало измерения. Его latency не смешивается с72 baseline cells. Оригинальные `.jfr`, извлечённые события и точные image/options сохраняются вместе с результатом.

Runner не перезаписывает существующий output. Manifest содержит параметры, source manifest SHA, checker SHA, JVM/OS, CPU/memory/storage observations и node image IDs. `RUNNING` — промежуточный статус; `COMPLETE` возможен только для всех запрошенных cells с checkerOk. Прерывание процесса извне может оставить RUNNING, которое также не считается завершением.

## Результаты1 декабря2026

Выполнены72/72 комбинации:22958 операций полной истории, все72 повторные Porcupine checks — Ok. Python независимо проверил hashes и пересчитал CSV/metrics. Четыре неизвестных исхода сохранены в истории, не считаются успешными. [Матрица CSV](evidence/m8/benchmarks/matrix.csv), [summary/provenance](evidence/m8/README.md).

Стенд: AMD Ryzen7 7745HX,8 cores/16 threads,32GB RAM, SSD CT1000P3PSSD8, Windows+WSL2 Ubuntu/ext4/Docker. Все три node и driver работают на одном физическом компьютере. Nodes Temurin21.0.13.1, driver21.0.12.1. Heap64–256MiB на node, force policy не ослаблена.

| Target32 clients/1KiB/0%GET/no faults | writes/s | median,ms | p95,ms | p99,ms | retries | unknown |
|---|---:|---:|---:|---:|---:|---:|
| Baseline,2s warmup/5s measure |47,2 |239,94 |2476,16 |3566,70 |5949 |0 |
| Повтор,те же настройки |46,0 |323,87 |2460,35 |3693,16 |5985 |0 |
| Отдельный JFR run,5s/40s |49,475 |316,06 |2308,04 |3774,94 |43428 |1 |

Ориентиры100writes/s и p95≤200ms **не достигнуты**. Profile row не усредняется с baseline: JVM flags и длительность отличаются.

Baseline target: sampled CPU163,4% одного core суммарно по трём node; сумма node RSS maxima619323392bytes. WAL/checkpoint3625,61bytes/window-success, protobuf payload attempts3370,19bytes/window-success; scopes ограничены выше. File force p95 bucket upper bound4,19ms, directory force4,19ms, полный WAL persist16,78ms. Эти интервалы — округлённые bucket bounds, не точные распределения всех syscalls.

JFR записал409 ExecutionSamples и50 FileForce events длительнее10ms по WAL, checkpoint.tmp и directory; самый долгий37,49ms. Наибольшая записанная GC pause9,80ms. Samples содержат HTTP JSON/response, gRPC, hashing/codec и Raft state code; одного доминирующего CPU метода в коротком профиле нет. Запись включает startup/warmup/раннюю часть measurement, поэтому эти числа нельзя вычитать из общей client latency как разложение одного запроса.

**Вывод из кода и измерений:** текущий core принимает новую proposal только при отсутствии pending persist/snapshot и совпадении current/durable HardState; сохраняет каждую принятую запись отдельно. При32–64 клиентах это создаёт конкуренцию за admission и множество retries; каждая попытка снова проходит HTTP/codec/routing. Большая client latency включает эти повторы и последовательные durability barriers, а не только один force. Точный вклад BUSY против NOT_LEADER в этом driver не разделён. Кандидаты для будущего улучшения — bounded batching/group commit, backoff и маршрутизация leader hints; это отдельная работа с повторной safety-проверкой, не скрытая оптимизация результатов v1.

При разработке реально найдены и исправлены ошибки runner: checker AssertionError оставлялRUNNING; endpoint послеkill терял port mapping; checker failure терял точное измерительное окно; последний cell мог превысить campaign budget незамеченно. Все имеют проверки. Три сохранённые истории раскрыли стоимость поиска checker: full-value comparisons, пропуск необходимых mutation revisions и неправильный выбор места для старых GET. Exact interning и необходимые ordering constraints устранили эти timeout regressions без изменения input/semantics; old Unknown artifacts сохранены.
