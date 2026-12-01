# M6: snapshot, compaction и догоняющий follower

Snapshot — сохранённое состояние KV на конкретном Raft index. Например, snapshot на `(100, term 7)` говорит: команды до 100 уже применены, а новые команды начинаются с 101. Мы сохраняем не только значения: удалённые ключи оставляют tombstones, а клиентские sessions — последний sequence, hash запроса и результат. Иначе restart мог бы заново выполнить уже успешный CAS.

Compaction удаляет префикс истории, который заменён долговечным snapshot. Самих клиентов и ключи эта операция не удаляет. WAL suffix после snapshot продолжает хранить committed и uncommitted entries.

## Какие компоненты участвуют

| Компонент | Назначение вообще | Что он делает здесь |
|---|---|---|
| Java record | Тип с фиксированными полями и проверкой конструктора | SnapshotMetadata отделяет descriptor от содержимого; SnapshotChunk копирует byte[] и проверяет bounds |
| Streaming DataInput/Output | Последовательное чтение/запись полей без одного большого буфера файла | SnapshotFormat кодирует KV image, проверяет UTF-8/длины/порядок/семантику |
| CRC32C | Обнаружение повреждения bytes | Отдельно защищает snapshot, manifest и каждый wire chunk |
| SHA-256 | Устойчивый content identifier | Полный файл должен совпасть с descriptor, даже если chunks пришли повторно или от старой передачи |
| FileChannel/force/atomic move | Явная запись и публикация файлов | SnapshotStore сохраняет новую пару файлов, затем manifest, затем удаляет старую |
| Protobuf/gRPC | Схема и доставка RPC | InstallSnapshot передаёт chunks; Receipt означает enqueue, SnapshotResponse — результат действия core |
| Один event loop и workers | Последовательное изменение состояния при вынесенном I/O | Core ставит barrier; disk worker пишет файлы, application worker снимает/восстанавливает KV image |
| JUnit и детерминированный simulator | Проверка выбранных состояний и переходов | Проверяют поздние ответы, повтор chunks, crash/restart, suffix, dedup и final-ack ordering |

Новых внешних библиотек M6 не добавляет. CRC32C, SHA-256, FileChannel и streaming API входят в JDK; gRPC/Protobuf/JUnit уже использовались. Simulator теперь зависит от storage module ради того же snapshot codec; его snapshot tests работают с memory streams, без настоящего диска.

## Почему размер списка больше не равен индексу

До compaction список `[entry1, entry2, entry3]` позволял найти entry 3 как `log.get(2)`. После snapshot на 100 список может содержать `[entry101, entry102]`. Его размер равен 2, а последний Raft index — 102.

Используются формулы:

```text
lastLogIndex = snapshotBase + suffix.size
listOffset(index) = index - snapshotBase - 1
termAt(snapshotBase) = lastIncludedTerm
```

При запуске с image 100 и commit 101 core выставляет lastApplied=100 и выдаёт ApplyCommittedEntries только для 101. Uncommitted entry 102 остаётся в WAL и пока не влияет на KV. Эти же глобальные индексы нужны в RequestVote, AppendEntries, truncation, NO_OP нового лидера и revision ответа клиенту.

## Как публикуется согласованная пара файлов

Root dataDir содержит identity, `.store.lock`, `store.format`, `state.manifest`, active WAL directory и optional snapshot. WAL до первой compaction называется `wal`, новые поколения — `wal-<32 hex UUID>`. Snapshot — `snapshot-<SHA-256>.bin`.

```mermaid
flowchart TD
    A[Согласованный KvImage на index 100] --> B[Записать snapshot.tmp и force файла]
    B --> C[Переименовать snapshot и force root directory]
    C --> D[Создать новый WAL с suffix 101+ и сохранить checkpoint]
    D --> E[Записать и force временный manifest]
    E --> F[Atomic rename manifest и force root directory]
    F --> G[Переключить handles и удалить старое поколение]
```

Manifest — маленький указатель на действующие файлы. Пока его новая версия не опубликована, старый WAL остаётся пригодным для восстановления. При startup открывается только указанная пара; повреждение active manifest/snapshot не разрешает незаметно выбрать более старые данные.

Directory force нужен отдельно от file force: содержимое файла и запись каталога о его имени — разные объекты filesystem. После crash между rename и directory force recovery сначала закрепляет обнаруженный manifest через directory force и лишь затем убирает старые файлы.

Marker `store.format` отличает старый M5 store без manifest от уже инициализированного M6 store с потерянным manifest. Это защищает от случайного открытия устаревшего `wal/` после потери указателя.

## Формат snapshot v1

Все целые big-endian. CRC trailer не включён в свой CRC; SHA-256 включает весь файл вместе с trailer. Codec не закрывает переданный stream.

| Поля | Размер/правило |
|---|---|
| Magic QSNP, version | 4 bytes + unsigned 16-bit version=1 |
| Included index, term | Два signed int64, положительные |
| Cell count, session count | Два int32, nonnegative; bounds проверяются до чтения records |
| Cell key | unsigned 16-bit byte length, затем strict UTF-8; 1…256 bytes |
| Cell revision, deleted | int64 >0, затем byte 0/1 |
| Cell value | int32 length, затем bytes; 0…65536; у tombstone пустое value |
| Session clientId | UUID как most/least significant int64 |
| Session seq/hash | int64 >0 и 32 SHA-256 bytes canonical command |
| Session cached result | byte OK=0 / KEY_NOT_FOUND=1 / CAS_MISMATCH=2 и int64 revision |
| Trailer | 4-byte CRC32C |

Cells упорядочены Java String.compareTo; sessions — UUID natural order. Повтор ключа/clientId, неправильный порядок, revision/sequence за included index, некэшируемый result, неверный CRC, обрезанный файл или trailing bytes отклоняются. Count имеет предел по included index и минимальному размеру record; file ≤512 MiB. Декодер не выделяет массив по непроверенному count.

Golden vector пустого image `(7, term 2)`:

```text
51534e50000100000000000000070000000000000002000000000000000016affb48
SHA-256: c5c8af832927ea723461aea21ae83cef2f87b69066d54dfaed0071f8c998225d
```

Этот вектор вычислялся независимо от Java codec. Roundtrip проверяет согласованность encoder/decoder; golden vector дополнительно проверяет конкретные bytes формата.

Manifest v1: magic QSMF/u16 version, DataOutput UTF generation name, byte presence flag, optional index/term/length и canonical hex SHA-256, CRC32C. Максимум 512 bytes; filenames строго проверяются. Marker содержит фиксированные bytes `51 53 54 52 00 01` (QSTR/version 1). Формат identity M5 и WAL record format v1 сохранены.

## Как follower догоняет через snapshot

Допустим, leader уже удалил entries до 100, а follower имеет только entries до 20. Leader пытается AppendEntries, уменьшает nextIndex после отказов и понимает, что нужной части журнала больше нет. Он выдаёт ReadSnapshotChunk, получает bytes от disk worker и отправляет InstallSnapshot.

Каждый chunk содержит descriptor всего snapshot, offset, максимум 64 KiB data и CRC32C. RequestId различает конкретные попытки; heartbeat повторяет тот же незавершённый RPC. Follower проверяет term, checksum и границы, затем выдаёт StageSnapshotChunk. Если он получил первые 65536 bytes, ответ `nextOffset=65536, installed=false` означает только staging.

После последнего chunk storage проверяет полный CRC/SHA и image. Затем core выбирает suffix: если local entry на included index имеет тот же term, записи после него сохраняются; иначе удаляется конфликтующий uncommitted suffix. InstallSnapshot effect публикует новую пару, application worker восстанавливает KV, и только SnapshotInstalled completion разрешает final response. Leader тогда выставляет matchIndex≥100 и продолжает обычный AppendEntries с 101.

Если follower упал на середине передачи, startup удаляет unpublished incoming file. На следующий chunk с ненулевым offset он отвечает nextOffset=0. Тот же offset с теми же bytes идемпотентен; повреждённый полный transfer отвергается без остановки исправного диска. Настоящий IOException записи останавливает использование store до recovery.

Старый snapshot не уменьшает commitIndex/lastApplied. Follower с более новым compacted boundary может дать AppendResponse nextIndexHint: это подсказка, с какого prev index проверить совпадение, а не подтверждение репликации.

## Пример с повторным CAS

1. PUT записал `key=7` с revision 41.
2. Клиент A выполнил CAS(seq=2, expectedRevision=41), получил OK/revision 42.
3. Клиент B удалил key: tombstone revision 43.
4. Snapshot сохраняет tombstone 43 и session A: seq=2, hash CAS, cached OK/42.
5. После восстановления клиент A повторяет тот же CAS. Ответ остаётся OK/42; key остаётся удалённым.

Если бы snapshot сохранял только актуальные values, повтор запроса увидел бы другой результат или заново изменил данные. Поэтому dedup state — часть логического состояния базы.

## Ошибки, которые проверялись

При разработке очистка после локального checkpoint удаляла `incoming.tmp` активной передачи. Regression test воспроизвёл NoSuchFileException на следующем chunk. Условие cleanup исправлено: живой incoming channel сохраняет свой файл; startup отбрасывает только unpublished transfer прошлого процесса. Повторный ext4 gate прошёл.

Пять core tests сначала обнаружили использование list size/index-1 после compaction. Исправлены offsets, lastLogIndex, vote freshness, apply slices и truncation. Ещё два отрицательных эксперимента намеренно нарушили final-ack ordering и разрешили голосование по старому log во время install; соответствующие tests должны падать. После экспериментов production guards восстановлены.

## Что подтверждено и что остаётся ограничением

Проверки включают реальные child-JVM halt на 11 границах local save и 9 границах install, IOException на 11 границах, root lock между процессами, format corruption, deterministic catch-up/restart и настоящий gRPC/HTTP кластер из трёх JVM. Числа тестов и final runs записаны в [ACCEPTANCE](ACCEPTANCE.md) и [EXECUTION_LEDGER](EXECUTION_LEDGER.md).

JVM halt оставляет ОС и page cache работающими: это process-crash evidence, а не выключение питания. Большой snapshot временно задерживает Raft mutations; при нехватке места для старого и нового поколения store может остановиться. Threshold compaction не ограничивает число KV keys. Полный chaos campaign и измерения latency/recovery следуют в M7–M8.
