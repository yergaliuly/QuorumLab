# Завершение v1: журнал выполнения

Поручение 1 декабря 2026: выполнить M0–M9 полностью, самостоятельно разрабатывать, проверять, push/PR/merge. Цель активна до выполнения приёмки, не до исчерпания одного чата. Основание — неизменённое ТЗ, ROADMAP и ACCEPTANCE. Пользователь выбрал MIT. Не использовать computer use или ветки codex. Одна связная задача — одна ветка/PR; обычная работа одним агентом.

## Gates

| Этап | Состояние и следующий проверяемый результат |
|---|---|
| M0–M2 | Приняты, локальные/remote gates подтверждены ранее |
| M3 | PR #7 merged 005ed0f; PR/push CI success, main run 46624778212 success, Ubuntu/Windows |
| M4 | Локальный gate feat/m4-kv-client выполнен: KV/dedup/client/checker/simulation, Linux 335/335, Windows 302+19 skips; следующий шаг push/PR/CI/merge |
| M5 | Далее: versioned gRPC/Protobuf, HTTP, serialized runtime, bounded queues, три JVM, Docker Compose, real API faults |
| M6 | Далее: state-machine image + atomic snapshot store/manifest, compaction/rotation, InstallSnapshot и crash matrix |
| M7 | Далее: полный trace/fault/replay contract, 10 regression scripts, 100 PR seeds, фактические 10 000 nightly seeds |
| M8 | Далее: внешний Porcupine checker, T01–T18, multiprocess/network/disk checks, coverage и реальные benchmark artifacts |
| M9 | Далее: React/TypeScript dashboard, docs/demo script/video, независимая воспроизводимость |

## Правила выполнения

- Не закрывать gate появлением кода или названием теста: сохранять команды, фактические результаты и ограничения.
- Каждый новый subsystem получает короткий design/plan, затем тесты RED → GREEN и review опасных interleavings.
- Оставшиеся технологии следуют ТЗ; существенные решения ассистента отмечаются как решения реализации.
- GitHub connector чтение предпочтительно; merge недоступен по 403. GitHub CLI yergaliuly работает и разрешён пользователем.
- Основной checkout Windows; filesystem evidence только scripts/test-wsl.sh/ext4. Не обещать hardware power-loss.
- Нельзя выдавать независимого AI reviewer за проверку человеком, реальные metrics за estimates или test collector за клиентский API.

## Решения M4

Ruling: строгий canonical binary command + SHA-256, in-memory KV/tombstone и последняя session response — соответствует ТЗ, позволяет replay без часов/сети; wire HTTP/gRPC отдельно в M5.

Ruling: отсутствующий ключ имеет revision=0; tombstone хранит последнюю revision; DELETE отсутствующего возвращает NOT_FOUND и не меняет revision; PUT того же значения считается успешной записью с новой revision. CAS сравнивает текущую revision, включая tombstone. Защита ABA сохраняется.

Ruling: seq начинается с 1; OK/NOT_FOUND/CAS_MISMATCH потребляют seq и кэшируются. STALE/OUT_OF_ORDER/REQUEST_CONFLICT/SESSION_LIMIT не потребляют seq. Новые sessions допускаются детерминированно в apply; лимит конфигурации одинаков на всех узлах. Invalid byte/key/value limits отвергаются до Propose.

Ruling: SDK хранит один pending request и повторяет идентичные bytes после неизвестного исхода; next seq разрешён только после терминального результата. NOT_LEADER/BUSY до admission отличаются от OUTCOME_UNKNOWN после admission. GET также через журнал, не локально.

Ruling: jqwik 1.9.3 — test-only, EPL-2.0; 1.10.x не выбирается из-за изменившихся дополнительных условий. Официальная [документация](https://jqwik.net/docs/1.9.3/user-guide.html), [лицензия версии](https://github.com/jqwik-team/jqwik/blob/1.9.3/LICENSE.md).

## M4 verification ledger

- Unit API RED: новых KV/client/checker/simulation типов не было; после реализации targeted suites прошли.
- jqwik 500/500 generated scripts, seed 20261201; replay и независимая map-модель совпали.
- Review regression: cached mutation image с zero revision/read payload был допустим; отрицательный тест RED, Session validation исправлена, GREEN.
- Dedup mutation probe: два tests выявили повторное исполнение PUT и CAS. Guard восстановлен перед final build.
- Windows final без build cache: 321 registered, 302 non-skipped, 19 Linux skips, 0 failures/errors; 42 executed tasks.
- WSL final run-KyofCJpe: 335/335, 25 suites, 0 failures/errors/skips, 31 executed/11 up-to-date, ext4; 500 jqwik checks реально выполнены.
- Дальше: документы/source manifest, commit/push, один PR M4 и CI exact head; затем M5. Никаких новых разрешений на обычную разработку/merge не требуется.
