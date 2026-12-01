# M8: реальные network/disk gates

Фактический свежий ext4 snapshot: `run-Cyvo6FLJ`, source HEAD2aa11b6 с незакоммиченным M8. Точный состав — `source.sha256`, окружение — `environment.txt`. Это Task2 до добавления runtime metrics/benchmark; не финальный gate всей M8.

- Обычный Linux `clean test build --no-build-cache`:506/506,0 failures/errors/skips,53 suites,1m20s.
- `scripts/test-porcupine.sh`: Go16 tests и externalTest2/2;100 fault histories плюс negative lost-acknowledged и positive unknown-after-timeout.
- Docker gate:5/5,0 failures/errors/skips,3 suites,59s. Старый DockerClusterTest плюс четыре новых fault cases.
- Четыре реальные истории проверены отдельным Go executable: ENOSPC4, loss/snapshot/restart21, lost CAS response4, partition/concurrent clients11 операций; все Porcupine `Ok`. Сводка и SHA — `summary.json`.

В каждом case сохранены actual history/report, node configs, logs/status и fault events. HTML Porcupine и дополнительные process logs остаются в исходном snapshot и CI artifacts. Порты node HTTP/proxy control/client-response proxy опубликованы только на127.0.0.1; шесть peer links находятся внутри отдельной Docker network. Toxiproxy2.13.0 закреплён digest в fixture.

ENOSPC вызван настоящим `dd` на ограниченном2MiB tmpfs:stderr содержит `No space left on device`, WAL переводит узел вFAILED, majority продолжает работу. Это проверка ошибки ввода-вывода, **не** гарантия долговечности tmpfs. Потери Toxiproxy относятся к TCP stream chunks, не к физическим IP-пакетам. Физическое отключение питания не проверялось.

Между первым запуском3/3 и финальным5/5 добавлены client-response proxy и проверка потерянного CAS. Ошибок реализации Raft на этом срезе не обнаружено. RED compile проверял отсутствие fixture API; после реализации actual Docker/Porcupine gates прошли.
