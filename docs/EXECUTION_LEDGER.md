# Завершение v1: журнал выполнения

Поручение 1 декабря 2026: выполнить M0–M9 полностью, самостоятельно разрабатывать, проверять, push/PR/merge. Цель активна до выполнения приёмки, не до исчерпания одного чата. Основание — неизменённое ТЗ, ROADMAP и ACCEPTANCE. Пользователь выбрал MIT. Не использовать computer use или ветки codex. Одна связная задача — одна ветка/PR; обычная работа одним агентом.

## Gates

| Этап | Состояние и следующий проверяемый результат |
|---|---|
| M0–M2 | Приняты, локальные/remote gates подтверждены ранее |
| M3 | PR #7 merged 005ed0f; PR/push CI success, main run 46624778212 success, Ubuntu/Windows |
| M4 | Завершён: PR #8 merged 3173d82; PR 46628902768 / push 46628795985 / main 46630226676 success Ubuntu/Windows. Linux 335/335, Windows 302+19 skips |
| M5 | Завершён: PR #9 merged 4fa9570; PR 46637890218/push 46637802773/main 46639066712 success Windows/Ubuntu (Docker steps success). Local: Windows318+24, ext4356/356 + Docker1/1, Compose smoke |
| M6 | Local gate пройден в feat/m6-snapshots: Windows348+41, ext4431/431, Docker1/1; storage/core/protocol/runtime/simulator/crash matrix готовы. Следующий шаг — один PR, exact-head CI, merge/main CI |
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
- M4 commit d4b8007, PR #8, merge 3173d82e0f29545f57cf9cd806cea863839b1a52; remote gates выше. Никаких новых разрешений на обычную разработку/merge не требуется.

## M5 промежуточные свидетельства

- Codec/config/runtime/HTTP API tests сначала отсутствующие API (RED), затем targeted suites GREEN.
- HTTP body stall regression действительно упал: headers завершали send с InputStream, последующее чтение выходило за deadline. Исправление: bounded BodySubscriber + общий future deadline/cancel; test GREEN.
- ext4 run-GxWviCRz: runtime + WAL + real gRPC failover/restart прошли. run-A6gct2bN и run-xJVmgMmW: три независимые JVM, HTTP/SDK, kill/majority loss/old leader return/full restart, independent short-history checker прошли. Это промежуточные snapshots до final gate.
- Docker 29.1.3, Compose 2.40.3; Testcontainers 2.0.5. Image base Temurin 21 JRE noble закреплён digest sha256:5112224de7021c323cbd1ba750c49c4366525aaa91d0b24ce8fe8708f78e4600 (фактическая JVM 21.0.13.1+2).
- Первый Docker gate: container RUNNING, NetworkSettings.Ports[8101]=null. Контрольный опыт с одинаковыми image/localhost publication: internal → null, обычный отдельный bridge → HostIp=127.0.0.1/назначенный порт. Убрано internal=true; private bridge не публикует peer ports, API только loopback. Исходящий интернет не блокируется; не называть это egress isolation.
- Review config compatibility: maxSessions и schema влияют на replay. Identity сохраняет applicationId; envelope SHA-256 связывает applicationId и sorted voter IDs. Negative tests отвергают несовпадающие semantics/membership. CI/merge M5 ещё впереди.

## M5 final local gate

- Windows clean test build --no-build-cache: SUCCESS, 342 registered / 318 non-skipped / 24 Linux skips, 0 failures/errors, 34 suites, 60 tasks executed. Лог tmp/m5-windows-verified.log.
- WSL свежий ext4 snapshot `/home/amateru/quorumlab-lab/runs/run-zNumkfzU/`: SUCCESS, 356/356, 0 failures/errors/skips, 34 suites; 49 tasks executed/11 up-to-date, без build cache. Лог tmp/m5-linux-verified.log; source.sha256/environment.txt/build.log сохранены.
- Отдельный DockerClusterTest на этом snapshot/image: 1/1 SUCCESS, 22s; kill leader, majority loss, all restart/dedup, non-root identity; chmod отказ checkpoint write → FAILED/нет success/другая пара продолжает. tmp/m5-docker-verified.log. Docker запускается через WSL root, права пользователя/socket не менялись.
- Compose smoke image 5b9a6971dbee: три non-root узла, API binding 127.0.0.1, peer unpublished, actual volumes ext4; PUT/GET/CAS/DELETE/tombstone/dedup; graceful stop/up всех сохраняет data/session и увеличивает incarnation. Недополученный HTTP body закрыт через 5.789s. Тестовый проект quorumlab-m5-ce6cc09ea1 и его volumes удалены собственным cleanup, чужие контейнеры не изменялись. tmp/m5-compose-verified.log.
- После final builds менялись документация и Git eol=lf для новых proto/Dockerfile и LICENSE; исполняемые байты не изменялись. Сверены 162 файла snapshot manifest, 114 executable/config files с checkout, 174 local links; actionlint 1.7.12 и git diff --check прошли. Physical power loss, snapshots и полный fault/performance campaign не заявлены.

## M6 промежуточные свидетельства

- Snapshot format/base-aware WAL: Windows targeted GREEN, fresh ext4 run-UOSASwta 368/368; исходный WAL record format v1 сохранён.
- Generation store/manifest: first ext4 run-eUGS7Ole 375/375. Затем regression RED run-vzURJqKx: local checkpoint cleanup удалял incoming.tmp активной передачи. Исправлено условие cleanup; fresh run-2p6oLto3 408/408, 0 failures/errors/skips, 60 tasks (49 executed). Включены 11 local-save halt boundaries, 9 install halt boundaries, 11 IOException outcomes и cross-process root-lock test. Это process crash с живым OS cache, не physical power loss.
- Global-index core: 5 новых tests сначала реально упали на старой логике; после исправления offsets/vote/apply/repair/no-op targeted core GREEN. Добавлен rejection-only nextIndexHint для follower, уже удалившего старый prefix; hint не продвигает matchIndex.
- Pure-core snapshot protocol: checkpoint barrier, correlated read/stage/install effects, no final ack before durable restore, higher-term cancellation/persistence, stale snapshot, CRC reject и final-only match advancement; targeted core GREEN. Transport/runtime/simulator wiring ещё не закончено, M6 не принят.
- Пройденные темы M6: global Raft index vs local list offset; immutable generation + manifest; content hash vs CRC; intermediate staging receipt vs durable/application acknowledgement; root lock и crash/poison/reopen. Учебный итог/ADR появятся после интеграционного gate.

## M6 final local gate

- Windows clean test build --no-build-cache: SUCCESS, 389 registered / 348 non-skipped / 41 Linux skips, 0 failures/errors, 41 suites; 60 tasks executed. tmp/m6-windows-final.log.
- WSL fresh ext4 `/home/amateru/quorumlab-lab/runs/run-5mVcUeJJ/`: SUCCESS 431/431, 0 failures/errors/skips, 41 suites, 49 executed/11 up-to-date, build cache выключен. source.sha256/environment.txt/build.log/XML сохранены; tmp/m6-linux-final.log.
- DockerClusterTest 1/1 SUCCESS 16.636s на run-irf6VbVs/image401790fe31b3. Все 77 production/config inputs этого build совпадают с final checkout; после него добавлены только review tests/docs. tmp/m6-docker-test.log.
- Real NodeRuntimeTest multi-chunk catch-up/full restart/cached CAS/tombstone и отдельный ProcessClusterTest с тремя JVM прошли. Данные snapshot >64 KiB; installed counter и actual applied progress проверены; короткая API history LINEARIZABLE в независимой модели.
- Negative probes early-ack и vote-during-install реально сделали два targeted tests RED. Guards восстановлены, final uncached Windows/Linux прошли. Ошибка cleanup incoming.tmp исправлена с regression; storage/codec/index/protocol изменения проверены.
- Проверены 181 files source manifest, 129 executable/config files с checkout и 184 local links до финальных документационных дополнений. Исходное ТЗ/контекст не изменялись. После final builds меняется только documentation; перед commit hashes/links проверяются ещё раз.
- [ADR-008](adr/0008-snapshot-generations-and-installation.md) фиксирует implementation decisions, [SNAPSHOTS](SNAPSHOTS.md) — учебные темы и пример cached CAS. Remote gate пока не заявлен. M7–M9 остаются активной задачей; physical power loss не проверен.
