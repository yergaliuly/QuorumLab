# ADR-006: KV revisions, dedup и клиентский retry

Дата: 1 декабря 2026. Статус: реализовано в M4 по автономному поручению завершить v1. Уточняет O-05…O-08/O-11 в границах исходного ТЗ.

## Решения

- Ключ — 1…256 strict UTF-8 bytes; value — 0…65536 bytes. Canonical command v1 использует QCMD/version/op, mutation UUID/seq, key length+UTF-8, value length+bytes и CAS revision, big-endian. Incomplete/trailing/unknown/oversized данные отвергаются; SHA-256 canonical bytes идентифицирует payload для dedup.
- PUT одинакового значения — новая успешная мутация. PUT/CAS и DELETE существующего ключа присваивают log index как revision. Never-seen key имеет revision=0. DELETE отсутствующего возвращает KEY_NOT_FOUND, не меняет revision; tombstone сохраняется. CAS сравнивает revision и может восстановить tombstone только с его актуальной revision.
- seq начинается с 1; один pending request на session. OK/KEY_NOT_FOUND/CAS_MISMATCH сохраняются вместе с seq/hash/result. Duplicate same ID/hash возвращает сохранённый ответ; STALE_SEQUENCE/OUT_OF_ORDER/REQUEST_CONFLICT не меняют session. Capacity проверяется детерминированно в apply, SESSION_LIMIT не расходует seq. Sessions не удаляются.
- GET идёт через Raft log, не расходует mutation seq, читает только при apply committed entry. Локальный image/status предназначен для диагностики, не линейризуемого API.
- KvImage — immutable logical image с revisions/tombstones/session results; restore проверяет согласованность индексов и возможные cached mutation results. Durable snapshot file/InstallSnapshot остаются M6.
- SDK сохраняет immutable pending command после неизвестного исхода, retry не меняет ID/bytes. Bounded attempts и transport deadlines предотвращают бесконечное ожидание одного вызова. Новый запрос запрещён до разрешения pending; hint принимается только из списка настроенных endpoints. IOException трактуется консервативно как OUTCOME_UNKNOWN. Sequence errors не вызывают угадывания серверного seq.
- Test driver выдаёт Completed только после durable quorum commit и matching apply completion по node incarnation/index/term/command. При потере ответа admitted operation остаётся открытой в истории: timeout не доказывает отсутствие эффекта.
- Независимый checker не вызывает KvStateMachine/CommandCodec: собственные map/session transitions, real-time precedence, backtracking с memoization. Revision — монотонный token успешной новой мутации, gaps допустимы. Для unknown mutation перебираются наблюдаемые revisions и новый минимальный token. До 18 операций; исчерпание заданного бюджета → INCONCLUSIVE, не PASS. Внешний checker — M8.

## Выбор и последствия

Log-based GET и last-response dedup прямо следуют ТЗ. ReadIndex и concurrent requests одной session увеличили бы сложность протокола и не нужны v1. Test-only jqwik 1.9.3 добавлен для generated scripts/shrinking; закреплена версия с [EPL-2.0](https://github.com/jqwik-team/jqwik/blob/1.9.3/LICENSE.md). Production остаётся на JDK и собственных модулях.

Кэш хранит только последний ответ session, поэтому старый seq после более нового завершённого запроса возвращает STALE_SEQUENCE. SDK pending находится в памяти; приложение должно сохранить identity при собственном retry и не выдавать новую mutation за повтор неизвестной. Это не exactly-once delivery.

## Проверки

48 новых cases, включая 500 jqwik trials, 30 short failover histories, cached CAS result после WAL reopen и отрицательный mutation probe. Windows 302 non-skipped/19 skipped, WSL/ext4 335/335. [ACCEPTANCE](../ACCEPTANCE.md), [дизайн](../superpowers/specs/2026-12-01-kv-client-design.md), [учебный разбор](../KV_AND_CLIENT.md).
