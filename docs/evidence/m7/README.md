# M7: фактическая seed campaign

1 декабря 2026, Windows Temurin 21.0.12.1+1. Установленный distribution `quorum-simulator` исполнил:

```powershell
quorum-simulator.bat campaign --start-seed 0 --seeds 10000 --output tmp/m7-campaign-10000-first --commit e1c46292c1cc2df75341913b84aa19933be5a4a9 --budget-seconds 1800
```

Результат: **10000 requested / 10000 executed / 10000 passed**, 279242 ms. [summary.json](campaign-10000/summary.json) и [seeds.jsonl](campaign-10000/seeds.jsonl) скопированы без изменения байтов; SHA строк проверен отдельно. Диапазон 0…9999 непрерывен, все seeds уникальны; каждая из десяти fault families выполнена 1000 раз. Это реальные результаты, не плановые значения.

Production class fingerprint: `138b36916ddaad452652191e362e13b24152131880093bfd42cb8552d94dd336`.
Rows SHA-256: `8d99f58c9681c89d20064155278d36921991e3031141960f38ee62b7dc85e0cb`.

Git commit в manifest — HEAD checkout до коммита M7, с локальными изменениями M7. Точное исполнение идентифицирует class fingerprint; он также записан в десяти [полных случаях](../../../quorum-simulator/src/test/resources/regressions/). Source snapshot для полного Linux gate — `/home/amateru/quorumlab-lab/runs/run-6AffVo9C/`, build без cache; его 499 tests включают exact replay этих случаев, записанных Windows distribution/JAR.

В campaign отсутствовали failures/INCONCLUSIVE, поэтому дополнительных failure cases нет. Существующие ten fixtures — контрольные scenarios, не выдуманные counterexamples. Per-seed rows позволяют сравнить materialized trace/history SHA при повторении тем же build и generator. Изменение production code требует нового fingerprint и осознанного обновления fixtures/evidence.

Дополнительная независимая среда: [GitHub Chaos nightly46659268921](https://github.com/yergaliuly/QuorumLab/actions/runs/46659268921) на merge2aa11b6 завершила10000/10000PASS за314706ms, Ubuntu/Temurin21.0.13.1+2. [Remote summary](campaign-10000/github-summary.json) получен из Actions artifact. SHA всего seeds.jsonl совпал с локальным Windows artifact: совпали результаты и trace/history hashes каждого из10000 seeds. Это ещё один выполненный прогон, а не просто наличие workflow.
