# ADR-011: локальная лаборатория и происхождение UI данных

Статус: принято как техническое решение в рамках делегированного завершения v1, 2026-12-01. [Дизайн и альтернативы](../superpowers/specs/2026-12-01-showcase-design.md).

## Решение

Отдельный Java21 `quorum-lab` повторно использует ProxiedCluster/ClientHistory и ReplayVerifier. React/TypeScript собирается Vite в статические assets; JDK HttpServer раздаёт их с того же loopback origin, что и фиксированный `/api` контракт. Node требуется при сборке, дополнительный backend framework не используется. Прямой UI→node API потребовал бы CORS/отдельного fault controller; Node backend дублировал бы уже проверенную инфраструктуру.

Действия сериализованы, node observations публикуются отдельно, HTTP не ждёт завершения всего сценария. Только фиксированные действия и десять seed directories; нет произвольных shell/container/file аргументов из браузера. Host/Origin/Sec-Fetch-Site проверяются; POST требует специального header, CORS не включён, CSP запрещает внешние scripts/frames. Это локальная защита browser boundary, не аутентификация для публичного сервера.

Live observations, simulator replay и архив M8 визуально разделены. История сохраняет unknown intervals. Log view отображает реальные границы индексов без выдуманного entry payload. MATCH не подменяет PASS. Benchmark цифры извлекаются из сохранённого aggregate.json и сопровождаются workload/ограничениями.

## Последствия и проверка

Production Raft/storage не меняются; dependency на Testcontainers остаётся в лаборатории. Backend API проверяется JUnit, UI — Vitest/jsdom, реальный full demo — HTTP/Docker/Porcupine. Computer use запрещён пользователем; браузерная визуальная/интерактивная приёмка выполняется человеком и фиксируется отдельно. Видео, если построено из raw observations, обозначается как визуализация выполненного сценария, а не запись браузера.
