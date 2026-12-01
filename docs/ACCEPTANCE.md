# Матрица приёмки QuorumLab

Основание: [ТЗ v1.0](TECHNICAL_SPECIFICATION.md), разделы2,3 и8. На1 декабря2026 все T01–T18 сопоставлены с фактически выполненными Linux/Docker tests M8; [final audit](evidence/m8/acceptance-final.json). M8 PR12/merge/main CI завершены успешно. M9 showcase и ручная приёмка завершены; [актуальный T01–T18 audit](evidence/m9/release-acceptance.json), [38 требований](evidence/m9/requirements-audit.json), [финальное исправление](evidence/m9/final-fix-gates.json). Remote результаты и публикация — [PR13](https://github.com/yergaliuly/QuorumLab/pull/13) и [релиз1.0.0](https://github.com/yergaliuly/QuorumLab/releases/tag/v1.0.0). Исторические результаты ниже не следует принимать за результаты более поздних этапов.

## Свидетельства M0 build от 7 ноября 2026

- Gradle Wrapper 9.9.0: официальный JAR проверен по SHA-256; ZIP checksum записан в Wrapper properties. Shell-скрипт имеет Git mode 100755.
- Windows: `.\gradlew.bat --no-daemon --console=plain --warning-mode=all clean test build` — успешно, сборка охватывает все десять модулей.
- WSL Ubuntu/Java 21: полный `clean test build` с временным JUnit probe и финальный обычный build без него — успешно; это не проверка storage durability на Linux filesystem.
- Временный JUnit probe: один тест с Java 21 record pattern/switch, JVM feature 21. Намеренное ожидание 22 дало assertion failure; правильное ожидание 21 — PASS на Windows и Linux. Probe не коммитится; в сборочном срезе 7 ноября постоянных тестов продукта было 0.
- `:quorum-core:dependencies --configuration runtimeClasspath` — `No dependencies`. Это наблюдение текущего classpath; архитектурное правило NFR-04 ещё не реализовано.
- Workflow Windows/Linux проверен `actionlint 1.7.12`; Actions закреплены SHA. 9 ноября подтверждён реальный [CI run 42643809327](https://github.com/yergaliuly/QuorumLab/actions/runs/42643809327): Ubuntu/Windows success на merge commit `3a0b5eea479084c783284decd64d2ad0bb8d62c0`, [PR #1](https://github.com/yergaliuly/QuorumLab/pull/1) merged. QL-002 закрыт.

Подробности и ограничения — в [BUILD](BUILD.md); полный M0 остаётся открытым.

## Свидетельства M0 contracts/scheduler от 9 ноября 2026

Проверен исходный код `cea21865dfcd523e6d6a8ac2f1142b6181a5ec6c` ветки `feat/m0-core-contracts`, основанной на `3a0b5ee`. Пользователь отправил код и принял [PR #2](https://github.com/yergaliuly/QuorumLab/pull/2); merge `4a34a3fb196c08518d6f06683ec7ada25fab8f0d` имеет то же дерево файлов.

| Проверка | Фактический результат |
|---|---|
| RED до реализации | CoreContractsTest: 36 случаев, 32 ожидаемых падения на отсутствии валидации. Scheduler: 8/8 ожидаемых падений на временных заглушках. Заглушки заменены реализацией |
| Windows, Java 21 | `gradlew.bat --no-daemon --console=plain --warning-mode=all clean test build`: SUCCESS; 36 core + 8 scheduler, failures/errors/skipped = 0 |
| WSL Ubuntu, Java 21 | `./gradlew --no-daemon --console=plain --warning-mode=all clean test build`: SUCCESS; те же 44 случая, failures/errors/skipped = 0 |
| GitHub PR CI | [Run 42648502160](https://github.com/yergaliuly/QuorumLab/actions/runs/42648502160), head cea2186: Ubuntu/Windows jobs и шаг `Build and test all Java modules` — success |
| GitHub main CI после merge | [Run 42649004223](https://github.com/yergaliuly/QuorumLab/actions/runs/42649004223), head 4a34a3f: completed/success, оба jobs и шаг сборки/тестов — success |
| Core runtimeClasspath | Нет зависимостей; production-код использует только JDK. Автоматический запрет framework/I/O пока не добавлен |
| Simulator runtimeClasspath | Только `project :quorum-core`; новых внешних библиотек нет |

Тесты: [CoreContractsTest](../quorum-core/src/test/java/io/github/yergaliuly/quorumlab/core/CoreContractsTest.java), [DeterministicSchedulerTest](../quorum-simulator/src/test/java/io/github/yergaliuly/quorumlab/simulator/DeterministicSchedulerTest.java). HTML/XML — в `quorum-{core,simulator}/build/reports/tests/test/` и `build/test-results/test/`. Локальные RED/Windows/WSL логи — игнорируемые `tmp/m0-contracts-*.log`, они не входят в репозиторий.

Проверены локальная допустимость DTO, идентичность ID, порядок очереди, FIFO для равного времени, повтор trace, относительные задержки, пустая очередь и отказ при ошибках без изменения состояния. Из этого не следует корректность Raft, persist ordering, реального restart или диска: алгоритма/адаптеров пока нет. FR-12/NFR-05 покрыты только на уровне начального scheduler. S-02, остальные safety-инварианты и T-01…T-18 ещё не запускались. WSL-прогон из `/mnt/c` не является durability-проверкой Linux filesystem.

## Свидетельства M0 guardrails/WSL от 9 ноября 2026

Срез `chore/m0-architecture-guardrails`, коммит `27eba87`, основан на `4a34a3f`. ADR-001 фиксирует scope/consistency/failure model и явно сохраняет отложенные вопросы. 15 ноября пользователь принял [PR #3](https://github.com/yergaliuly/QuorumLab/pull/3), merge `9d16be8a80e0218e2b0553b6b7479473e8dd4d2f` сохранил то же дерево исходников. [PR CI 42657904435](https://github.com/yergaliuly/QuorumLab/actions/runs/42657904435) и [main CI 43712610759](https://github.com/yergaliuly/QuorumLab/actions/runs/43712610759) завершились success: оба jobs и их шаг сборки/тестов успешны. M0 gate закрыт.

| Проверка | Фактический результат |
|---|---|
| Архитектурные fixtures RED → GREEN | Сначала 11 запрещённых примеров не обнаруживались permissive rule (11 падений из 13 случаев). После реализации все 11 обнаруживаются, допустимый пример проходит |
| Production import и method reference | Временный `probe.ForbiddenClockProbe` вне пакета core, содержащий `System::nanoTime`, сделал корневой `test` красным по двум правилам; probe удалён |
| Неиспользуемые зависимости | До verifyCoreClasspath лишняя compileOnly JUnit dependency позволяла тестам пройти; после добавления guard отдельные compileOnly/runtimeOnly probes завершились ожидаемым отказом с именами JAR |
| Windows | `gradlew.bat --no-daemon --console=plain --warning-mode=all clean test build`: SUCCESS; XML — 60 случаев, failures/errors/skipped = 0 |
| WSL/ext4, финальный свежий прогон | `bash scripts/test-wsl.sh`, внутри `clean test build --no-build-cache`: SUCCESS; все 60 случаев выполнены в новом Linux-каталоге, failures/errors/skipped = 0, без FROM-CACHE |
| Filesystem | Ubuntu 26.04.1 LTS, kernel 6.18.33.2-microsoft-standard-WSL2, OpenJDK 21.0.12.1; source snapshot и data-dir — ext4 `/dev/sdd`, mount data=ordered |
| Отрицательный тест стенда | Попытка использовать `/mnt/c/.../tmp` отвергнута: фактический тип 9p, ожидается ext4. Bash syntax check прошёл |
| Снимок исходников | SHA-256 manifest проверен; `.git`, tmp и старый build/cache не скопированы. source HEAD = 4a34a3f с незакоммиченными изменениями; точный состав кода задан manifest |
| Зависимости | verifyCoreClasspath подтверждает пустые production compile/runtime classpaths. Test runtime содержит ArchUnit 1.5.1 и его SLF4J API 2.0.19 вместе с JUnit 5.14.4 |

60 случаев = 36 DTO + 8 scheduler + 4 production architecture rules + 12 проверок самих правил. Классы: [CoreArchitectureTest](../quorum-core/src/test/java/io/github/yergaliuly/quorumlab/core/architecture/CoreArchitectureTest.java), [CoreArchitectureRulesTest](../quorum-core/src/test/java/io/github/yergaliuly/quorumlab/core/architecture/CoreArchitectureRulesTest.java). Проверки включены в обычный test, а значит в существующий CI workflow.

Финальное Linux-свидетельство: `/home/amateru/quorumlab-lab/runs/run-XGIWiigS/`, внутри environment.txt, source.sha256, build.log и source/*/build/test-results/test. Будущий data-dir: `/home/amateru/quorumlab-lab/data`. Первый run-ECdNJ8Yj был успешен, но переиспользовал cache; финальный прогон повторён после отключения build cache в скрипте, чтобы не принимать сохранённые результаты за выполнение на выбранном filesystem. Прогоны не удалялись и содержимое data-dir не перезаписывалось.

Артефакты стенда и локальные tmp/m0-*.log не входят в Git. После прогона изменялась проектная документация; проверенный исполняемый код сохранён без изменений. NFR-04 теперь защищён статическими проверками прямых зависимостей/API, но reflection/native обходы и общий детерминизм произвольного кода этим не доказываются. Готовность ext4-стенда не закрывает WAL recovery/fsync/power-loss гарантии M1.

## Свидетельства M1 WAL codec от 15 ноября 2026

Первый срез M1 — `feat/m1-wal-codec` от `9d16be8`, QL-005, коммит `d49e521005d21d2d606f569432efd4ad3b074222`. [Формат](superpowers/specs/2026-11-15-wal-codec-design.md) определяет record framing и payload; физическая запись/force/checkpoint/replay добавлены следующим срезом ниже. Пользователь принял [PR #4](https://github.com/yergaliuly/QuorumLab/pull/4), merge `d00dcd768f41df0583532853cd985dc7eb5c5b16`; [main CI 43715944608](https://github.com/yergaliuly/QuorumLab/actions/runs/43715944608) прошёл оба jobs Ubuntu/Windows.

| Проверка | Фактический результат |
|---|---|
| RED → GREEN | До реализации 69/69 новых случаев падали на API-заглушках, отсутствии валидации и mutable byte arrays. После реализации все прошли |
| Golden format | 6 фиксированных byte vectors для всех операций, включая отсутствие голоса и NO_OP; CRC рассчитан независимым побитовым Castagnoli-алгоритмом, reference `123456789` → e3069283 |
| Decode boundaries | Все incomplete prefixes шести frames, ненулевая position, ограниченный limit, heap/direct/read-only/sliced buffers, входной little-endian и последовательные records |
| Corruption/validation | Неизвестные version/type, неверные lengths, CRC повреждения header/payload/checksum, невозможные typed payload с правильным CRC, trailing bytes, strict UTF-8 и лимиты |
| Immutable data | Defensive copies command при создании/чтении, equality/hashCode по содержимому; 200 generated roundtrips с фиксированным seed внутри одного JUnit-теста |
| Windows | `gradlew.bat --no-daemon --console=plain --warning-mode=all clean test build` — SUCCESS, XML: 129 случаев, failures/errors/skipped = 0 |
| WSL/ext4 | `bash scripts/test-wsl.sh` → свежий `clean test build --no-build-cache` — SUCCESS, те же 129 случаев, failures/errors/skipped = 0, без FROM-CACHE |
| Classpath | quorum-storage runtimeClasspath содержит только project :quorum-core; новых внешних библиотек нет, архитектурные правила core прошли |
| GitHub CI кодека | [PR run 43715288132](https://github.com/yergaliuly/QuorumLab/actions/runs/43715288132) completed/success на d49e521; Ubuntu/Windows jobs и шаги build/test успешны. [Push run 43715264757](https://github.com/yergaliuly/QuorumLab/actions/runs/43715264757) и main run 43715944608 после merge также прошли оба jobs |

Новые тесты: [WalCodecTest](../quorum-storage/src/test/java/io/github/yergaliuly/quorumlab/storage/wal/WalCodecTest.java) — 57 случаев, [WalRecordTest](../quorum-storage/src/test/java/io/github/yergaliuly/quorumlab/storage/wal/WalRecordTest.java) — 12. Всего с 60 прежними — 129 JUnit-случаев, не 329; generated roundtrips не считаются отдельными JUnit invocation.

Linux-свидетельство: `/home/amateru/quorumlab-lab/runs/run-3rvmZSXH/`, environment.txt, build.log, проверенный source.sha256 и XML всех шести test suites. Source HEAD 9d16be8 с незакоммиченным срезом, точный исполняемый код зафиксирован manifest. `.git` и tmp не скопированы. После прогона обновлялась документация; исполняемый код не менялся. Локальные логи — игнорируемые tmp/m1-*.log.

Это часть проверки versioned disk format (NFR-08), но ещё не WAL recovery или durability. Optional.empty у decoder означает недостаток байтов, а не разрешение обрезать хвост. T-12/T-13/T-17 требуют будущих durable boundary и реального/симулируемого I/O; S-02 и S-08 этим срезом не закрываются.

## Функциональные требования

Последние storage/election-свидетельства приведены в разделах QL-006/M2 в конце документа; таблицы ниже сохраняют трассировку исходного ТЗ.

| ID | Требование | Основные этапы | Свидетельство приёмки |
|---|---|---|---|
| FR-01 | Три фиксированных узла, clusterId/dataDir | M0, M5 | 3 процесса; чужой clusterId отвергается |
| FR-02 | Election и переизбрание | M2, M5 | T-01/T-02/T-03 |
| FR-03 | Replication и conflict repair | M3 | T-07/T-08, log matching assertions |
| FR-04 | PUT | M4–M5 | Подтверждённое значение видно последующему GET |
| FR-05 | Линейризуемый GET | M4–M5, M8 | T-04/T-05/T-11, history checker |
| FR-06 | DELETE и tombstone/revision | M4, M6 | Детерминированное удаление, ABA, snapshot/replay |
| FR-07 | CAS по revision | M4 | Успешный/mismatched/concurrent CAS; T-10 |
| FR-08 | Дедупликация | M4, M6 | T-09/T-10, replay и snapshot результатов |
| FR-09 | WAL recovery | M1, M5 | T-12/T-13/T-17/T-18 |
| FR-10 | Snapshot и compaction | M6 | T-14, durable checkpoint до удаления префикса |
| FR-11 | InstallSnapshot | M6 | T-15 |
| FR-12 | Fault simulator | M0–M3, M7 | Сценарии network/node/disk faults |
| FR-13 | Replay по seed и trace | M7 | T-16, тот же build/config |
| FR-14 | Наблюдаемость | M5, M7, M9 | Role/term/leader/log/commit/applied/RPC/latency/failure |
| FR-15 | Docker deployment | M5, M9 | Воспроизводимый запуск и проверка API |

## Нефункциональные требования

| ID | Требование | Этапы и проверка |
|---|---|---|
| NFR-01 | Safety при рассматриваемых faults | M2–M8: deterministic simulation + независимый checker |
| NFR-02 | Сохранность подтверждённых записей | M1/M5/M6: WAL/snapshot и crash/restart |
| NFR-03 | Нет ложного успеха без quorum | M3–M5/M8: 1/3 active, partitions, stale leader |
| NFR-04 | Core независим от I/O/framework/time | M0+: dependency rules/ArchUnit и simulated runtime |
| NFR-05 | Failure trace воспроизводим в том же build | M0 scheduler, M7 полный replay assertion |
| NFR-06 | Наблюдаемость объясняет election/commit/recovery | M5/M7/M9: метрики, structured logs, traces |
| NFR-07 | PR CI: unit/property/deterministic smoke | M0 skeleton, далее расширение; фактические GitHub checks |
| NFR-08 | Versioned wire/disk formats | M1/M5/M6: несовместимые версии явно отвергаются |
| NFR-09 | Localhost или изолированная сеть | M5/M9: bind/ports/Compose configuration |
| NFR-10 | Воспроизводимая performance methodology | M8: workload, hardware/JVM/fsync manifest и измерения |

## Safety и liveness

| ID | Свойство | Где проверять |
|---|---|---|
| S-01 | Не более одного избранного лидера на term | M2/M7: T-01/T-02 |
| S-02 | Term/vote сохраняются до ответа | M1/M2/M7: persist boundary + restart |
| S-03 | Log matching | M3/M7: prefix comparisons, T-07 |
| S-04 | Leader completeness, включая snapshot | M3/M6/M7: T-03/T-07/T-08/T-15 |
| S-05 | Нет разных применённых команд на одном index | M3–M8: apply assertions |
| S-06 | Majority commit только текущего term | M3/M7: T-08 Figure 8 |
| S-07 | Ordered apply и границы applied/commit/log | M3/M6/M7: assertions с учётом snapshot |
| S-08 | Успех после durable quorum и локального apply | M1/M3–M7: crash/force/response boundaries |
| S-09 | Linearizability по интервалам операций | M4/M8: T-11 и независимые checkers |
| S-10 | Повтор идентичной команды не меняет состояние дважды | M4/M6/M7: T-09/T-10, replay/snapshot |
| L-01 | Лидер появляется при стабильной связи большинства | M2/M5/M7: eventual election после стабилизации |
| L-02 | Команды завершаются со стабильным лидером и большинством | M4/M5/M7: workload после стабилизации |
| L-03 | Отставшая реплика догоняет log/snapshot | M3/M6/M7: catch-up, T-15 |

Liveness проверяется при оговорённых условиях связи/работоспособности. Фиксированное время election при произвольных задержках не обещается.

## Обязательные сценарии

| ID | Сценарий | Ожидаемый результат | Основные этапы |
|---|---|---|---|
| T-01 | Начальная election | После стабилизации один лидер в term | M2 |
| T-02 | Split vote | Нет двух избранных лидеров одного term | M2 |
| T-03 | Лидер отключён после успешного PUT | Новый лидер сохраняет PUT | M3–M5 |
| T-04 | Старый лидер изолирован в меньшинстве | Не подтверждает PUT/линейризуемый GET | M4–M5 |
| T-05 | Два узла недоступны | Нет нового успешного KV-запроса без quorum | M4–M5 |
| T-06 | Лидер умер до quorum commit | Нет ложного успеха; неизвестный исход/ошибка | M3–M5 |
| T-07 | Старый лидер с конфликтующим suffix | Исправляется только неподтверждённый suffix | M3, M5 |
| T-08 | Raft Figure 8 | Нет неправильного commit старого term | M3 |
| T-09 | Crash после quorum, до ответа | Retry того же запроса не изменяет состояние повторно | M4, M6–M7 |
| T-10 | Повторный CAS с тем же ID | Возвращается сохранённый результат | M4, M6 |
| T-11 | Concurrent PUT и GET | История линейризуема с учётом invocation/completion | M4, M8 |
| T-12 | Partial WAL tail | Recovery по policy без выдуманных записей | M1, M7 |
| T-13 | Corrupt WAL middle | Startup FAIL_CLOSED с диагностикой | M1, M7 |
| T-14 | Crash до/после snapshot rename | Последнее durable состояние восстанавливается | M6–M7 |
| T-15 | Сильно отставший follower | Catch-up через InstallSnapshot | M6 |
| T-16 | Повтор trace на фиксированном build | Те же события и результат checker | M7 |
| T-17 | ENOSPC | Нет успеха на недолговечных данных, есть диагностика | M1, M5, M7 |
| T-18 | Restart всех трёх узлов | Все подтверждённые записи сохранены | M5–M8 |

Привязка к раннему этапу означает появление проверки, а не отмену повторного выполнения после существенного изменения реализации.

### Дополнительные фактические свидетельства M8 Task2

Fresh ext4 `run-Cyvo6FLJ`:506/506 обычных tests, Docker5/5, external2/2, failures/errors/skips0. [Raw histories, configs, faults, logs/status, environment/source manifest](evidence/m8/network/README.md). Это срез до runtime metrics; итоговый M8 gate ещё открыт.

| Сценарии | Реально выполненное свидетельство |
|---|---|
| T-04/T-07/T-11 | `NetworkFaultIntegrationTest.minorityCannotConfirmReadsOrWritesAndOldSuffixIsRepaired`: minority PUT/GET Retry, majority commit, rejoin old suffix, concurrent clients; Porcupine11opsOk |
| T-09/T-10 | `lostCasResponseAndLeaderCrashStillReturnOriginalCachedSuccess`: downstream client response потерян после реального CAS, значение видно; kill leader; повтор вернул прежнийOK/revision; Porcupine4opsOk |
| T-15/T-18 | `directedLossAndDelayRecoverThenLaggingNodeInstallsSnapshotAndAllRestart`: actual proxy controls/RPC failure, snapshotInstalledCount>0, all-node restart и cached response; Porcupine21opsOk |
| T-17 | `DiskFullIntegrationTest.realEnospcFailsClosedAndHealthyMajorityContinues`: actual2MiBtmpfs filled, dd No space left on device, nodeFAILED/walFailures>0/no success, majority progress; Porcupine4opsOk. tmpfs не является durability-свидетельством |

Все T01–T18 и новые metrics/benchmark/coverage повторно сверяются при финальном закрытии M8.

## Уровни и целевые gates

| Уровень | Когда | Цель из ТЗ |
|---|---|---|
| Unit | Каждый commit | Transitions, append/commit, KV/dedup, WAL codec/recovery, snapshots |
| Property/model | Каждый PR | jqwik; независимые модели и invariants |
| Deterministic smoke | Каждый PR | 100 быстрых seeds + 10 regression traces после развития suite |
| Nightly | Отдельный вычислительный бюджет | Не менее 10 000 seeds, фактический счётчик и отчёт |
| Real process | PR/release по составу suite | Три JVM, реальные I/O, recovery и faults |
| Performance | Release | Воспроизводимые нагрузки и profiling |

CI также включает build и static analysis. Ориентиры core coverage: ≥90% line и ≥80% branch; это не доказательство корректности. Gate считается достигнутым после прогона, не после настройки числа seeds в конфигурации.

Начальные performance-ориентиры из ТЗ: p95 ≤200 ms и ≥100 успешных writes/s для 1 KiB, 32 concurrent clients, трёх узлов, SSD и отсутствия faults. Это не SLA и не измеренные результаты. При недостижении публикуются фактические цифры, correctness не ослабляется.

## Завершение v1.0

- [x] Все T-01…T-18 проходят локально в финальном M8 gate; негативные условия действительно введены.
- [x] Нет известных нерешённых safety/linearizability violations; найденные ошибки checker/runner имеют reproductions и regression tests.
- [x] Выполнены проверки уровней CI/release: candidate CI46710113352/46710041603 success; nightly46710111032 фактически10000/10000, core463/466lines и564/656branches. Финальные SHA/CI и артефакты публикуются с релизом1.0.0.
- [x] README объясняет запуск, demo, архитектуру, guarantees/failure model и ограничения; подробные команды и разбор — SHOWCASE.md.
- [x] Бенчмарки воспроизводимы, результаты отделены от целей:72/72,22958operations, raw math/hashes/Porcupine, repeat и JFR.
- [x] Ручной reviewer воспроизвёл демонстрацию: владелец проекта, не писавший реализацию, с зафиксированной помощью при исправлении запуска. Подтверждены полный demo, понятность нового UI и работа вкладок; формат и ограничения — evidence/m9/human-review.md.

## Свидетельства M1 File WAL/checkpoint/recovery от 15 ноября 2026

QL-006, ветка `feat/m1-durable-wal` от `d00dcd7`, commit cd826e1. [Дизайн](superpowers/specs/2026-11-15-durable-wal-design.md), [ADR-003](adr/0003-wal-checkpoint-and-recovery.md), [учебное объяснение](WAL_STORAGE.md). Пользователь принял [PR #5](https://github.com/yergaliuly/QuorumLab/pull/5), merge eabf1b3ec692327e4cbb19f9493ac78f8f108cea. [PR CI 43718265515](https://github.com/yergaliuly/QuorumLab/actions/runs/43718265515) и [main CI 43718416419](https://github.com/yergaliuly/QuorumLab/actions/runs/43718416419) completed/success, оба jobs Ubuntu/Windows success. M1 завершён.

| Проверка | Фактический результат |
|---|---|
| RED/GREEN | 18/18 state/metadata и 43/43 protocol/bridge случаев сначала упали на заглушках; после реализации прошли |
| Windows | `gradlew.bat clean test build --no-daemon --console=plain --warning-mode=all`: SUCCESS. XML: 198 зарегистрированных, 190 выполненных, 8 Linux methods skipped, failures/errors=0. Linux parameterized template раскрывается в 15 случаев только на Linux |
| WSL/ext4 | `bash scripts/test-wsl.sh`: свежий `clean test build --no-build-cache`, SUCCESS, XML: 212 случаев, failures/errors/skipped=0, без FROM-CACHE |
| Модель диска | Отдельные volatile/forced bytes и durable name bindings; short reads/writes, zero progress, failures до/после WAL write/force, temp write/force, rename и directory force; poisoned writer не возвращает state/success и не продолжает писать |
| Recovery T-12/T-13 | Неподтверждённые full/partial/corrupt bytes за checkpoint удаляются; повреждение любого durable frame, включая последний, invalid metadata/UUID/bounds/history → FAIL_CLOSED. Stale temp не источник recovery |
| Реальные process crashes | 15 child JVM halt boundaries от beforeWalWrite до afterAck; halt пропускает close/finally. Reopen видит целый старый/новый пакет и позволяет продолжить работу |
| ENOSPC, storage-часть T-17 | Реальный Linux /dev/full возвращает ENOSPC после 5 записанных WAL bytes. Нет PersistCompleted, checkpoint не продвинут, reopen сохраняет прежнее состояние. WAL-раздел не заполнялся; симуляция других I/O failures отдельная |
| Model/replay | 100 seeded batches (66821) с append/truncate/commit и reopen сравниваются с независимым reference log/metadata; это один JUnit case, не 100 |
| Блокировка | Неудачный same-JVM второй opener не снимает OS lock: отдельная JVM также получает отказ; normal close/recovery errors освобождают ресурсы |
| Core boundary | Полный build включает Gradle classpath guards + ArchUnit; I/O остаётся в storage, зависимость storage только project core, внешних библиотек не добавлено |

Тесты: [FileWalTest](../quorum-storage/src/test/java/io/github/yergaliuly/quorumlab/storage/wal/FileWalTest.java) — 40; [WalStorageTest](../quorum-storage/src/test/java/io/github/yergaliuly/quorumlab/storage/wal/WalStorageTest.java) — 3; WalStateTest — 15; WalMetadataTest — 3; [FileWalLinuxTest](../quorum-storage/src/test/java/io/github/yergaliuly/quorumlab/storage/wal/FileWalLinuxTest.java) — 22 Linux invocations. Новых 83 + прежних 129 = 212.

Первый Linux run `run-Tp1rVgAE` обнаружил реальный lock bug: закрытие второго дескриптора после OverlappingFileLockException снимало POSIX lock первого. Исправлен предварительным JVM registry до открытия дескриптора; тот же тест прошёл. Также /tmp оказался tmpfs, поэтому первый run **не считается** ext4-свидетельством WAL. Gradle java.io.tmpdir перенесён в module build/tmp/test-files; добавлена проверка пути/FS.

Финальное свидетельство: `/home/amateru/quorumlab-lab/runs/run-aBKvD37K/`. Source HEAD d00dcd7 + незакоммиченный срез; environment.txt, source.sha256, build.log и 11 XML suites. System-out FileWalLinuxTest явно показывает ext4 и data path внутри снимка `source/quorum-storage/build/tmp/test-files/`. Локальные логи — игнорируемые `tmp/m1-storage-*.log`. После финальной сборки менялась только документация.

S-02 подтверждён на границе storage completion, но запрет зависимого Raft RPC до completion проверяется в M2/M3. S-08/FR-09 подтверждены для локального WAL в данной модели; трёхузловой restart и клиентские подтверждения ещё предстоят. Process halt сохраняет ОС, модель диска не эмулирует всё оборудование, power loss/нечестный flush/network FS/Windows durability не доказаны. Незавершённый create может требовать ручного разбора каталога; storage не сбрасывает его автоматически в пустой.

## Свидетельства M2 leader election от 15 ноября 2026

QL-007…QL-009, ветка `feat/m2-leader-election` от `eabf1b3`. [Дизайн](superpowers/specs/2026-11-15-leader-election-design.md), [ADR-004](adr/0004-deterministic-leader-election.md), [учебный разбор](ELECTIONS.md). M2 завершён: [PR #6](https://github.com/yergaliuly/QuorumLab/pull/6) merged 6e05e41, [PR CI 43721366893](https://github.com/yergaliuly/QuorumLab/actions/runs/43721366893) и [main CI 43721479610](https://github.com/yergaliuly/QuorumLab/actions/runs/43721479610) completed/success, оба jobs Ubuntu/Windows success.

| Проверка | Фактический результат |
|---|---|
| RED/GREEN | 26/26 core и 14/14 simulator cases упали на заглушках; после реализации прошли. Непредвиденных падений готовой реализации не было |
| Core transitions | Start/timeout/self-vote/majority/heartbeat, log freshness term-first, membership, stale terms/timers/IDs, same/higher-term step-down, matching failure и counter/RNG fail-closed |
| Persist ordering, S-02 | До matching completion нет RequestVote или нового granted response; higher term во время записи немедленно отменяет старую campaign/reply, записи сериализованы; vote, появившийся во время term-only persist, требует второго persist |
| T-01/T-02 | Три виртуальных узла выбирают стабильного лидера; split self-votes разрешается в следующем term; majority 2/3 после crash/isolate выбирает лидера, один узел не может избрать себя |
| S-01 в модели | Runtime проверяет term→leader history после каждого перехода и durable term/vote перед каждым исходящим RPC; два лидера разных terms при partition допустимы, heal приводит к step-down старого |
| Fault smoke | 100 seed trials, по 35 управляющих действий isolate/heal/crash/restart/obsolete RPC с явной судьбой pending write; safety assertions и последующий прогресс в стабильных условиях. Это один JUnit case, не формальное доказательство |
| Reproduction | Одинаковые seed и fault script дали равные полные trace и leader history; RNG bounds проверены отдельно |
| Real WAL integration | Vote durable до completion, restart без второго голоса; старый OperationId не подтверждает новую запись; higher-term writes сериализованы через WalStorage; recovered log определяет freshness, commit metadata сохраняются |
| Windows | clean test build SUCCESS, XML 242 зарегистрированных: 230 выполненных, 12 Linux methods skipped, failures/errors=0 |
| WSL/ext4 | scripts/test-wsl.sh, fresh clean test build --no-build-cache SUCCESS, XML 256/256, failures/errors/skipped=0, без FROM-CACHE |
| Архитектура | Core production classpaths пусты, ArchUnit rules прошли; simulator/storage используют core, integration добавил только test dependencies core/storage. Новых внешних библиотек нет |

Новые тесты: [ElectionCoreTest](../quorum-core/src/test/java/io/github/yergaliuly/quorumlab/core/RaftNodeTest.java) — 26; [ElectionSimulationTest](../quorum-simulator/src/test/java/io/github/yergaliuly/quorumlab/simulator/RaftSimulationTest.java) — 14; [ElectionWalIntegrationTest](../quorum-integration/src/test/java/io/github/yergaliuly/quorumlab/integration/ElectionWalIntegrationTest.java) — 4. Новых 44 + прежних 212 = 256 Linux invocations.

Свидетельство: `/home/amateru/quorumlab-lab/runs/run-WVW1bqw8/`, source HEAD eabf1b3 + незакоммиченный срез. environment.txt/source.sha256/build.log, 14 XML suites; system-out storage и integration подтверждает ext4 и test data внутри module build/tmp/test-files. После этого build менялась только документация. Windows логи и RED/GREEN — игнорируемые tmp/m2-*.log.

Границы: election-only heartbeat без response/log matching не подтверждает replication/commit/quorum. Нет настоящей сети или трёхпроцессного Raft-кластера; real WAL integration пересоздаёт core и повторно открывает файлы в той же JVM, не заменяя M5. Отдельные child-JVM halt cases остаются в storage-наборе M1. Проверки не доказывают bounded election time, hardware power loss или все safety-свойства полной репликации. S-03…S-10 и клиентские сценарии сохраняют соответствующие будущие gates.

## Свидетельства M3 log replication от 15 ноября 2026

QL-010…QL-012, `feat/m3-log-replication` от merge 6e05e41. [Дизайн](superpowers/specs/2026-11-15-log-replication-design.md), [ADR-005](adr/0005-durable-log-replication.md), [разбор](REPLICATION.md). Локальный gate выполнен; push/новый CI/merge остаются пользователю.

| Проверка | Фактический результат |
|---|---|
| Контракты | Новые типы сначала отсутствовали — compile RED; после реализации immutable entries/recovery/RPC/batches/proposal и лимиты прошли 4 cases |
| Follower, S-02/S-03/S-07 | Prev mismatch, пустой append, сохранение лишнего совпавшего suffix, атомарный repair только uncommitted suffix, durable response/apply, duplicate during write, higher-term cancellation, unknown failure |
| Leader, S-06 | Durable NO_OP до отправки, current-term commit до apply/advertise, stop-and-wait retry с тем же ID, stale negative и inflated success не меняют progress, higher-term response вызывает step-down |
| Figure 8, T-08 | Трёхузловая адаптация: old-term entry есть на большинстве, но не committed; после сбоя лидера более свежий журнал заменяет uncommitted suffix. Последующий heal/restart сохраняет новый committed prefix |
| Mutation probe | Временно удалён current-term guard; core regression и simulator Figure 8 оба упали с expected commit=0 / actual=2. Guard восстановлен перед финальной проверкой. Лог tmp/m3-unsafe-commit-probe.log |
| Safety oracle, S-01…S-07 | Независимые проверки durable outbound prefix, election history, pairwise log matching, committed index→entry history, leader completeness при избрании, apply equality/order/bounds |
| Fault/liveness smoke | 100 новых seeds × 50 действий с proposals/isolate/heal/crash/restart/disk failures; после стабилизации команда committed/applied на всех. Сохранены 100 M2 election trials. Это два JUnit cases, не 200 отдельных тестов и не доказательство для всех schedules |
| Apply/recovery | Bounded ordered batches, matching completion, stale IDs/failure, replay только committed prefix; volatile consumer сбрасывается при restart |
| Real WAL | 5 новых Linux cases: append сохранён до core ack/restart; atomic truncate+append+commit; commit-only heartbeat; invalid truncation без изменения checkpoint; 3 ядра + 3 настоящих WAL, пять commands + NO_OP и replay после открытия всех файлов |
| Windows | clean test build SUCCESS; XML 273 registered, 256 non-skipped, 17 skipped Linux methods; failures/errors=0. 33 tasks: 26 executed, 7 FROM-CACHE (ранее проверенные outputs) |
| WSL/ext4 | scripts/test-wsl.sh, свежий clean test build --no-build-cache SUCCESS; XML 287/287, failures/errors/skipped=0, 18 suites. 33 tasks: 22 executed, 11 up-to-date; FROM-CACHE нет |
| Архитектура | Core classpath guards и ArchUnit прошли; I/O только в адаптере, внешний production dependency не добавлялся; WAL v1 bytes/codec tests сохраняются |

Новые [ReplicationContractsTest](../quorum-core/src/test/java/io/github/yergaliuly/quorumlab/core/ReplicationContractsTest.java) — 4, [ReplicationCoreTest](../quorum-core/src/test/java/io/github/yergaliuly/quorumlab/core/ReplicationCoreTest.java) — 16, [ReplicationSimulationTest](../quorum-simulator/src/test/java/io/github/yergaliuly/quorumlab/simulator/ReplicationSimulationTest.java) — 6, [ReplicationWalIntegrationTest](../quorum-integration/src/test/java/io/github/yergaliuly/quorumlab/integration/ReplicationWalIntegrationTest.java) — 5. Всего 31 новый + 256 прежних = 287 Linux invocations. M2 тесты сохранены под именами RaftNodeTest/RaftSimulationTest.

Свидетельство `/home/amateru/quorumlab-lab/runs/run-AIH1CRxD/`: source HEAD 6e05e41 с незакоммиченным M3, environment.txt/source.sha256/build.log и 18 XML suites. Storage/integration system-out показывает ext4 и файлы внутри module build/tmp/test-files. После финальной сборки изменялась только документация; исполняемые файлы сверяются с manifest перед commit. Windows и промежуточные логи — tmp/m3-*.log, не коммитятся.

Сверка после сборки: все 104 файла manifest целы, 69 исполняемых/config files совпали с текущим checkout; 131 локальная ссылка корректна. Оригинальные требования не изменены.

Непредвиденная ошибка была на компиляции нового тестового seed-helper: пропущен throws IOException для FileWal.persist. Сигнатура исправлена, integration compile и реальные Linux tests прошли. Намеренная mutation-проверка отдельно от этой ошибки; алгоритмических failures в итоговых прогонах нет.

Покрыты FR-03 и протокольные части T-03/T-04/T-05/T-06/T-07/T-08 без KV/API. Клиентские PUT/GET outcomes, S-08 в полном смысле клиентского успеха, S-09/S-10, snapshots, настоящая сеть/три отдельных процесса и физический power loss остаются будущими gates. Это экспериментальные safety-проверки в описанной модели, не формальное доказательство Raft.

## M3 remote gate и M4 local gate, 1 декабря 2026

PR #7 merged `005ed0fba3fd7bea397aeca3da5841de01cf5c8b` через GitHub CLI yergaliuly по новому разрешению пользователя. [PR CI 43724749466](https://github.com/yergaliuly/QuorumLab/actions/runs/43724749466), push 43724697374 и [main CI 46624778212](https://github.com/yergaliuly/QuorumLab/actions/runs/46624778212) success, Ubuntu/Windows. M3 завершён.

M4 ветка feat/m4-kv-client от 005ed0f: [ADR-006](adr/0006-kv-session-and-client-semantics.md), [design](superpowers/specs/2026-12-01-kv-client-design.md). Фактический local gate:

| Проверка | Результат |
|---|---|
| KV unit/codec | 12 state + 5 codec cases: PUT/GET/DELETE/CAS, ABA/tombstone, dedup/conflict/stale/gap/capacity, strict UTF-8/limits, golden encoding/incomplete/trailing, image validation |
| Property | 1 jqwik property, фактически 500 checks с seed=20261201, scripts до 80 steps; independent map comparison и полный replay |
| SDK | 8 cases: одинаковые retry bytes/seq, bounded attempts, сохранение pending, запрет overlap/reentrancy, hint rotation, IOException unknown, seq-consuming outcomes |
| Independent checker | 9 cases: sequential/concurrent, stale-read violation, unknown mutation include/omit, dedup, tombstone/CAS, monotonic revision, invalid intervals, budget INCONCLUSIVE |
| KV simulation | 11 cases: quorum/apply before response, minority GET, no majority, failover/lost response, cached mismatch, all-node restart, concurrent PUT/CAS, SDK rediscovery; 30 short failover histories в одном case |
| Real WAL integration | 2 новых Linux cases: successful CAS result retained после reopen и duplicate; committed-only replay с tombstone и более новым uncommitted suffix |
| Negative mutation | Отключение dedup сделало 2 tests красными: PUT revision 3 вместо 1, CAS OK вместо прежнего mismatch. Guard восстановлен до final builds |
| Windows | clean test build --no-build-cache SUCCESS, 321 registered / 302 non-skipped / 19 Linux skips, 0 failures/errors; 42 tasks executed |
| WSL/ext4 | fresh scripts/test-wsl.sh SUCCESS, 335/335 cases, 0 failures/errors/skips, 25 suites; 31 tasks executed, 11 up-to-date, без cache |

48 новых случаев + 287 прежних = 335 Linux invocations. Generated scripts и 30 histories не выдаются за дополнительные JUnit cases. Test-only jqwik 1.9.3, production dependencies между собственными модулями; pure core guards прошли.

Evidence: `/home/amateru/quorumlab-lab/runs/run-KyofCJpe/`, source HEAD 005ed0f + dirty M4, source.sha256/environment.txt/build.log и XML. System-out storage/integration подтверждает ext4 temp files; jqwik report — 500 tries/checks. Windows и RED/probe logs — ignored tmp/m4-*.log. После final build менялась только документация; source hashes сверяются перед commit.

Закрыт M4 gate для test runtime: T-09/T-10/T-11 и применимые KV части T-03…T-06/T-18. Real HTTP/gRPC/three-process scenarios остаются M5, durable snapshots M6, внешний checker и performance M8. Короткий exhaustive checker имеет явный budget, не является формальным доказательством всех возможных histories. Real WAL replay в этих tests выполняется в одной JVM, не выдаётся за power loss.

## M4 remote gate и M5 local gate, 1 декабря 2026

M4 PR #8 merged 3173d82e0f29545f57cf9cd806cea863839b1a52. PR CI 46628902768, push 46628795985, main 46630226676 success, Ubuntu/Windows. Новый M5 срез — feat/m5-real-cluster, [ADR-007](adr/0007-real-node-network-and-identity.md), [дизайн](superpowers/specs/2026-12-01-real-cluster-design.md).

| Проверка | Фактическое свидетельство |
|---|---|
| Peer transport / FR-13 | Envelope v1 roundtrip всех RPC; wrong version/cluster/recipient/membership/config, malformed entries и oversized batch отвергаются; реальный gRPC socket, foreign-cluster/rejected queue tests |
| Runtime / S-02/S-08 | Единственный владелец core, bounded external admission, не теряемые WAL/apply completions; HTTP ждёт matching apply, transport Receipt не является Raft ack |
| Identity/recovery / T-18 | Linux NodeData lock, persistent boot counter, CRC corruption, mismatch node/cluster/maxSessions, missing identity with history → fail closed |
| HTTP/SDK / FR-01/02/08/09 | Strict JSON/UTF-8/UUID/int64/Base64, CAS/delete/tombstone/errors; actual HTTP request; stalled response body regression RED → GREEN, bounded body и whole-attempt deadline |
| Три JVM / T-03…T-06/T-09…T-11/T-18 | ProcessClusterTest запускает executable distribution в 3 child processes: PUT/GET/CAS/DELETE, 64 KiB value, kill leader, majority loss без false success, old leader return, restart всех, dedup/revisions; короткая история LINEARIZABLE в независимой модели |
| Docker / FR-14 | DockerClusterTest в отдельной bridge-сети: kill/failover/no quorum/full restart/dedup; non-root user; отказ checkpoint write через chmod → FAILED/WAL failure metric/нет success, другая пара продолжает |
| Compose | Actual localhost-only HTTP bindings, peer unpublished, 3 separate volumes на ext4, UID/GID10001; API smoke + graceful all-node stop/up сохраняет data/session. Незавершённый request body закрыт через 5.789s |
| Review regression | Неизменная application config закреплена на диске; сетевой fingerprint связывает fixed voters и KV semantics. Internal-network port issue воспроизведён отдельным контрольным опытом и исправлен на private bridge + loopback publication |
| Windows | Final clean test build --no-build-cache SUCCESS: 342 registered / 318 non-skipped / 24 Linux skips, failures/errors=0, 34 suites, 60 tasks executed |
| WSL/ext4 | Fresh run-zNumkfzU SUCCESS: 356/356, 0 failures/errors/skips, 34 suites, 49 executed/11 up-to-date; Docker task отдельно 1/1 SUCCESS |

21 новый обычный случай + 335 прежних = 356 Linux invocations; Docker case считается отдельно, сценарии внутри case не выдаются за дополнительные JUnit tests. Полные source manifest/environment/build.log/XML сохранены в `/home/amateru/quorumlab-lab/runs/run-zNumkfzU/`; локальные command logs — ignored tmp/m5-*.log. Финальная image 5b9a6971dbee, Temurin base pinned digest в Dockerfile. После final builds менялась только документация; executable/config hashes сверяются перед commit.

Применимые реальные T-03…T-11/T-18 дополнены network/process evidence; asymmetric partitions и полный fault campaign остаются M7–M8. FR-14 observability baseline есть, подробные benchmark distributions идут в M8. Snapshot T-14/T-15 остаются M6. Ни process kill, ни chmod failure не являются физическим power-loss тестом. M5 local gate пройден, remote CI/merge ещё ожидаются.

## M5 remote gate и M6 local gate, 1 декабря 2026

M5 PR #9 merged `4fa9570c71a88f9c9fad1a5984a647c83dd6ed72`; PR/push/main runs 46637890218 / 46637802773 / 46639066712 success, Windows/Ubuntu и Docker Linux steps проверены. M6 основан на этом merge; [ADR-008](adr/0008-snapshot-generations-and-installation.md) и [SNAPSHOTS](SNAPSHOTS.md) описывают final implementation.

| Проверка | Свидетельство |
|---|---|
| Snapshot format / FR-10, NFR-08 | Streaming codec, независимый golden vector CRC/SHA, every-prefix/byte corruption, strict semantic/order/count/key/value/file bounds; SnapshotFormatTest 6 cases |
| Global indexes / S-04/S-07 | SnapshotStateTest 4 + SnapshotBoundaryWalTest 2 Linux cases; snapshot-relative offsets с global indexes, committed-only suffix replay, preserved boundary |
| Atomic store / T-14 | SnapshotStoreTest 8 cases: manifest/marker, legacy adoption, root lock, corruption fail-closed, physical old WAL removal, suffix/vote/session preservation, bounded/idempotent staging и cleanup regression |
| Crash matrix / T-14/T-18 | SnapshotCrashTest 32 Linux invocations: 11 local publication halt boundaries, 9 install halt boundaries, 11 IOException unknown outcomes и cross-process root-lock case; old/new recovery + cached CAS/tombstone, actual child JVM/ext4 |
| Protocol / FR-11/T-15 | SnapshotCoreTest 16 cases: snapshot barrier, final-only matchIndex, no ack before durable restore, higher term, vote freshness, stale snapshot/read/failure, suffix conflict, CRC, copy/bounds; EnvelopeCodecTest дополнен wire v2 snapshot/hint roundtrip и malformed snapshots |
| Simulator / T-09/T-10/T-15 | SnapshotSimulationTest 3 cases: lagging follower, partial-transfer crash/restart-from-zero, unknown publication before/after write; actual codec bytes восстановлены, independent history checker LINEARIZABLE |
| Identity/runtime | NodeData generation replacement и restart counter; operational thresholds не меняют applicationId; NodeRuntime multi-chunk (>64 KiB) transfer/full restart/cached CAS/tombstone test |
| Три процесса / T-09/T-10/T-15/T-18 | ProcessClusterTest separate JVM snapshot transfer, installed/progress counters, all-process kill/restart, preserved 64 KiB values/session/tombstone; independent short-history checker LINEARIZABLE |
| Negative probes | Early installed ack и vote before installed-prefix freshness реально вызвали targeted assertion failures; guards восстановлены перед final uncached builds |
| Windows final | clean test build --no-build-cache SUCCESS, 389 registered / 348 non-skipped / 41 Linux skips, 0 failures/errors, 41 suites, 60 executed tasks |
| Linux final | Fresh ext4 run-5mVcUeJJ SUCCESS, 431/431, 0 failures/errors/skips, 41 suites; 49 executed/11 up-to-date, без build cache |
| Docker regression | DockerClusterTest 1/1 SUCCESS, 16.636s, image401790fe31b3/run-irf6VbVs; kill/majority loss/restart/dedup/non-root/disk failure. 77 production/config inputs совпадают с final code |

75 новых обычных invocations + 356 прежних = 431 Linux cases; generated trials и сценарии внутри cases не добавляются к счётчику. Логи tmp/m6-*.log; final snapshot source.sha256/environment.txt/build.log/XML — `/home/amateru/quorumlab-lab/runs/run-5mVcUeJJ/`. После final build менялась только документация. T-14/T-15 и snapshot-части T-09/T-10/T-18 локально пройдены. Полный fault campaign, external checker, benchmarks и dashboard остаются M7–M9. Remote M6 gate ещё ожидается; physical power loss не заявлен.

M6 remote gate: [PR #10](https://github.com/yergaliuly/QuorumLab/pull/10), commit83d934c, mergee1c4629. PR46649692131 / push46649681673 / main46650404395 completed/success; Ubuntu/Windows build/test и Ubuntu Docker steps success. M6 завершён; M7 продолжается в новой ветке.

## M7 local gate, 1 декабря 2026

| Требование / gate | Фактическое свидетельство |
|---|---|
| FR-12, S-02/S-08 | VirtualWalTest8 + VirtualDiskSimulationTest16: buffered/forced/published/completion, partial tail, ENOSPC/force/publication failure, snapshot publication/restore-before-ack |
| Network/node faults | NetworkFaultTest6: probabilistic drop/duplicate/reorder, directed partition, paused FIFO/incarnation, crash cleanup; прежние safety oracles исполняются после событий |
| FR-13 / NFR-05 / T-16 | TracePayloadTest3 + ReplayTest7 + ScenarioHistoryTest3; полные bytes, exact event/history/checker/state comparison, foreign build/schema/digest/action/trace rejection, saved failure reproduction |
| PR gate | ChaosPropertyTest: jqwik EXHAUSTIVE 100 tries/100 checks, seeds0..99; ChaosRegressionTest10 full saved traces. ChaosScenariosTest10 дополнительно проверяет completed operations/checker каждой семьи |
| Campaign accounting | ChaosCampaignTest4: actual rows/counts/checksums, отказ overwrite, incomplete budget и INCONCLUSIVE сохраняются отдельно; CLI invalid options не исполняются |
| Nightly-sized local gate | Реально 10000/10000 seeds0..9999 PASS за279242ms, ten families1000 each. [Raw summary/rows](evidence/m7/README.md), fingerprint138b36916ddaad452652191e362e13b24152131880093bfd42cb8552d94dd336; это локальный прогон, не заявление об уже выполненном GitHub nightly |
| Negative probe | Удаление guard complete+forced перед VirtualWal publication сделало targeted test RED; guard восстановлен до final Windows build. Изменённая trace с пересчитанным SHA всё равно отвергается exact replay |
| Windows final | clean test build --no-build-cache SUCCESS:457 registered /416 non-skipped /41 Linux skips, failures/errors0,51 suites,64 executed tasks |
| Fresh WSL/ext4 | run-6AffVo9C SUCCESS:499/499, failures/errors/skips0,51 suites,53 executed/11 up-to-date. Full fixtures из Windows/JAR совпали на Linux/class directories |

68 новых обычных invocations +431 M6 =499 Linux cases. jqwik100 generated trials не считаются сотней отдельных JUnit cases. [CHAOS_LAB](CHAOS_LAB.md) и [ADR-009](adr/0009-deterministic-chaos-and-replay.md) объясняют модель и границы. Runtime/FileWal/transport behavior M7 не меняет; Docker gate снова выполнит PR CI. Локальная модель не является hardware power-loss тестом. Remote M7 gate пока ожидается; M8 external checker/real faults/benchmarks и M9 dashboard/demo ещё не закрыты.
