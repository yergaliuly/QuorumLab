# ADR-010: независимые истории, реальные faults и измерения

Дата: 1 декабря 2026. Статус: принято в пределах согласованного M8; результаты gates фиксируются отдельно.

## Контекст

Симулятор M7 проверяет заданную модель отказов и точный replay. Для release нужны дополнительная независимая модель KV, реальные процессы/сеть/диск и измеряемая производительность. Ни число тестов, ни coverage сами по себе не доказывают корректность Raft.

## Решение

Экспортировать полные клиентские invocation/response intervals в строгий versioned JSON. Неизвестные исходы остаются открытыми. Отдельный инструмент Go + Porcupine1.3.1 реализует KV/session semantics независимо от Java state machine. По ключам историю не разделять: global revisions и sessions связывают ключи. Native Unknown/timeout/ошибка процесса не превращаются в Ok.

После проверки входных данных использовать точное intern-представление opaque values. Полные canonical strings определяют равенство, empty и absent различаются. Исходный input и его SHA сохраняются. Это уменьшает стоимость перебора состояний без изменения рассматриваемых порядков или переходов модели.

Отсекать ветви, которые увеличивают global revision, пропустив revision ещё не применённой успешной mutation из наблюдаемой истории. Такое первое применение уже нельзя будет добавить позже; cached replies требуют его более раннего наличия. Сравнение с исходной моделью без этого pruning и отдельные unknown/cached regressions проверяют границу оптимизации.

Для завершённых GET учитывать оставшиеся наблюдения конкретного key/revision. Переход ключа к большей revision до размещения его старого чтения тоже создаёт невозможную ветвь. Это служебные obligations поиска; их нет в product state, они не упорядочивают чтения разных ключей. Сохраняются actual histories write-heavy/read-heavy для regression checker.

Testcontainers fixture владеет только своими тремя узлами, volumes, private network и Toxiproxy. Шесть directed peer links допускают асимметричные разрывы. Отдельный proxy клиентского ответа проверяет cached CAS после неизвестного исхода и смены лидера. ENOSPC вводится реальным заполнением ограниченного tmpfs; это проверка обработки ошибки, а не доказательство устойчивости tmpfs. Peer ports не публикуются; HTTP/control — только127.0.0.1.

Метрики снимаются в адаптерах фактических I/O: NIO bytes, file force, directory force, полный persist, protobuf payload bytes, CPU/RSS. Часы и метрики не попадают в pure RaftCore. Histogram bucket bounds явно отличаются от точных percentiles клиентских samples. Snapshot/manifest/identity bytes и физический трафик устройства не включаются в WAL byte counter.

Нагрузка использует настоящий Java SDK, один session на клиента, неизменную команду при retry. Все setup/warmup/unknown operations сохраняются для checker. Throughput считает успешные ответы внутри окна; latency включает поздние успешные ответы операций, начатых внутри окна. Deadline/campaign limit не означает выполненную работу. Каждый запуск создаёт новый каталог с raw data, configs, source/checker/image fingerprints и hashes.

Продолжение матрицы создаёт отдельный suffix-run. Старый INCOMPLETE не переписывается. Полный aggregate требует72 уникальных комбинации, одинаковые workload settings/runtime images, пересчёт raw data и новую независимую проверку каждой истории. Профилирование JFR выполняется отдельным instrumented запуском и не смешивается с baseline.

JaCoCo измеряет фактические core classes через test JVMs всех модулей, без исключения неудобных ветвей. Неинструментированные child/Docker JVM не учитываются. Coverage90%line/80%branch — дополнительный gate, вместе с meaningful unit/property/real-process scenarios.

## Следствия и границы

Go, Python, Toxiproxy, Testcontainers и JaCoCo — инструменты проверки; product backend остаётся Java. Реальные schedules невоспроизводимы по одному seed, поэтому сохраняются фактические histories. Короткая локальная performance matrix описывает конкретный стенд; опубликованные цифры не являются SLA. Недостигнутые ориентиры требуют profiling, а не ослабления fsync/consistency.

Linux ext4/process kill/ENOSPC и виртуальные crash phases — разные свидетельства. Физическое отключение питания не проверялось. External checker подтверждает принятые конечные histories в своей модели, а не все возможные исполнения.

Ссылки: [VALIDATION](../VALIDATION.md), [BENCHMARKS](../BENCHMARKS.md), [дизайн M8](../superpowers/specs/2026-12-01-deep-validation-design.md).
