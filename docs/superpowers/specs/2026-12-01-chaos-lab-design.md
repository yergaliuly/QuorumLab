# M7: deterministic network/disk faults и воспроизводимые артефакты

Основание: ТЗ §7/§8.2–8.3, ROADMAP M7, T-16. M6 PR #10 merged e1c4629 после exact-head PR/push CI success; main CI проверяется отдельно. Это следующий этап согласованной v1, без изменения API/KV/Raft guarantees. Одна ветка feat/m7-chaos-lab, один агент, no computer use.

## Выбор конструкции

Рассмотрены три варианта. Отдельный симулятор с новым core driver упростил бы форму новых типов, но продублировал существующие safety oracles и tests. Запуск настоящего FileWal на перехваченных virtual syscalls дал бы больше общего кода, но потребовал бы приостанавливаемого синхронного I/O и усложнил управление моментом crash. Выбрано расширение RaftSimulation с явной моделью byte WAL и фазами I/O: сохраняет проверенный core/driver, использует настоящие WalCodec/WalState/SnapshotFormat и позволяет задавать понятные границы отказа. Это модель контракта диска, а не эмулятор конкретного Linux filesystem; реальные force/rename tests M1/M6 сохраняются отдельно.

## Disk model

`VirtualWal` в storage/wal содержит buffered bytes, forced bytes и published checkpoint offset. WAL frames настоящие v1; replay published prefix использует WalCodec и WalState. `begin(PersistBatch)` валидирует следующий переход; write добавляет bytes в volatile buffer; force переносит текущие bytes в stable data; publish продвигает checkpoint только после полной forced batch. После crash buffer пропадает, forced tail за checkpoint отбрасывается, опубликованный prefix заново декодируется. Повреждение published bytes — fail closed.

RaftSimulation доставляет WRITE → FORCE → PUBLISH → COMPLETION отдельными событиями scheduler. Core получает PersistCompleted только после PUBLISH. Между любыми фазами можно crash/pause/delay. Совместимость старого `crash(node,true)` остаётся явно заданным сценарием «довести ожидающую запись до durable publication перед crash», а не утверждением, что unforced data автоматически survives.

Локальная snapshot publication и install также имеют candidate WRITE/FORCE/PUBLISH; новые image/WAL становятся active одной модельной manifest publication. Forced, но unpublished snapshot — orphan после crash. Application restore выполняется отдельным событием до final SnapshotInstalled. Staging chunks volatile до installation и очищаются после restart. Descriptor/CRC/bytes проверяются теми же codecs; oracle prefix не подменяет application image.

Faults: отказ write, частично записанный/forced last record, ENOSPC, ошибка force до/после сохранения, ошибка publication до/после переключения, configurable delay. Каждый fault имеет явный outcome, записанный в trace. К ядру не выпускается success после failed/unfinished publication. По умолчанию новые force/publication delays равны 0, а прежние write/completion delays сохраняются; scheduler tie-breaker всё равно позволяет interleave.

## Network и pause

Directed link profile задаёт drop probability (целое число из 0…10000), duplicate probability, min/max delay. Отдельный seeded RNG выбирает каждое решение; оно записывается в trace. Разный delay даёт reorder. Partition фильтруется на send/delivery; сообщения не телепортируются после heal. Duplicates сохраняют исходные immutable payload и requestId.

Pause останавливает обработку всех node-local событий без потери volatile state; due deliveries складываются в FIFO mailbox. Resume доставляет их в исходном insertion order на текущем virtual time, затем продолжаются новые события. Crash сбрасывает mailbox, timers/completions от старой incarnation и staging. Mailbox/events имеют явные budgets; исчерпание — failure модели с сохранённым trace, не молчаливая потеря internal completion. Никаких sleep/real clocks в core/simulation decisions.

## Trace и replay

Сохранённый case содержит versioned manifest, seed, timing/capacities/fault profiles, полностью перечисленные внешние actions, JSONL trace, client history и checker report. Trace содержит seq, virtual time, scheduler insertion order, kind, node и полный payload: commands/chunks представлены base64, operation IDs/terms/offsets сохранены. Записываются доставки, эффекты, RNG seeds/delays, network decisions, disk phases/outcomes, actions и client invocations/results. Только toString с числом bytes недостаточен.

Manifest включает Git commit, implementation/schema version, fingerprint фактических class bytes модулей core/KV/storage/simulator/checker, JVM и dependency versions, counts и SHA-256 артефактов. Fingerprint упорядочивает class names и bytes независимо от directory/JAR packaging. Replay отклоняет несовместимый build/schema/config, читает типизированный actions script, заново исполняет модель и сравнивает каждый canonical trace record, history и checker report. Простой совпавший final KV не считается успешным replay. Манипуляция action/trace/manifest обнаруживается тестами.

Artifact writer работает за пределами deterministic engine. Wall time/host metadata не участвуют в trace hash и решениях. На assertion/exception сохраняется полный доступный trace и failure reason; никакой fake PASS/подавления ошибки. Повтор той же ошибки становится regression fixture. Delta debugging не входит в обязательный M7 gate.

## Campaign и границы

PR: 100 реально исполненных seeds + 10 сохранённых regression traces, включая partition/heal, duplication/reorder, pauses, crash до/после force/publication, minority read/write, lost response/retry, cached CAS и snapshot transfer/restart. Fault campaign строит короткие concurrent histories в пределах текущего exhaustive checker (≤18 admitted operations); INCONCLUSIVE отдельно виден и не принимается за LINEARIZABLE. Более широкие histories и Porcupine — M8.

Nightly: отдельная Gradle/CLI задача исполняет минимум 10 000 seeds, сохраняет count/range/config/build/elapsed/checker verdicts и hashes. Полные артефакты сохраняются для failures и выбранных regression/smoke cases; успешный массовый campaign сохраняет per-seed summary, не тысячи копий большого trace. Любой seed можно повторить тем же build и материализовать полный trace. Плановые seeds не называются выполненными до фактического завершения. PR и nightly jobs ограничены по времени; бюджетный exit явно отличен от PASS.

CLI `run`, `replay`, `campaign` создаёт артефакты в явно заданном новом каталоге и не перезаписывает чужие данные. UI для этих материалов появится M9. Новые внешние сервисы не нужны; JSON использует уже закреплённый Jackson 2.21.9, property tests — существующий jqwik 1.9.3. Human reviewer остаётся M9, не подменяется агентом.
