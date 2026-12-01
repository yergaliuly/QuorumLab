# Детерминированная лаборатория отказов

M7 расширяет существующий RaftSimulation. Это модель из трёх узлов с настоящими RaftCore, KV, WAL codec и snapshot codec. Сеть, время и дисковые завершения заменены управляемыми событиями. Реальные Linux force/rename/process tests M1/M5/M6 остаются отдельной проверкой адаптеров.

## Что происходит с записью

`VirtualWal` кодирует те же WAL frames, что и FileWal. У него три различных состояния байтов: buffered, forced и опубликованная граница checkpoint. Scheduler выполняет WRITE → FORCE → PUBLISH → COMPLETION отдельно. Даже при нулевой задержке FORCE/PUBLISH это разные события с разным insertion order.

Например, лидер предлагает PUT `x=7`. После WRITE байты есть только в buffer; crash их теряет. После FORCE хвост сохранён, но checkpoint ещё старый: recovery отбрасывает хвост. После PUBLISH запись восстановится, даже если подтверждение ядру потерялось. Однако она всё ещё может быть uncommitted: для ответа клиенту нужны majority, durable commit и применение команды. VirtualWal восстанавливает состояние декодированием действительных bytes/CRC; ожидаемое состояние из запроса не подменяет replay.

Модель умеет отказ write/ENOSPC, partial forced tail, отказ force до/после сохранения, отказ publication до/после переключения, а также отдельные задержки каждой фазы. Unknown outcome не превращается в успех. Snapshot имеет аналогичные candidate/force/publication; после install отдельно выполняется KV restore, и только затем подтверждение ядру.

`crash(node,true)` — специальный явный выбор сценария: закончить ожидающую публикацию перед crash, без доставки completion. Обычный `crash(node,false)` сохраняет только уже опубликованное состояние. Это не обещание физической power-loss durability.

## Время, сеть и pause

Виртуальное время хранится числом. Scheduler берёт ближайшее событие; при равном времени использует порядок добавления. Он не вызывает sleep и не смотрит на часы компьютера. Поэтому сценарий в сотни виртуальных интервалов можно быстро исполнить без реального ожидания.

Directed `NetworkProfile` задаёт drop/duplicate в basis points (10000 = 100%) и диапазон задержки. Например, 500 означает вероятность потери 5%. Отдельный seeded Random выбирает решения сети; каждое решение и задержка попадают в trace. Дубликат сохраняет исходный request ID и bytes. Разные задержки создают reorder. Отключение a→b не отключает b→a. Partition проверяется при отправке и обработке доставки.

Pause сохраняет volatile state и собирает наступившие события в FIFO. Resume возвращает их в scheduler на текущее время, в порядке поступления. Crash удаляет mailbox; уже выпущенные envelopes содержат incarnation, поэтому не попадут в новый процесс. Пока лидер paused, новые клиентские предложения не принимаются. Heal снимает partitions; `reliable-network` дополнительно сбрасывает вероятностные profiles.

## Что сохраняет trace

Каждая запись содержит sequence, virtual time, insertion order, kind, node и immutable canonical JSON payload. `order=-1` означает внешнее действие сценария. В payload сохраняются полные command/chunk bytes в base64, operation IDs, terms, offsets, эффекты, доставки, disk outcomes, клиентские invocation/results. Payload замораживается при записи: последующее изменение массива не меняет trace.

Canonical JSON сортирует ключи maps и элементы sets; record DTO имеют явный тип. Произвольный объект без поддержанного формата отвергается. `LogEntry.toString()` с одним размером команды был бы недостаточен: значения `[1,2]` и `[1,3]` имеют одинаковую длину, но должны давать разные трассы.

Jackson 2.21.9 уже использовался для HTTP в M5; здесь он кодирует JSON артефактов и разбирает закрытый словарь сценариев. Код ядра от Jackson не зависит. `sealed interface ScenarioAction` перечисляет допустимые действия, а Java records хранят их аргументы; неизвестный тип действия не исполняется.

Каталог случая содержит:

| Файл | Содержание |
|---|---|
| scenario.json | Полные действия, seed, timing, capacities, checker budget и версия схемы |
| trace.jsonl | Одна canonical TraceEntry на строку; payload — строка с JSON |
| history.json | Invocations, терминальные результаты и незавершённые операции |
| checker.json | LINEARIZABLE / VIOLATION / INCONCLUSIVE, найденный порядок, число посещённых состояний |
| state.json | KV/session images узлов в конце или в точке сбоя |
| result.json | passed и причина runtime/assertion failure |
| manifest.json | Отпечаток class bytes, Git HEAD при записи, JVM, версии dependencies, counts и SHA-256 файлов |

Build fingerprint хеширует отсортированные имена и байты всех production classes core/KV/storage/client/checker/simulator. Directory и JAR дают одинаковый fingerprint. Git HEAD — provenance checkout; при незакоммиченных изменениях он не идентифицирует все bytes, поэтому fingerprint обязателен. Данные версии JVM сохраняются как provenance, но сама ОС не участвует в решениях симуляции.

Replay проверяет manifest/schema/build/dependencies и SHA файлов, заново выполняет materialized actions и побайтово сравнивает **все** trace/history/checker/state/result. Совпадения конечного KV недостаточно. Тест меняет trace, пересчитывает его SHA в manifest и всё равно получает несовпадение replay. SHA не является подписью автора артефакта.

Результат `MATCH / FAILURE` означает, что сохранённая ошибка точно воспроизведена. Это полезно для regression, но не означает PASS. CLI replay возвращает 0 за точное воспроизведение; campaign возвращает 0 только за полностью успешный диапазон.

## История клиента и checker

После timeout ответ неизвестен: запрос мог уже исполниться или исполниться позже. Поэтому `completedAt` и `result` остаются пустыми; timeout не ставит верхнюю границу возможного исполнения. Команды, отклонённые до admission как NOT_LEADER/BUSY, не изображаются как исполненные операции. Незавершённый, но принятый Invoke остаётся открытым даже при аварии самого runner.

Независимый checker из M4 перебирает допустимые порядки короткой истории и проверяет GET/PUT/DELETE/CAS/session semantics. Он не вызывает production KvStateMachine. В сценариях максимум 18 invocations; если исчерпан state budget, результат INCONCLUSIVE, который не принимается за PASS. Внешний checker и более широкие histories относятся к M8.

## Запуск из PowerShell

```powershell
.\gradlew.bat :quorum-simulator:installDist
$lab = '.\quorum-simulator\build\install\quorum-simulator\bin\quorum-simulator.bat'
$commit = git rev-parse HEAD
& $lab materialize --seed 8 --output tmp/chaos-case-8 --commit $commit
& $lab replay --input tmp/chaos-case-8
& $lab run --scenario tmp/chaos-case-8/scenario.json --output tmp/chaos-rerun-8 --commit $commit
& $lab campaign --start-seed 0 --seeds 10000 --output tmp/chaos-campaign --commit $commit --budget-seconds 1800
```

Выходной каталог должен быть новым: повторное использование пути отвергается. В Linux используется одноимённый скрипт без `.bat`. `materialize` строит действия из versioned generator `chaos-v1`; `run` исполняет уже записанные действия. Первый вариант удобен для seed из campaign, второй — для неизменного regression case.

Campaign исполняет seeds последовательно и пишет seeds.jsonl: verdict, число событий/операций, trace/history SHA каждого фактически выполненного seed. Summary содержит requested/executed/passed, elapsed и hash строк. Первый failure/INCONCLUSIVE сохраняет полный case и останавливает campaign. Истёкший бюджет — INCOMPLETE; принудительно убитый процесс оставит только префикс rows, без финального PASS summary.

## Gates и ограничения

PR tests включают jqwik exhaustive generator 0…99: ровно 100 разных seeds, а не 100 случайных выборок с возможными повторами. Десять сохранённых полных traces покрывают partition/heal, duplicate/reorder, directed partition, pause/resume, crash buffered/forced, lost response/retry, concurrent CAS, interrupted snapshot и all-node restart. Это наблюдённые контрольные сценарии, а не выдуманные найденные counterexamples. При найденной ошибке её полный исходный case сохраняется отдельно.

Nightly workflow запускает 10000 seeds с явным бюджетом и сохраняет отчёты даже при failure. Локальные и remote результаты записываются в [ACCEPTANCE](ACCEPTANCE.md) и [EXECUTION_LEDGER](EXECUTION_LEDGER.md), не выводятся из количества запланированных seeds.

Сценарий ограничен 200 actions, 100000 event steps, 18 invocations; отдельное действие — 20000 steps. Scheduler — 20000 pending events, paused mailbox — 10000, trace — 250000 записей и 32 Mi символов payload. Исчерпание даёт явный failure с доступным префиксом. Эти пределы защищают лабораторию от бесконечного сценария; это не гарантии production throughput или времени выборов.

Реальная ошибка при переходе к фазам: старый тест проверял собственный голос после ровно 300 событий. Теперь эта точка оказалась между новым term и завершением записи голоса. Исправлен тест: дождаться persist completion, затем проверять голос и отсутствие лидера без majority. Другой обнаруженный нюанс — версия jackson-annotations равна 2.21, хотя databind/core равны 2.21.9; manifest теперь получает фактические версии библиотек.
