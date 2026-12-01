# M6: durable snapshots, generations и InstallSnapshot

Продолжение согласованного v1 по поручению полного завершения. M5 PR #9 merged 4fa9570; PR CI 46637890218 и push 46637802773 success Windows/Ubuntu, включая реальный Docker gate в Ubuntu. Одна ветка feat/m6-snapshots.

## Выбранная конструкция

Рассмотрены: переписывание текущего WAL на месте (слишком опасная crash boundary); расширение checkpoint до единого сложного segment/snapshot каталога; immutable snapshot + новый WAL generation + маленький atomic manifest. Выбран третий вариант: старое состояние остаётся полностью пригодным до durable публикации нового manifest, существующий WAL codec/force/checkpoint переиспользуется.

Snapshot format v1 — streaming binary: magic/version, lastIncluded index/term, counts, sorted KV values/revisions/tombstones, sorted UUID sessions/seq/hash/cached result, CRC32C. SHA-256 всего файла определяет content identity. Key/value bounds сохраняются; общий размер ограничен, chunks ≤64 KiB. Codec не закрывает caller-owned streams, не выделяет буфер по непроверенной длине всего snapshot. Данные сериализуются из immutable KvImage на определённом lastApplied.

RaftState хранит snapshot descriptor и suffix. Индексы остаются глобальными; lastLogPosition, termAt и apply slices учитывают base. FileWal получает проверенный snapshot boundary при create/open через внешний manifest; WAL record v1 bytes остаются неизменными. Recovered commitIndex не меньше base и не больше конца suffix.

Persistent store владеет постоянным root lock. Legacy M5 wal/ без manifest открывается как base=0. Snapshot transaction: write temp → file force → immutable rename + directory force; создать новый WAL generation с current HardState/suffix/commit и его checkpoint; force generation directory и parent; write manifest temp → force → atomic rename → parent force; только затем переключить handles и удалить старые generations/snapshots. Snapshot bytes/metadata/manifest проверяются до использования; повреждённый active state — fail closed, не fallback к случайному старому каталогу.

Для первой корректной реализации core сериализует snapshot publication с persist/apply. Local checkpoint допускается на applied==durable commit и без незавершённого apply; новые log mutations временно BUSY. Высший term может наблюдаться, но зависимые ответы ждут persistence после snapshot completion. Это ограничение throughput/latency, которое измеряется позднее, а не обещание uninterrupted progress во время checkpoint.

InstallSnapshot состоит из bounded sequential chunks с descriptor, offset, done, requestId и CRC32C chunk. Intermediate receipt подтверждает staging offset, не replicated matchIndex. При restart incomplete staging отбрасывается и offset возвращается к 0; повтор offset в живом процессе идемпотентен. Final CRC/SHA/content validation → durable manifest/WAL switch → restore KV → core completion → final Raft acknowledgement. Только последний ack продвигает matchIndex. Stale snapshot не откатывает commit/apply; matching boundary сохраняет последующий suffix, конфликтующий uncommitted suffix удаляется.

Core описывает read/store/create snapshot effects; реальные file I/O и KV capture/restore остаются в adapters. Transfer reset/старые completion IDs/смена term проверяются отдельно. Read chunks и snapshot store исполняются последовательно на disk worker. После новой compaction старые transfer IDs отменяются; нельзя считать I/O failure устаревшего read актуальным отказом.

Snapshot threshold по entries/bytes — operational config, не KV semantics. Status/metrics показывают boundary, counts/bytes/errors и installation progress. Wire compatibility обозначается явно; silent смешивание несовместимых binaries не поддерживается.

## Приёмка

Codec golden/roundtrip/corruption/limits; base-aware core/WAL tests; save/install term/persist/apply ordering, stale/duplicate/wrong offset/CRC and suffix rules; real ext4 process crash matrix вокруг snapshot/WAL/manifest/cleanup; восстановление cached CAS/tombstones; follower, пропустивший compacted prefix, догоняет через реальный gRPC; full restart с snapshots; Windows/WSL/Docker/CI gates. Kill/force boundaries не выдаются за hardware power-loss.

Основание протокола: [Raft extended paper, §7 / Figure 13](https://raft.github.io/raft.pdf). Concrete streaming format, generation manifest, serial publication и restart-from-zero transfer — решения этой реализации.

## Контракт storage для следующего шага

- SnapshotStore владеет root `.store.lock` (same-JVM registry до открытия descriptor, как в WAL). NodeData использует этот lock для identity и generation switch. Root существует заранее; чужие/неполные stores автоматически не обнуляются.
- `state.manifest` содержит generation name (`wal` для legacy или `wal-<uuid>`), optional snapshot descriptor и CRC. `store.format` — durable marker инициализации: потеря manifest после этого marker является ошибкой, а не поводом принять старый WAL. При первом открытии M5 wal/ создаются baseline manifest, затем marker. Manifest без marker после bootstrap crash проверяется и marker достраивается.
- Open сначала проверяет marker/manifest, snapshot SHA/CRC/semantic image и WAL suffix с переданным base. Затем force root directory закрепляет увиденный manifest до любого garbage collection — это нужно и при restart после rename-before-fsync. Invalid active state никогда не выбирает другой старый generation.
- `save(boundary,image)` проверяет boundary внутри durable committed prefix и сохраняет HardState/suffix. Новый FileWal generation создаётся с base, затем получает SetHardState + retained AppendEntry records + SetCommitIndex одной durable batch. Формат существующих WAL records не меняется.
- `stage(metadata,offset,bytes)` держит один bounded incoming file. Ack промежуточного offset не означает durability. Повтор уже записанных идентичных bytes идемпотентен; gap возвращает expected offset; другой descriptor начинается с 0. После restart incoming отбрасывается. Полное staging проверяет формат/SHA, но не меняет manifest/state.
- `installStaged(metadata,hardState,suffix)` отдельно публикует snapshot/WAL manifest. Оно не может понизить term/commit или отозвать прежний vote в том же term. Core выбирает suffix по matching lastIncluded index/term; runtime restore KV должен завершиться до final core acknowledgement.
- Форматные ошибки входящего snapshot отличаются от настоящего IOException диска: malformed transfer отклоняется/reset, disk outcome unknown останавливает узел. Active snapshot corruption при recovery — fail closed.
- Read chunk ≤64 KiB, descriptor должен быть актуален. На offset 0 потоково перепроверяется SHA всего immutable file, затем читается chunk; никакой полной byte[] копии snapshot. Устаревший read completion отбрасывает core по OperationId.
- Crash hooks: snapshot write/force/rename/directory force; new WAL prepared; manifest write/force/rename/directory force; old handle close/cleanup. Cleanup удаляет только собственные names под проверенным root, никогда не следует directory symlinks; старые поколения удаляются только после durable manifest.
