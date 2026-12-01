# M8: фактические свидетельства

Локальные и remote gates завершены1 декабря2026. [PR12](https://github.com/yergaliuly/QuorumLab/pull/12) merged `e5b042e738b37c195d84243f3ebb517f32020819`; push46689009679/PR46689426062/main46690751485 success, Windows/Ubuntu и mandatory Docker/external/coverage steps пройдены. [Релиз v0.8.0](https://github.com/yergaliuly/QuorumLab/releases/tag/v0.8.0) опубликован; tag совпадает с merge. Архив210314328 bytes, SHA256 `f29b333f7227f58cd175f4e37db3c6f1c863dcbda74e7c08d910cf5a02fcce38` совпал локально и с GitHub asset digest. Исходное ТЗ не изменено.

| Проверка | Фактический результат |
|---|---|
| Windows clean test build + coverage, без build cache |478 registered,436 passed,42 Linux skips;0 failures/errors;74 tasks executed |
| Свежий ext4 snapshot `run-g2APVOFI`, clean test build |520/520,60 suites,0 failures/errors/skips |
| Docker real cluster / network / ENOSPC |5/5,3 suites,0 failures/errors/skips |
| Go model/decoder/CLI/regressions |22/22; дополнительно51 comparison cases pruning vs unpruned model |
| Java↔Go independent cross-check |2/2 JUnit tests:100 fault histories + acknowledged-loss Illegal + unknown-timeout Ok |
| Linux actual core coverage |463/466 lines =99,36%;564/656 branches =85,98%;51/51 classes; threshold90/80 passed |
| Полная нагрузочная матрица |72/72 combinations,22958 operations; каждый raw history повторно PorcupineOk |
| Независимый пересчёт CSV/metrics/hashes |72 cells/22958 operations PASS; payload sizes/client IDs/unknown intervals также проверены |
| Negative artifact gate |Намеренно failing checker оставил INCOMPLETE, причину, raw data, точное окно измерений и SHA index |
| Target repeat и JFR |Реальные повторные нагрузки, три `.jfr`, извлечённые события и analysis |

[Машинная сводка](local-gates.json), [T01–T18 audit](acceptance-final.json), [JaCoCo XML](coverage/core.xml), [Go test events](go-tests.jsonl), [checker source provenance](checker-source.json), [матрица CSV](benchmarks/matrix.csv), [полный summary](benchmarks/aggregate.json), [JFR analysis](benchmarks/profile-analysis.json).

Parameterized JUnit XML не всегда содержит method name. Audit явно отмечает whole-suite evidence и отдельно проверяет наличие source method. В T14 suite32cases входят20 actual process halts,11 injected I/O failures и1 ownership test; число32 не выдаётся за количество crash-процессов.

## Происхождение benchmark

Фактические72 результата собраны из четырёх immutable runs:30 +6 +5 +31. Первые три остаются INCOMPLETE: каждый остановился на следующем cell из-за5s checker Unknown. Все их уже проверенные measurements сохранены. Отдельный aggregate пересчитал raw data, проверил отсутствие пропусков/дубликатов, одинаковые workload settings/runtime image и заново проверил все72 истории последним checker. Это не переименование частичного run в полный.

Java/runtime исходники последней части — проверенный ext4 `run-g2APVOFI/source`. Финальный внешний Go checker собран отдельно из Windows checkout через WSL; это чистая model-проверка, не новый filesystem durability gate. Его фактический SHA записан отдельно от Java source manifest; полный список Go source hashes — в checker-source.json. Ранее сохранённые hashes/старые verdicts не переписаны.

Все baseline nodes используют `sha256:c52a17867ec8ad0058926fda9b93f4e3a3c719efbc7c2a85171303f31a956db6`. Profile image9f7653e21095 добавляет JFR flags и учитывается отдельно. JVM nodes21.0.13.1, driver21.0.12.1; physical host — [manifest](benchmarks/physical-host.json). В aggregate/provenance сохранены исходные source/environment/campaign files каждого фрагмента.

Неизвестных исходов в baseline четыре, все при64 клиентах. Они остались открытыми в history и исключены из throughput; checker допускает только законное применение или отсутствие эффекта. Profile run отдельно имеет один неизвестный исход. Ни один не объявлен неуспехом записи или подтверждённым результатом.

## Где полные данные

Полный архив `quorumlab-m8-evidence.tar.xz` подготовлен в Linux lab `releases/` для приложения к milestone release после успешного CI. Он содержит72 raw histories/CSV/metrics/configs/logs/HTML, повторные checker reports, все campaign provenance, JFR, repeat/negative runs и финальные Linux test/coverage/network/external reports. В Git лежат компактные summaries, CSV, hashes и выбранные raw regressions. Ссылка и SHA архива добавляются при публикации release.

Архив210314328bytes, SHA256 `f29b333f7227f58cd175f4e37db3c6f1c863dcbda74e7c08d910cf5a02fcce38`; `xz --test` passed. [Machine metadata](archive.json). Для captured evidence отключена Git-конверсия переносов строк, чтобы checkout не менял исходные байты.

Проверка распакованного aggregate: `python3 scripts/verify-bench.py /path/m8-aggregate-72`. JFR analysis воспроизводится `python3 scripts/analyze-jfr.py /path/m8-profile-g2APVOFI/profile NEW_REPORT.json`. T01–T18 audit: `python3 scripts/audit-acceptance.py VERIFIED_SOURCE NEW_REPORT.json`.

Границы: performance относится к коротким окнам этого WSL/SSD стенда; raw schedules не детерминированы seed. JFR FileForce имеет threshold10ms, CPU — samples; суммы ожиданий разных потоков перекрываются. Power loss физически не проверялся. Ни coverage, ни конечное число проверенных histories не являются доказательством всех исполнений.
