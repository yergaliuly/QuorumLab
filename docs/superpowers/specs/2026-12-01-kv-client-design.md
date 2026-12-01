# M4: deterministic KV, client sessions и history checking

Пользователь разрешил закончить всю v1 автономно. Ниже решения реализации O-05…O-08/O-11 в существующем объёме, не новые отдельно согласованные функции.

## Данные и semantics

`quorum-kv`: immutable Bytes, KvCommand(operation,key,value,expectedRevision,optional RequestId(UUID,seq)), KvResult(code,optional value,revision), KvStateMachine.apply(LogEntry). Ключ — непустой корректный UTF-8 без unpaired surrogate, до 256 bytes; значение до 65536 bytes. GET/DELETE не содержат value; revision неотрицательна, используется только CAS. Mutation requestId обязателен, GET без session.

CommandCodec v1 — magic QCMD, version, operation, mutation UUID/seq (GET без них), unsigned short key length + strict UTF-8, int value length + bytes, CAS expectedRevision. Byte order big-endian, trailing/incomplete/unknown fields отвергаются. SHA-256 canonical encoded command используется для dedup; это идентичность payload, не authentication.

State machine принимает только следующий index; NO_OP двигает lastApplied без KV результата. Adapter обязан передавать только durable committed entries. Успешный PUT/CAS и DELETE существующего ключа присваивают log index. PUT одинаковых bytes тоже новая revision. Отсутствующий ключ revision=0; DELETE отсутствующего возвращает NOT_FOUND без изменения revision; tombstone сохраняет revision. CAS может создать отсутствующий ключ при expectedRevision=0, восстановить tombstone при его точной revision. CAS mismatch возвращает текущую revision и не меняет значение.

Map UUID→(lastSeq,hash,lastResult) без eviction. seq=1 первый; seq<last STALE, >last+1 OUT_OF_ORDER, same seq/same hash cached result, same seq/other hash REQUEST_CONFLICT. Детерминированные исполненные результаты OK/NOT_FOUND/CAS_MISMATCH кэшируются. Session capacity проверяется до нового admission, не изменяет KV/seq. Validated state image включает applied index, values/tombstones и sessions для будущего M6; disk snapshot здесь не реализуется.

## Client и driver

ClientSession создаёт одну команду, держит pending immutable bytes и sequence; transport result разделяет Completed(KvResult) и Retryable(NOT_LEADER/BUSY/OUTCOME_UNKNOWN + hint). Повтор той же операции сохраняет request identity, новый mutation при pending запрещён. Exhausted retry budget сохраняет pending для явного retry. Terminal seq-consuming result продвигает sequence, sequence-protocol error требует явного восстановления/новой сессии; SDK не угадывает серверный seq. Blocking SDK `execute` поверх narrow transport port пригоден для будущего HTTP adapter; endpoint rotation/hint и bounded attempts. GET отдельно serialised с мутациями сессии, без расхода mutation seq.

Test runtime использует RaftSimulation и настоящий KvStateMachine вместо collector-only. На apply-completion сохраняется результат конкретного index/term и command; ответ выдаётся только после durable commit и matching application. Ожидание старого лидера не даёт ответ из перезаписанного index. Lost response после commit воспроизводится и повтор проверяет dedup. Reboot сбрасывает volatile KV и выполняет replay committed prefix.

## Независимый checker

`quorum-checker`: истории invocation/response с логическим временем, operation и observed KvResult; незавершённая операция может быть исключена или линейризована. Backtracking перебирает только порядки, совместимые с real-time happens-before. Reference KV/session logic написана отдельно от production state machine. Log-derived revision трактуется как непрозрачный монотонно растущий token успешной мутации (NO_OP/GET/duplicates могут создавать gaps). Результаты: LINEARIZABLE, VIOLATION, INCONCLUSIVE при лимите поиска; никакого success при переполнении бюджета. Короткие histories в M4, внешний checker в M8.

## Варианты

Выбраны log-based GET и last-request dedup из ТЗ. Local leader read не обеспечивает quorum; ReadIndex и unrestricted concurrent requests требуют дополнительных протоколов и не нужны v1. Для generated tests используем jqwik 1.9.3 test-only вместо расширения production dependencies. Pure RaftCore не получает KV типов.

## Gate

Unit + generated replay/dedup/limits; checker positive/negative/unknown histories; end-to-end retries, CAS_MISMATCH caching, isolated leader no read success, committed mutation + failover, crash before reply, all-node restart, concurrent reads/writes. Windows и fresh WSL/ext4, CI PR/main; ADR-006 и учебное объяснение. Scope limits явно остаются: real HTTP/gRPC M5, durable snapshots M6, exhaustive external histories M8.
