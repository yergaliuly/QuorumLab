# Independent Porcupine checker

Этот инструмент — отдельная Go-модель поверх [Porcupine v1.3.1](https://github.com/anishathalye/porcupine/tree/v1.3.1). Он не вызывает Java KvStateMachine и не использует её вычисленный результат как oracle. Backend остаётся Java21; Go нужен только для проверки историй.

## Контракт

Вход — schema1 JSON, записанный ExternalHistoryCodec. `call`/`return` — уникальные позиции событий одного recorder, а не wall-clock timestamps. `return:null,result:null` означает неизвестный исход. Result value `null` отличается от empty base64 string: PUT не возвращает значение, GET может вернуть пустое значение.

Model хранит cells/tombstones, global increasing revision и session last command/result. Нельзя разделять историю по ключам: один client ID и global revision связывают ключи. Повтор CAS после чужого PUT обязан вернуть исходный cached result и не менять новое значение.

После строгой проверки исходного JSON непустые значения получают точные внутренние идентификаторы (`exact-interned-v1`). Словарь сравнивает полные исходные строки; это взаимно однозначная замена, без усечения или вероятностного hash-сравнения. Модель использует opaque values только для равенства, поэтому переходы сохраняются. Empty value и отсутствие value остаются различными. Исходный history не меняется, SHA report относится к его полным байтам. Это устраняет повторное хеширование64KiB значений при поиске linearization; отдельная regression проверяет реальное263-operation расписание с большими значениями.

Оптимизация поиска `observed-mutations-and-reads-v2` использует два необходимых условия. Если история содержит успешную mutation с revision R, первое применение этой команды обязано существовать при R: нельзя перепрыгнуть ещё не достигнутую R большей mutation. Поздний cached retry разрешён после первого применения, включая unknown исход. Для каждого завершённого GET(key, R) модель также хранит оставшееся число таких наблюдений: этот ключ нельзя перезаписать revision выше R, пока чтение не помещено в linearization. Revisions разных ключей при этом не смешиваются. GET не имеет cached result, а revision tombstone тоже не откатывается назад.

Эти ограничения отсекают только невозможные ветви; invocation/response intervals и множество допустимых порядков сохранены. Проверка сравнивается с исходной моделью без pruning на51 небольшом positive/negative случае. Отдельные regressions сохраняют реальные413-operation write-heavy и355-operation read-heavy/failover истории32 клиентов. Unknown/cached outcomes, повторные чтения и старое значение другого ключа проверяются отдельно.

Unknown interval продлевается после всех наблюдённых событий. `NondeterministicModel` допускает отсутствие эффекта или законное применение неизвестной команды в этом интервале. Например, timeout PUT, затем GET отсутствующего ключа, затем GET записанного значения может быть корректной историей: PUT мог примениться между GET. Deadline не означает «запись точно не произошла». Для неизвестной revision рассматриваются наблюдённые result/expected revisions и минимальная следующая; это сохраняет необходимые отношения, не предполагая непрерывности Raft indexes.

Native verdicts: `Ok`, `Illegal`, `Unknown`. Последний означает исчерпание бюджета, не доказательство корректности или нарушения. Adapter дополнительно не принимает результат, пришедший позже внешнего deadline. Нулевой/unbounded timeout отвергается.

JSON decoder ограничивает размеры/глубину, отвергает duplicate/missing/unknown fields, дробные event positions, дубликаты событий, некорректный UUID/base64 и unpaired UTF-16 escapes. Последняя проверка нужна потому, что стандартный Go decoder иначе заменяет некорректный символ; идентичность ключа не должна меняться при экспорте из Java.

## Проверка в WSL

Из корня Windows checkout через WSL:

```powershell
wsl.exe -d Ubuntu --cd /mnt/c/Daniyar/MyProjects/MyOwn/QuorumLab --exec bash scripts/setup-validation-go.sh
wsl.exe -d Ubuntu --cd /mnt/c/Daniyar/MyProjects/MyOwn/QuorumLab --exec bash scripts/test-porcupine.sh
```

Первый script устанавливает официальный Go1.27.4 в `$HOME/.local/share/quorumlab/toolchains/go1.27.4`, сверяет SHA256 и сохраняет download. Глобальный PATH не меняется. Второй выполняет `go mod verify`, Go tests, build с `-trimpath` и обязательный Gradle `:quorum-integration:externalTest`. При другом расположении задаётся `QUORUMLAB_GO=/absolute/path/to/go`. Отсутствие checker не является skip.

CLI созданного executable:

```bash
validation/porcupine/build/quorumlab-porcupine \
  --history path/history.json --report path/new-report.json \
  --html path/new-history.html --timeout-ms 2000
```

Выходы должны быть новыми. Exit0 — `Ok`, exit1 — `Illegal` или `Unknown`, exit2 — ошибка input/tool/I/O. JSON report сохраняет SHA исходной истории, версии model/Porcupine/Go, actual operation counts, unknown count и elapsed/deadline. HTML содержит действительную историю и найденную/частичную linearization.

Go unit tests проверяют positive/negative histories, cached CAS, session limits, revisions, unknown outcomes, JSON и CLI; Java externalTest сверяет100 M7 fault histories с обоими независимыми checker и запускает отдельный negative case потери подтверждённой записи. Reports/HTML сохраняются в `quorum-integration/build/reports/external/run-*` до cleanup теста.

Запуск этой чистой history-проверки из `/mnt/c` не является filesystem durability gate. Реальные WAL/ENOSPC/process tests выполняются отдельно на свежем Linux/ext4 стенде; итоговые внешние checks также повторяются из его source snapshot.

Зависимость Porcupine лицензирована MIT; версия и module checksum закреплены в go.mod/go.sum. Код модели — часть QuorumLab под корневой MIT license.
