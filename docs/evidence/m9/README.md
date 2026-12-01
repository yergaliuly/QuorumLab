# M9: dashboard и воспроизводимое demo

Релизный кандидат1.0.0 прошёл Windows/Linux, Docker, внешний checker и полный эксперимент. Ручная приёмка завершена: пользователь подтвердил понятность интерфейса и работу вкладок. Исправленный дефект Windows→WSL и помощь при запуске записаны в [ручном отчёте](human-review.md). Candidate CI и текущая production nightly прошли. Финальные SHA, merge/main CI и скачиваемые raw artifacts — в [релизе1.0.0](https://github.com/yergaliuly/QuorumLab/releases/tag/v1.0.0); история интеграции — [PR13](https://github.com/yergaliuly/QuorumLab/pull/13).

## Релизный кандидат 1.0.0

[Фактические результаты run-QcQGGGuE](release-candidate-gates.json): Windows444passed/42Linuxskips, Linux528/528, Docker6/6, external2/2, UI18/18, full HTTP demo15/15. [Все T01–T18 повторно сопоставлены с XML](release-acceptance.json). Версия дистрибутивов1.0.0;220 code/build/script files совпали со свежим снимком. Изменения документации после snapshot учитываются отдельно.

## Последнее исправление и удалённые проверки

- [Final fix gates](final-fix-gates.json): новый GET после проверки больше не оставляет устаревший Ok. Docker regression RED→GREEN, свежий Linux528/528, showcase1/1, Windows lab8/8. Исходные логи находятся в gates/m9-stale-checker-*.log; полный frozen source/XML/raw reports входят в релизный архив.
- [Candidate GitHub CI](github-candidate-ci.json): push46710041603 и PR46710113352 success; фактические XML Linux528, Docker6, external2, Windows444+42skips. Обновлённый head проходит полный CI в том же PR; его результат хранится вместе с release artifacts.
- [Nightly](github-nightly.json):10000/10000PASS, seeds0..9999, десять семейств по1000;443873ms. Rows SHA проверен отдельно. Изменение lab service не меняет проверенный production fingerprint.
- [Requirements audit](requirements-audit.json):15FR,10NFR,10safety и3liveness требования связаны с выполненными тестами. Это прослеживаемость свидетельств, а не формальное доказательство.

## Исторические локальные gates до human launch fix

[Машинная сводка](local-gates.json), [повторный T01–T18 audit](acceptance-final.json), [полный demo result](demo/demo-result.json), [реальная history](demo/history.json), [Porcupine report](demo/checker.json), [ten replay reports](demo/replays.json), [steps с observed states](demo/steps.jsonl), [видео provenance](demo/video-manifest.json).

Fresh ext4run-4fKUtwNJ **528/528**, Docker **6/6**, external **2/2**, UI **10/10**, core line463/466 иbranch564/656; все завершены успешно. Windows **444passed/42Linuxskips**. Standalone script собрал UI/Java/currentGo model v2 и прошёл **15/15steps**, history8calls/2unknown, PorcupineOk,10exactreplays.286 source/build/script/CI/frontend files совпали с Windows checkout до последующего IPv4 launcher fix. Документация/evidence добавляются после выполнения.

Final data-driven video:17frames,1600×900,H.264/yuv420p,144s, SHA256 `d6ac911e8f59974ff31ee51bb313f2fef433428ad9abb348bc353e8c8f1f3aa5`; все кадры просмотрены. Это честно обозначенная визуализация actualrun, не screen recording. Тот же файл доступен в репозитории и в релизе1.0.0.

## Проверенные промежуточные результаты

- Windows final2 `clean test build verifyCoreCoverage --no-build-cache`:486 registered/444passed/42Linuxskips,63suites,0failures/errors,82tasks executed. Новый LabController Error regression включён.
- UI `npm ci --ignore-scripts`,10Vitest/jsdom tests, TypeScript check и Vite build success; npm audit0vulnerabilities на1 декабря2026. UI automation не использовалась. Browser visual/interaction acceptance ещё не выполнен.
- Fresh ext4run-ghj3vMmo:527/527 Java cases,63suites,0failures/errors/skips (до Error guard test). `scripts/test-showcase.sh` реально собрал UI/Go/Java/image и прошёл15steps,8history calls/2unknown, актуальный Porcupine model v2 Ok;10regressions MATCH/PASS. Это самостоятельный raw run, не подмена финального gate.
- Первый DockerLabBackendTest1/1 прошёл вrun-UZLzd7qb. Более ранний checkerbinary model v1 честно отделён от последующего актуального v2run.
- Data-driven video из successfulrun-ghj3vMmo:17frames,1600×900,H.264/yuv420p,144s; SHA256 `27cacd92c73eba0e44162907b5805c3dda27aacbd8144b746a5ce75ee48f00eb`. Все кадры просмотрены как contact sheet; это не запись браузера.
- Реальный negative probe нового startup guard: попытка начать demo в ещё строящемсяrun-4fKUtwNJ отклоненаexit2 до Docker/Gradle, с сообщением `Snapshot build has not passed or is still running`.
-280relativeMarkdownlinks и actionlint проверены; исходные два документа не изменены.

## Сбой стенда, который не засчитан как PASS

run-NMQQRWcd: ассистент начал root demo до окончания amateru build того же source snapshot. Root-owned Gradle report/cache помешали финальной записи build, exit1/AccessDeniedException. Само HTTP demo прошло, но это **не закрывает** fresh-snapshot gate. Исправление: `scripts/test-wsl.sh` записывает `build-passed.sha256` только после завершённого успешного build; demo проверяет marker и его привязку к source manifest. Выполняется новый последовательный final run. Старый failed run сохранён, не переименован и не переписан в successful.

## Разбор и воспроизведение

[SHOWCASE](../../SHOWCASE.md), [ADR011](../../adr/0011-local-showcase-and-evidence.md), [план](../../superpowers/plans/2026-12-01-m9-showcase.md). Финальные raw artifacts/manifest/video, GitHub CI и human report будут добавлены после соответствующих фактических проверок.

Последующее исправление запуска и переработка интерфейса по ручному отзыву: [usability-gates.json](usability-gates.json), [human-review.md](human-review.md). Исходные доказательстваrun4f выше сохранены отдельно от этих последующих изменений.
