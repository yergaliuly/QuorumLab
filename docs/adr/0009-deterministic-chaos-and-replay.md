# ADR-009: phase-driven storage, full trace и exact replay

Дата: 1 декабря 2026. Статус: принято как реализация согласованного M7 в пределах v1; gates фиксируются отдельно.

## Контекст

M2–M6 уже используют детерминированный driver и safety oracles. Завершение M7 требует полного fault contract и переносимых артефактов. Отдельный симулятор продублировал бы driver; перехват реальных файловых syscall потребовал бы приостанавливаемого FileWal и усложнил бы модель.

## Решение

Расширить RaftSimulation. VirtualWal использует реальные WalCodec/WalState и независимый replay фактических bytes. Buffered/forced/published состояния и completion разделены событиями. Snapshot candidate publication отделена от application restore. Реальный storage adapter не подменяется моделью.

NetworkProfile работает на directed links, использует отдельный seeded RNG и записывает решения drop/duplicate/delay. Pause буферизует due events в FIFO; resume оборачивает доставку incarnation, crash сбрасывает очередь. Все очереди и сценарии ограничены явными бюджетами.

Canonical trace хранит полный payload и полный порядок, а не DTO.toString(). Внешний artifact adapter записывает typed actions/history/checker/images/manifest; engine не использует часы или filesystem для решений. Fingerprint production class names/bytes одинаков для directory/JAR. Replay требует совместимого build/schema/dependencies и точного совпадения каждого артефакта после повторного исполнения.

Unknown client outcomes остаются открытыми. INCONCLUSIVE, runtime failure и incomplete campaign отличаются от PASS. MATCH означает воспроизведение, в том числе ошибки. Существующий independent bounded checker сохраняется; внешний checker — M8.

PR gate — exhaustive 100 seeds и десять full saved traces. Nightly — реально выполненный диапазон 10000, per-seed verdict/hash и полные cases для failures. Сохранённые контрольные сценарии не объявляются найденными counterexamples. Исходные failures не удаляются ради сокращённого/minimized примера.

## Следствия

Модель может исследовать crash между force и manifest publication без реального ожидания. Появились дополнительные scheduler events, поэтому тесты свойств должны ждать конкретное состояние, а не угадывать фазу фиксированным числом steps.

Изменение production bytecode меняет fingerprint; regression fixtures обновляются осознанно после review поведения и повторных проверок. Наличие совпавшего final KV не заменяет replay. Git HEAD и JVM — provenance, actual class fingerprint — идентификатор исполняемого кода, включая локальные незакоммиченные изменения.

Лаборатория не эмулирует конкретный filesystem или физическое отключение питания. Реальные Linux gates и будущие M8 process/network/benchmark checks остаются обязательными.

Ссылки: [дизайн](../superpowers/specs/2026-12-01-chaos-lab-design.md), [план](../superpowers/plans/2026-12-01-m7-chaos-lab.md), [учебное руководство](../CHAOS_LAB.md).
