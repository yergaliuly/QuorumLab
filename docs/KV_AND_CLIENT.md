# M4: как журнал превращается в key-value хранилище

Raft M3 согласовывает последовательность байтов. Теперь [KvStateMachine](../quorum-kv/src/main/java/io/github/yergaliuly/quorumlab/kv/KvStateMachine.java) понимает, что означают эти байты: PUT, GET, DELETE и CAS. Ядро Raft по-прежнему не знает о ключах и значениях.

## Применение команды

Вход — committed LogEntry с последовательным index. CommandCodec читает versioned binary command; state machine меняет map и session cache, затем возвращает KvResult. NO_OP только двигает lastApplied. Replayed uncommitted suffix применять запрещено — за выбор committed prefix отвечает driver.

```text
index 2: PUT x=7, client A, seq=1 -> OK, revision=2
index 3: GET x                   -> value=7, revision=2
index 4: DELETE x, A, seq=2       -> OK, tombstone revision=4
index 5: CAS x expected=2, A/3    -> CAS_MISMATCH, revision=4
index 6: CAS x expected=4, A/4    -> OK, новое значение revision=6
```

Revision — версия конкретного ключа, равная индексу его последнего успешного изменения. Она не обязана идти подряд: GET, NO_OP и неуспешный CAS тоже занимают места в Raft-log.

Tombstone означает «ключ удалён, но его версия известна». Без него удаление стерло бы revision, и старый CAS мог бы принять новый ключ за старый — это проблема ABA. Never-seen key имеет revision=0; ранее удалённый — revision своего tombstone.

## Повтор после потери ответа

Пусть A/seq=1 выполнил PUT и получил revision=2, но сеть потеряла ответ. Позже B изменил тот же ключ на revision=5. Повтор A/seq=1 обязан вернуть прежний ответ revision=2 и сохранить значение B.

Для этого map clientId→session хранит последний seq, SHA-256 canonical command и KvResult. Same seq/same hash возвращает этот результат. Same seq с другими bytes — REQUEST_CONFLICT. Seq ниже последнего — STALE_SEQUENCE; пропуск следующего — OUT_OF_ORDER. CAS_MISMATCH тоже кэшируется: повтор не должен внезапно стать успешным после изменения ключа.

SHA-256 здесь служит сравнению payload. Он не аутентифицирует клиента. UUID задаёт session identity; HTTP security не появляется от наличия UUID.

## SDK

[KvClient](../quorum-client/src/main/java/io/github/yergaliuly/quorumlab/client/KvClient.java) хранит одну pending command и её закодированные bytes. Вызов put/delete/cas/get делает ограниченное число transport attempts. NOT_LEADER подсказывает другой endpoint; неизвестный hint не уводит запрос на чужой адрес. Ошибка связи после отправки означает OUTCOME_UNKNOWN.

После такого ответа `retry(attempts)` повторяет тот же pending request. SDK не увеличивает seq и не разрешает другую mutation до терминального результата. Это защищает от двух различных операций, замаскированных под retry. GET тоже сериализован с запросами этой сессии, но mutation seq не расходует.

В M4 transport — Java interface. Тесты подключают виртуальный кластер; HTTP-реализация появится в M5. `Completed` выдаётся только после quorum и локального apply, а не после ProposalQueued.

## Как проверяем согласованность

Равенство конечных map недостаточно: устаревший GET мог произойти посередине. [LinearizabilityChecker](../quorum-checker/src/main/java/io/github/yergaliuly/quorumlab/checker/LinearizabilityChecker.java) получает invocation/completion intervals и наблюдаемые ответы. Он ищет последовательный порядок, который совпадает с реальным порядком неперекрывающихся операций и собственной KV-моделью.

Если PUT завершился до начала GET, GET должен видеть эту запись или более новую. Если операции пересекались, допустимы несколько порядков. Запрос с неизвестным исходом может оказаться выполненным либо пропущенным — timeout не задаёт верхнюю границу его возможного выполнения.

Checker ограничен 18 операциями и бюджетом состояний. Если перебор не завершён, ответ INCONCLUSIVE. Нельзя показывать его как успех. Это внутренний checker коротких историй; внешний Porcupine и широкие traces предусмотрены M8.

## Инструменты и реальные проверки

Использованы Java records/Optional/TreeMap, immutable Bytes и strict UTF-8 codec. JDK MessageDigest вычисляет hash. jqwik 1.9.3 — новая **тестовая** библиотека: 500 generated scripts с фиксированным seed=20261201 сравнивают KV с независимой map-моделью и replay; при ошибке она может уменьшить последовательность до короткого примера. [Официальное руководство](https://jqwik.net/docs/1.9.3/user-guide.html).

JUnit проверяет конкретные границы/ошибки; симулятор — quorum, failures, retry и concurrency; реальные Linux WAL tests — восстановление bytes и cached responses. Fresh Windows/WSL сборки прошли; числа и evidence перечислены в [ACCEPTANCE](ACCEPTANCE.md).

При review найден пропуск: logical image принимал cached successful mutation с revision=0 или read-value. Отрицательный тест упал, validation усилена, финальный suite прошёл. Отдельно намеренно отключалась dedup: тесты обнаружили повторный PUT с новой revision и повторный CAS, изменившийся из mismatch в success. Неправильная версия не включена в коммит.

Следующий M5 подключает те же core/KV/storage к настоящим gRPC peers, HTTP SDK и трём JVM. Durable snapshots и compaction остаются M6.
