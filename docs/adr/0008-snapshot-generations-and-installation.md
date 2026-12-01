# ADR-008: snapshot, WAL generations и установка состояния

Дата: 2026-12-01. Статус: принято как реализация согласованного v1 по поручению полного завершения.

## Контекст

Без compaction WAL и время replay растут с каждым запросом. При этом удаление старого префикса должно сохранять committed KV, revisions, tombstones и cached session results. Независимое переключение двух файлов может связать новый WAL со старым KV image после crash. Follower, пропустивший удалённые записи, нуждается в другом способе синхронизации.

## Решение

1. `RaftState` хранит optional SnapshotMetadata и contiguous suffix. Descriptor содержит included index/term, длину и SHA-256. Индексы остаются глобальными. `lastApplied` при запуске начинается на snapshot boundary после восстановления application image. FileWal получает boundary из проверенного manifest; формат WAL records v1 сохраняется.
2. Streaming snapshot format v1 включает KV и sessions; CRC32C проверяет файл, SHA-256 связывает его с descriptor. Размер ≤512 MiB, chunk ≤64 KiB; key/value bounds остаются прежними. Длины, порядок, UTF-8, revisions и session results проверяются до принятия. Формат подробно описан в [SNAPSHOTS](../SNAPSHOTS.md).
3. `SnapshotStore` держит постоянный root `.store.lock`, включая период смены WAL. Same-JVM registry проверяется до открытия lock descriptor. `state.manifest` с CRC выбирает единственную пару snapshot/WAL. `store.format` отмечает законченную инициализацию: исчезнувший manifest после marker — ошибка. Legacy M5 `wal/` принимается только при отсутствии marker/manifest и неоднозначных файлов.
4. Save: temp snapshot write → file force → immutable rename → root directory force; новый WAL generation с текущими term/vote/commit и suffix → его WAL/checkpoint force → root force; temp manifest write → force → atomic rename → root force; затем смена handles, закрытие старого WAL и cleanup собственных устаревших файлов. При open сначала проверяется active pair, затем принудительно сохраняется наблюдённый manifest directory, и только затем выполняется cleanup. Нет fallback на случайный старый generation.
5. Переписывание WAL на месте отвергнуто: незавершённый rewrite мог бы повредить единственное восстанавливаемое состояние. Generation manifest временно требует места для двух поколений, но оставляет старую пару целой до публикации новой. IOException после начала публикации означает unknown outcome; нужен close/reopen. Invalid API argument до I/O не отравляет store.
6. Core сериализует publication с persist/apply. Локальный snapshot допускается при lastApplied == durable commit и отсутствии незавершённых операций. Высший term наблюдается сразу, зависимые ответы ждут durable metadata после completion. Во время install свежесть кандидата не оценивается по ещё старому in-memory log: RequestVote повторяется после окончания установки.
7. InstallSnapshot — stop-and-wait chunks с metadata/offset/CRC/requestId. Intermediate response подтверждает staging offset. Повтор идентичных bytes идемпотентен; gap возвращает ожидаемый offset; испорченный полный файл сбрасывает transfer. Restart отбрасывает unpublished staging. Final response разрешён после durable manifest switch и восстановления KV; только он продвигает leader matchIndex. Descriptor/offset/id проверяются, старые completions после новой compaction игнорируются.
8. Stale snapshot не уменьшает commit/applied. Matching included index/term сохраняет suffix; конфликтующий uncommitted suffix удаляется. AppendEntries, ссылающийся на уже удалённый prefix, получает rejection-only nextIndexHint; hint меняет позицию следующей проверки, но не matchIndex. Pending client requests, покрытые установленным image без соответствующего результата локального apply, получают OUTCOME_UNKNOWN.
9. Envelope version 2 явно несовместим с M5 version 1. Protobuf package/service и файл схемы `raft_v1.proto` сохраняют имя; поле envelope version является проверяемой версией протокола. Identity v1/applicationId/KV semantics сохраняются: данные M5 открываются M6, смешанная версия работающих peers не поддерживается. Обновление выполняется остановкой всех трёх узлов и запуском одинаковой новой версии с прежними volumes.
10. Автоматическая compaction: 10 000 applied entries или 16 MiB payload retained committed entries по умолчанию. `snapshotEntries`/`snapshotBytes` — operational thresholds; они могут различаться и меняться без изменения session semantics. Disk worker последовательно исполняет persist/read/stage/publication, bounded queue 8; application worker последовательно capture/apply/restore, queue 1. Status/metrics показывают boundary, retained entries, transferred bytes, counts, duration и failures.

## Последствия и ограничения

- Локальное snapshot publication временно отклоняет новые предложения как BUSY. Большой capture/write может задержать обработку зависимых Raft операций; фиксированного времени выборов/установки нет.
- Compaction сокращает историю операций, но не удаляет живые KV, tombstones или session state. Это не TTL, не LSM-tree и не гарантия ограниченного размера всей базы при неограниченном числе ключей.
- 512 MiB — форматный предел, не обещание, что такой image помещается в любую JVM heap. Размер KV/session state и heap нужно выбирать совместно; измерения и нагрузочные ограничения — M8.
- File/directory force и atomic move обязательны; без проверенной поддержки store не продолжает запись. Поддерживаемый filesystem target — Linux local FS. Тестовые JVM halt не отключают ОС/диск и не доказывают physical power-loss durability.
- Simulator хранит полный prefix отдельно как проверяющую историю. Восстановление KV использует фактически переданные bytes через SnapshotFormat; oracle не является источником application state. Полная модель buffered/forced disk и fault trace расширяется в M7.

## Свидетельства

SnapshotFormatTest, SnapshotStateTest, SnapshotBoundaryWalTest, SnapshotStoreTest, SnapshotCrashTest, SnapshotCoreTest, SnapshotSimulationTest, EnvelopeCodecTest, NodeDataTest, NodeRuntimeTest, ProcessClusterTest; DockerClusterTest повторяет runtime/disk regression. Crash matrix: 11 local-save boundaries, 9 install boundaries, 11 IOException outcomes. Negative probes раннего final ack и голосования во время install должны делать соответствующие core tests красными. Фактические final runs/CI — [EXECUTION_LEDGER](../EXECUTION_LEDGER.md).
