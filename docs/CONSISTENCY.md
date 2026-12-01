# Согласованность и клиентские исходы

Цель KV API — linearizability: завершённым операциям можно сопоставить последовательный порядок, соблюдающий реальные интервалы вызов/ответ и правила PUT/GET/DELETE/CAS. GET проходит через Raft log; lease reads и follower-local reads в v1 отсутствуют. Доказательство для всех возможных исполнений не заявлено; [ACCEPTANCE](ACCEPTANCE.md) связывает требования с фактически выполненными сценариями.

- Лидер продвигает commit на основании quorum только через запись своего current term. Старый term на большинстве сам по себе недостаточен. Figure8 regression проверяет этот случай.
- Apply получает только committed entries, в порядке global index. Snapshot boundary не обнуляет индексы. Revision относится к изменению ключа и может иметь пропуски из-за NO_OP/GET/других записей.
- DELETE оставляет tombstone/revision, чтобы CAS не принимал старую версию после удаления и повторного создания. CAS сравнивает revision, а не только bytes значения.
- Mutation ID — UUID клиента и положительный sequence. Session хранит последний результат и canonical command. Тот же ID с другими bytes отклоняется; старый sequence не исполняется снова. Число sessions ограничено конфигурацией. Это не обещание exactly-once delivery или неограниченной dedup history.
- Timeout/потеря соединения оставляет **unknown outcome**: команда могла быть committed до потери ответа. Клиент сохраняет pending command и повторяет её, не выдавая новый ID. Unknown не равен failed/no-effect.
- Диагностические role/term/commit metrics, dashboard `/api/state`, sampled observations и содержимое сохранённой trace не являются линейризуемым чтением пользовательских данных.

Пример: CAS revision7→200 выполняется, ответ теряется. Повтор с тем же UUID/sequence/bytes возвращает исходный cached result/revision. Создание новой CAS с другим ID означает уже другую операцию: она может вернуть CAS_MISMATCH. Поэтому SDK блокирует новую mutation, пока исход предыдущей не разрешён.

Java checker и внешний Go/Porcupine используют отдельные модели, включая global revisions, tombstones, cached sessions и unknown intervals. Search budget может закончиться verdict Unknown; это не success. [VALIDATION](VALIDATION.md) описывает модель и проверенные ограничения поиска; [KV_AND_CLIENT](KV_AND_CLIENT.md) — реальные типы/код/тесты.
