# Сборка QuorumLab

M0 настроил инструменты/модули, M1–M4 добавили WAL/Raft/KV/simulator/client/checker. M5 подключил реальный gRPC/HTTP runtime и отдельные JVM/Docker tests. Зелёная сборка подтверждает только выполненные checks; конкретные гарантии и ограничения перечислены в [матрице приёмки](ACCEPTANCE.md).

## Быстрый запуск

Требуется JDK 21. Первый запуск также требует сеть для загрузки Gradle и зависимостей. Глобальный Gradle и Android Studio не нужны; проект можно открыть в VS Code.

Из корня проекта в PowerShell:

```powershell
.\gradlew.bat clean test build
```

На Linux:

```bash
./gradlew clean test build
```

Production sources есть в core/storage/transport/KV/node/client/simulator/checker; integration содержит тесты, bench пока пуст. Начальный временный M0 probe в обычную suite не включён. `:quorum-integration:test` зависит от `:quorum-node:installDist`, чтобы child JVM запускались через настоящий distribution script. Docker tests имеют отдельный task/tag и обязательный шаг Ubuntu CI.

## Что делает каждый файл

| Файл | Ответственность |
|---|---|
| `settings.gradle.kts` | Имя проекта, список десяти Java-модулей и Maven Central как общий источник зависимостей |
| `build.gradle.kts` | Общие Java/JUnit-настройки, root-задачи для всех модулей и настройки генерации Wrapper |
| `gradle.properties` | UTF-8, лимит heap процесса Gradle и локальный build cache |
| `gradlew` / `gradlew.bat` | Команда запуска Wrapper для Linux/macOS и Windows |
| `gradle/wrapper/gradle-wrapper.jar` | Bootstrap-код, который загружает и запускает нужный Gradle |
| `gradle/wrapper/gradle-wrapper.properties` | Версия, URL, тайм-аут и SHA-256 дистрибутива Gradle |
| `quorum-*/build.gradle.kts` | Назначение отдельного модуля и его специфичные зависимости |
| `.github/workflows/ci.yml` | Автоматическая сборка Windows/Linux на GitHub |

Kotlin DSL — язык файлов настройки сборки. Исходный код QuorumLab и его тесты будут на Java. Файл настройки может содержать Kotlin-выражения, но отдельный Kotlin compiler и Kotlin application plugin проекту не нужны.

## Версии и зависимости

- Gradle **9.9.0**, закреплён в Wrapper. SHA-256 ZIP: `0b00b0ffe07c4d4789c12d4935a44a7057d55774b7540bd4a3f76f336deb177a`.
- SHA-256 официального Wrapper JAR: `621008afc4f5d59357fcf06ffa644dd5aade5e091bdc363742710445f73cdaf8`.
- Java **21**: toolchain выбирает JDK 21, `options.release=21` ограничивает доступные Java API и целевой байткод. Patch-версия JDK не зафиксирована; CI выбирает доступный Temurin 21.
- JUnit BOM/Jupiter **5.14.4**. BOM согласует версии компонентов JUnit; Jupiter предоставляет `@Test`, assertions и test engine. `junit-platform-launcher` используется при запуске тестов.
- `useJUnitPlatform()` связывает Gradle Test task с JUnit Platform.
- JUnit подключён через `testImplementation` и `testRuntimeOnly`. Он доступен тестам, но не является runtime-зависимостью приложения.
- ArchUnit 1.5.1 подключён только к тестам core. `verifyCoreClasspath` запрещает любые production compile/runtime dependencies; четыре bytecode-правила проверяют границы core. Это часть обычного `test`, а значит `check`/`build` и CI.
- jqwik 1.9.3 — property tests KV. gRPC Java 1.86.0, protobuf Java/protoc 4.36.2, protobuf Gradle plugin 0.10.1 — transport module. Jackson 2.21.9 — HTTP/JSON в client/node. Testcontainers 2.0.5 — integration tests. Версии прямых зависимостей закреплены; core по-прежнему зависит только от JDK.

Пример: будущий `quorum-core/src/main/java/.../RaftCore.java` компилируется без JUnit. Тест `quorum-core/src/test/java/.../RaftCoreTest.java` сможет использовать `@Test` и `assertEquals`. Gradle строит отдельные classpath для этих двух наборов исходников.

При первом запуске Wrapper загружает ZIP и сверяет checksum; при несовпадении отказывается запускать его. Последующие запуски используют локальный Gradle cache. Wrapper JAR также проверяется `gradle/actions/setup-gradle` в CI.

## Модули

| Модуль | Будущая ответственность |
|---|---|
| `quorum-core` | Чистая логика Raft: события, переходы состояния и эффекты |
| `quorum-storage` | WAL, HardState, snapshots и recovery |
| `quorum-transport` | Сериализация и передача peer RPC |
| `quorum-kv` | Детерминированная KV state machine и deduplication |
| `quorum-node` | Runtime узла и клиентский API |
| `quorum-client` | Сессии, retries и поиск лидера |
| `quorum-simulator` | Виртуальные время, сеть и диск |
| `quorum-checker` | Независимая проверка histories и инвариантов |
| `quorum-integration` | Многопроцессные и fault-injection tests |
| `quorum-bench` | Workloads и обработка измерений |

Node объединяет core/storage/transport/KV/client; simulator использует core/KV, client/checker — KV, storage/transport — core. `api` используется, когда тип зависимости входит в публичный контракт, `implementation` — для внутренних деталей модуля. У core внешних производственных зависимостей нет. Общая Java/JUnit настройка находится в корневом скрипте; отдельный build-logic plugin пока не нужен.

`proto/raft_v1.proto` генерируется в `quorum-transport/build/generated/`; generated sources не коммитятся. `quorum-dashboard/` пока остаётся местом для React/TypeScript UI M9 и не входит в Gradle build. Запуск node distribution/Compose и отдельного dockerTest описан в [RUNNING](RUNNING.md).

## Задачи и их порядок

`clean` удаляет результаты предыдущей сборки в `build/`, `test` запускает тестовые задачи модулей, `build` собирает модули и выполняет проверки. Корневые задачи явно зависят от соответствующих задач всех десяти подпроектов. Gradle исполняет задачу один раз за один запуск, даже если она нужна нескольким зависимым задачам.

Полезные команды:

```powershell
.\gradlew.bat projects
.\gradlew.bat :quorum-core:test
.\gradlew.bat :quorum-core:dependencies --configuration runtimeClasspath
.\gradlew.bat -q javaToolchains
```

В последней команде `javaToolchains` — диагностическая задача Gradle. Она показывает найденные JDK; настройка toolchain в проекте выбирает из них Java 21. Отсутствующий JDK здесь автоматически не устанавливается.

## GitHub Actions

Workflow запускается при push, pull request и вручную. Матрица создаёт два задания: `ubuntu-latest` и `windows-latest`. Каждое получает исходники, устанавливает Temurin 21, проверяет Wrapper, настраивает Gradle cache и выполняет `clean test build`. Ubuntu дополнительно собирает Docker image и выполняет обязательный `:quorum-integration:dockerTest` без build cache.

Права workflow ограничены `contents: read`; публикации и deployment нет. Actions закреплены полными commit SHA, версии указаны комментариями. При появлении отчётов Gradle/JUnit они загружаются как artifacts на 7 дней. Отсутствие отчётов в пустом каркасе не выдаётся за прохождение продуктовых тестов. Лимит одного задания — 20 минут; устаревший запуск той же ветки/PR отменяется.

При push в ветку уже открытого PR возможны два запуска — push и pull_request. Пока это простой стандартный workflow; оптимизация триггеров возможна позже, если расход CI станет существенным.

## Проверка этого среза

Фактические результаты и команды записаны в [PROJECT_STATE](PROJECT_STATE.md). Для проверки JUnit использовался временный тест с Java 21 record pattern/switch и проверкой версии тестовой JVM. Сначала намеренно неверное ожидание делало сборку красной, затем корректное — зелёной. Probe подключался init script из игнорируемого `tmp/` и не входит в репозиторий или обычный `test`.

CI PR #1–#8 и main подтверждены на Ubuntu/Windows. M4 добавил 48 JUnit/property cases; одна jqwik property выполняет 500 trials. M5 добавил 21 обычный случай + отдельный Docker case: Linux 356/356 и Docker 1/1, Windows 342 registered / 318 non-skipped / 24 Linux skips. Последние Windows/WSL builds выполнены без build cache. CI M5 ожидает push; отчёты собираются workflow.

Первоначальная WSL-сборка выполнялась из `/mnt/c`. Теперь [test-wsl.sh](../scripts/test-wsl.sh) создаёт отдельный снимок на ext4 и выполняет `clean test build --no-build-cache`. В quorum-storage и quorum-integration java.io.tmpdir направлен в module build/tmp/test-files: системный /tmp может быть tmpfs. Linux-тесты проверяют путь/FS, WAL crash boundaries и связку RaftNode/Storage/recovery. Это проверка API/протокола/process crash, не hardware power loss. [Разбор WAL](WAL_STORAGE.md), [выборы](ELECTIONS.md).

## Официальные источники

- [Gradle Wrapper и проверка checksum](https://docs.gradle.org/9.9.0/userguide/gradle_wrapper.html).
- [Совместимость Gradle и Java](https://docs.gradle.org/9.9.0/userguide/compatibility.html).
- [JUnit 5.14.4](https://docs.junit.org/5.14.4/overview.html).
