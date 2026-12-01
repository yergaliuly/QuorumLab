# Запуск локального кластера

Требования: Java 21, Gradle Wrapper из репозитория, Linux Docker Engine с Compose. Windows/VS Code остаётся основным checkout. Дисковые гарантии относятся к проверенному Linux local filesystem; persistent NodeMain специально отказывается стартовать на Windows.

## Docker Compose из PowerShell / WSL

В корне checkout подготовить portable Java distribution:

```powershell
.\gradlew.bat :quorum-node:installDist --no-daemon
wsl.exe -d Ubuntu -u root --cd /mnt/c/Daniyar/MyProjects/MyOwn/QuorumLab --exec docker compose -f deploy/compose.yml up -d --build
```

На нашем стенде доступ к Docker socket есть у root, поэтому команда WSL явно выбирает его; группы пользователя и права socket не меняются. В другой Linux-среде с доступным Docker достаточно `./gradlew :quorum-node:installDist`, затем `docker compose -f deploy/compose.yml up -d --build`.

Три API: http://127.0.0.1:8101, :8102, :8103. Peer gRPC не публикуется на host. Compose создаёт отдельную bridge-сеть и три persistent volumes; данные не хранятся в Windows checkout. Bridge не является запретом исходящего интернета. Доступ к Docker daemon и самой машине предполагается доверенным.

```powershell
Invoke-RestMethod http://127.0.0.1:8101/v1/status
wsl.exe -d Ubuntu -u root --cd /mnt/c/Daniyar/MyProjects/MyOwn/QuorumLab --exec docker compose -f deploy/compose.yml logs --tail 20
```

Status содержит role/term/leaderId/commitIndex/lastApplied/queues/RPC/WAL counters; он диагностический. `/metrics` выдаёт numeric counters/gauges в Prometheus text format. Structured JSON logs фиксируют смену роли, startup/shutdown и ошибки. Status не заменяет linearizable `GET /v1/kv/{key}`.

## Пример API

Сначала выбрать LEADER по `/v1/status`; переменная `$leader` ниже — его localhost API. Payload Base64 позволяет хранить произвольные bytes, не только текст.

```powershell
$leader = 'http://127.0.0.1:8101'
$clientId = [guid]::NewGuid().ToString()
$headers = @{ 'X-Client-Id' = $clientId; 'X-Request-Seq' = '1' }
$body = @{ valueBase64 = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes('Java')) } | ConvertTo-Json
Invoke-RestMethod -Method Put -Uri "$leader/v1/kv/course" -Headers $headers -ContentType 'application/json' -Body $body
Invoke-RestMethod "$leader/v1/kv/course"
```

Ручной пример не реализует SDK retry. NOT_LEADER/BUSY можно повторить; при OUTCOME_UNKNOWN повторяют ровно те же id/seq/payload. Новый seq разрешён после терминального результата. В Compose leaderHint использует DNS aliases контейнеров; внешний SDK игнорирует неизвестный hint и перебирает заданные localhost endpoints.

| Запрос / исход | HTTP |
|---|---|
| GET/PUT/DELETE/CAS успешно | 200, code OK, revision; GET дополнительно valueBase64 |
| Ключ отсутствует | 404 KEY_NOT_FOUND; revision 0 или tombstone revision |
| CAS не совпал | 412 CAS_MISMATCH с текущей revision |
| Другой лидер | 409 NOT_LEADER, optional leaderHint |
| До admission: перегрузка/узел unavailable | 503 BUSY/NO_QUORUM |
| Timeout после возможного admission | 504 OUTCOME_UNKNOWN |
| Invalid input / protocol sequence | 400 INVALID_ARGUMENT/STALE_SEQUENCE/OUT_OF_ORDER/REQUEST_CONFLICT |
| Лимит новых sessions | 503 SESSION_LIMIT; результат не потребляет seq |

CAS: `POST /v1/kv/{percent-encoded-key}/cas` с JSON `expectedRevision` (nonnegative int64) и `valueBase64`, теми же mutation headers. DELETE без body. Key ≤256 UTF-8 bytes, value ≤64 KiB. Duplicate JSON fields, неизвестные поля, дробные revisions и некорректный UTF-8 отклоняются. Пустое value разрешено; пустой key — нет.

## Остановка и сохранение данных

```powershell
wsl.exe -d Ubuntu -u root --cd /mnt/c/Daniyar/MyProjects/MyOwn/QuorumLab --exec docker compose -f deploy/compose.yml down
```

`down` сохраняет named volumes. Следующий `up` восстанавливает WAL/KV/session results. Не удалять volumes для обычного restart. Нельзя переназначать существующий dataDir другому clusterId/nodeId/membership или менять maxSessions: startup отклонит несовместимую конфигурацию.

M6 добавляет snapshots и автоматически принимает существующий M5 dataDir. Для обновления остановите все три узла, соберите одинаковую новую image и запустите с прежними volumes. M5 envelope v1 и M6 envelope v2 намеренно несовместимы; rolling upgrade смешанного кластера не поддерживается.

В `.properties` доступны `snapshotEntries=10000` и `snapshotBytes=16777216`. При достижении любого порога по applied/committed suffix узел сохраняет image и удаляет заменённый префикс WAL. Пороги можно менять без изменения identity. `snapshotBytes` считает payload retained entries, это не размер всего dataDir. Для тестовой демонстрации можно уменьшить snapshotEntries, например до 16; частые snapshots увеличивают I/O и периоды BUSY. Не удаляйте отдельные manifest/WAL/snapshot files вручную.

`/v1/status` и `/metrics` дополнены snapshotIndex/snapshotTerm/snapshotBytes, retainedEntries, snapshotCreatedCount/snapshotInstalledCount, snapshotReceivedBytes, snapshotNanos и snapshotFailures. Status также показывает snapshotInProgress. Counts/duration относятся к текущему процессу; durable boundary сохраняется между запусками. Устройство и ограничения — [SNAPSHOTS](SNAPSHOTS.md).

## Проверки

```powershell
.\gradlew.bat clean test build --no-daemon --no-build-cache
wsl.exe -d Ubuntu --cd /mnt/c/Daniyar/MyProjects/MyOwn/QuorumLab --exec bash scripts/test-wsl.sh
```

WSL script печатает путь свежего ext4 snapshot и сохраняет environment/source manifest/build log. Там `ProcessClusterTest` запускает три JVM с отдельными портами/dataDir; это не три объекта внутри одного процесса. `NodeRuntimeTest` отдельно проверяет runtime wiring в одной JVM.

Docker gate запускается явно в Linux после image build:

```bash
docker build -t quorumlab:local -f deploy/Dockerfile quorum-node/build/install/quorum-node
bash scripts/setup-validation-go.sh
bash scripts/test-porcupine.sh
./gradlew :quorum-integration:dockerTest --no-daemon --no-build-cache \
  "-PexternalChecker=$PWD/validation/porcupine/build/quorumlab-porcupine"
```

Отсутствующий Docker или executable checker — ошибка этого gate. Обычный test исключает tags docker/external; CI Ubuntu обязательно выполняет оба gate отдельными шагами. Тесты создают временные отдельные сети/volumes, публикуют API/control на случайных localhost портах и удаляют только собственные контейнеры. M8 Toxiproxy управляет шестью направленными peer-соединениями; histories, фактические faults, configs и node logs остаются в `quorum-integration/build/reports/network/`. Go нужен только для независимого checker, backend остаётся Java. Физическое отключение питания этими тестами не моделируется.
