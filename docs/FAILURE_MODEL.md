# Модель отказов и ограничения v1

Система предполагает три fixed non-Byzantine voters и корректную реализацию runtime/storage platform. Поддерживаемая проверенная filesystem-среда — Linux/ext4 в сохранённых manifests. Узлы могут останавливаться и перезапускаться; сообщения задерживаются, теряются, дублируются, переупорядочиваются; возможны partitions, ошибки I/O и ENOSPC. Стабильное большинство и завершающиеся I/O позволяют ожидать прогресс при дальнейшей доставке сообщений. Ограниченное время election при произвольных faults не гарантируется.

**Диск.** WAL/checkpoint ordering использует force, atomic replacement и отдельный directory force. Повреждение опубликованного состояния приводит к fail closed; нельзя молча выбрать старый snapshot и выдать более старое состояние за текущее. Неполный неопубликованный tail обрабатывается по документированной policy. Process halt tests, injected IOException и virtual durable phases проверяют конкретные границы. Физическое выключение питания/контроллер/SSD cache не тестировались; эти гарантии не заявлены. [WAL_STORAGE](WAL_STORAGE.md), [SNAPSHOTS](SNAPSHOTS.md).

**Сеть.** Toxiproxy управляет направленными TCP streams; packet-loss toxic не является измерением IP packet loss. gRPC receipt подтверждает enqueue, durable protocol response приходит отдельно. Неаутентифицированные endpoints предназначены только для loopback/изолированной Docker-сети. TLS/auth, Byzantine faults и публичный production deployment не входят в v1.

**Клиент.** Потерянный ответ оставляет unknown outcome. Подтверждённые записи должны переживать рассматриваемые crash/recovery сценарии; наблюдение тайм-аута не доказывает отсутствие commit. Сессии ограничены, dedup хранит последний reply, а не бесконечную историю. Подробности — [CONSISTENCY](CONSISTENCY.md).

**Производительность.** Correctness сохраняется ценой последовательного persistence и ограниченного admission. В опубликованном target32clients/1KiB PUT получены47.2writes/s иp95≈2476ms; ориентиры100writes/s/200ms не достигнуты. Есть raw matrix72cells, отдельный повтор и JFR. Нельзя переносить эти цифры на другое железо/FS/workload. [BENCHMARKS](BENCHMARKS.md).

**За пределами v1:** dynamic membership, sharding, SQL, LSM-tree, многоцентровая эксплуатация, lease/read-index оптимизации, batching/pipelining, автоматическое восстановление после произвольной коррупции и математическое доказательство корректности. UI и автоматические проверки не заменяют обязательную человеческую воспроизводимость demo.
