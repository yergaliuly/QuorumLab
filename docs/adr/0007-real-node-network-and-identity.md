# ADR-007: реальные узлы, transport receipt и постоянная конфигурация

Дата: 2026-12-01. Статус: принято как реализация согласованного v1 по поручению полного завершения.

## Контекст

M0–M4 проверяли pure core, storage и KV. Реальная сеть добавляет параллелизм, повторные подключения, таймауты, ограниченные очереди и идентичность процесса после restart. Простой ответ gRPC до disk force мог бы нарушить persist-before-response. Ответ HTTP на ProposalQueued мог бы превратить admission в ложный успех.

## Решение

1. Protobuf Envelope v1 включает clusterId, from/to, version и SHA-256 fingerprint отсортированных voter IDs + applicationId. applicationId фиксирует KV schema v1 и maxSessions. Имена/лимиты валидируются до core. Это совместимость конфигурации, не аутентификация.
2. Unary Deliver возвращает Receipt после enqueue. Четыре Raft RPC, включая ответы, идут отдельными envelopes. Только core решает, когда после durable completion выпустить VoteResponse/AppendResponse.
3. Один event loop владеет RaftNode. Очередь входа bounded/fair; внешняя перегрузка отвергается. Последовательные WAL/apply workers возвращают completion с ожиданием свободного места; успешная запись не теряется из-за offer=false. Таймеры отменяются при перевзводе; stale IDs дополнительно проверяет core.
4. HTTP success разрешён после matching ApplyCompleted/index/term/command. Timeout admitted request — OUTCOME_UNKNOWN, без отмены записи. SDK держит payload/clientId/seq и ограничивает время всей HTTP попытки, включая тело ответа.
5. NodeData владеет WAL lock. Identity v1 содержит clusterId/nodeId/три voter IDs/applicationId/boot counter и CRC32C. Перед сетью: temp write → force → atomic rename → directory force. Boot counter увеличивается каждый запуск. Изменение maxSessions или membership на существующем dataDir отклоняется, чтобы replay не изменил смысл истории. Порты/адреса/timing можно изменить при сохранении logical IDs.
6. JDK HttpServer + Jackson 2.21.9 дают bounded API v1 без framework container. Тело ≤100000 bytes, key ≤256 UTF-8 bytes, value ≤65536, строгие JSON/UUID/int64/Base64. Production NodeMain задаёт лимиты соединений, заголовков и времени приёма/ответа JDK server; это вспомогательные runtime bounds, не Raft liveness guarantee.
7. Контейнер работает UID/GID 10001, данные в Linux volume. Отдельный bridge с DNS aliases для трёх peers; gRPC порт не публикуется, HTTP host bindings только 127.0.0.1. internal=true отвергнут после реального Docker 29 теста: port publication отсутствовала. Исходящий трафик bridge не блокируется. Публичная эксплуатация plaintext API/peers не поддерживается.

## Последствия и ограничения

- Нет бизнес-ответа на факт доставки/записи одного узла; 2/3 и current-term rule остаются в core.
- Reconnect/retry обеспечивают возможность прогресса при восстановлении условий, не bounded election time.
- Identity не допускает случайного reuse dataDir другим узлом/кластером; оператор обязан не клонировать voter identity в два одновременно работающих процесса. Byzantine nodes и аутентификация вне модели v1.
- Запуск persistent NodeMain поддерживается на Linux local filesystem. Windows используется для разработки и portable tests. Ни kill JVM, ни chmod failure не доказывают физический power loss.
- До M6 журнал не компактизируется, стартовый KV replay начинается с index 1. Public API/schema release совместимость вне зафиксированного v1 пока не обещается.

## Свидетельства

EnvelopeCodecTest, GrpcTransportTest, NodeConfigTest, NodeDataTest, NodeRuntimeTest, HttpKvCodecTest, HttpClientTransportTest, HttpApiTest, ProcessClusterTest и отдельный DockerClusterTest. Фактические итоговые runs — [журнал выполнения](../EXECUTION_LEDGER.md).
