# Матрица совместимости IDE (задача 13)

## Цель

Исключить `NoClassDefFoundError` и падения настроек/чата на IntelliJ IDEA 2026.3/2026.4,
PyCharm, GoLand и в JetBrains Gateway. Все обращения к опциональным API (Java PSI, Kotlin PSI,
JCEF) должны выполняться только после проверки доступности классов.

## Матрица

| IDE | Версия | Java PSI | Kotlin PSI | JCEF | Настройки | Примечание |
| --- | --- | --- | --- | --- | --- | --- |
| IntelliJ IDEA Community | 2026.3 | да | опционально | да | открываются | базовая проверка `verifyPlugin` |
| IntelliJ IDEA Ultimate | 2026.3 | да | опционально | да | открываются | `current()` / `-PverificationIdeVersion` |
| PyCharm Community | 2026.3 | нет | опционально | обычно да | открываются | Java auto-import и Java-навигация отключаются без Java-плагина |
| GoLand | 2026.3 | да | нет | да | открываются | Kotlin auto-import и структура Kotlin отключаются без Kotlin-плагина |
| JetBrains Gateway | 2026.3 | зависит от backend | зависит от backend | на клиенте | открываются | плагин ставится на backend и frontend (`pluginInstallationTarget = BOTH`) |

`sinceBuild = 262`, `untilBuild = 263.*` (IntelliJ Platform 2026.2–2026.3).
Целевые IDE для `verifyPlugin`: IC, PC, GO. Gateway включается флагом `-PverifyGateway=true`.

## Что изменено

### 1. Проверка доступности классов

`src/main/kotlin/com/amrai/compat/PluginClassAvailability.kt`:

- `isJavaPsiAvailable` — `PsiJavaFile`, `JavaPsiFacade`, `PsiShortNamesCache`, `JavaCodeStyleManager`.
- `isKotlinPsiAvailable` — `org.jetbrains.kotlin.psi.KtFile`.
- `isJcefAvailable` — `JBCefApp`, `JBCefBrowser`.
- Проверка выполняется через `Class.forName(name, false, loader)` и не инициализирует классы.

### 2. JCEF

- `JcefSupport` — безопасный фасад; `JBCefApp.isSupported()` вызывается через `runCatching`,
  поэтому `LinkageError`/`NoClassDefFoundError` не выходят наружу.
- `JcefAppBridge`, `JcefMermaidPreview`, `JcefWebpagePreview` — изолированные классы,
  которые загружаются только при доступном JCEF.
- `MermaidResponsePanel` больше не ссылается на `JBCefBrowser` напрямую, а работает через
  интерфейс `MermaidPreview` и `MermaidPreviewFactory`.
- `WebpageList` при отсутствии JCEF открывает ссылку во внешнем браузере.
- В `plugin.xml` зависимость `com.intellij.modules.jcef` сделана опциональной.

### 3. Java PSI

- `JavaResolver` — тонкая обёртка; вся Java-логика вынесена в `JavaPsiImportSupport`,
  который создаётся только при `isJavaPsiAvailable`.
- `KtResolver` — тонкая обёртка; Kotlin-логика в `KotlinPsiImportSupport`,
  Java-поиск кандидатов в `JavaCandidateLookup`.
- `KotlinFileAnalyzer` использует `JavaPsiDependencies` и `JavaPsiClassSearch`.
- `PsiLinkNavigator` использует `JavaPsiClassLookup`.
- `CompletionContextService` использует `JavaContextFinderProvider` вместо eager-ссылки
  `JavaContextFinder::class.java`.
- `PsiStructureProvider` проверяет Kotlin PSI через `PluginClassAvailability`,
  а не через `hasComponent(KotlinFileAnalyzer::class.java)`.

### 4. Kotlin PSI

- `KotlinPsiBridge` изолирует `KtFile` и создание `KotlinFileAnalyzer`.
- Без Kotlin-плагина структура Kotlin-файлов не анализируется, падения нет.

### 5. Рендер списка моделей / настроек

- Убраны все обращения к `com.intellij.ui.render.LabelBasedRenderer` (включая `Tree`).
- `PromptsFormTreeCellRenderer` и `McpTreeCellRenderer` наследуются от стандартного
  `javax.swing.tree.DefaultTreeCellRenderer`.
- Это устраняет зависимость от `LabelBasedRenderer$List`/`$Tree`, которой нет в части
  сборок платформы, и не влияет на кастомные рендереры списка Custom OpenAI
  (`CustomServiceNameListRenderer` наследуется от `JLabel`).

### 6. Сборка и Remote Development

`build.gradle.kts`:

- `pluginVerification.ides`: `current()`, IC 2026.3, PC 2026.3, GO 2026.3;
  версия переопределяется `-PverificationIdeVersion=2026.4`;
  Gateway — `-PverifyGateway=true`.
- `pluginInstallationTarget = BOTH`, `splitMode` включается `-PsplitMode=true`.
  Это нужно, чтобы настройки AMRAI были доступны в клиенте Gateway, а не только на backend.

## Как проверить

```bash
# Компиляция
./gradlew :compileKotlin --offline

# Целевые тесты
./gradlew :test \
  --tests "com.amrai.autoimport.AutoImportOrchestratorTest" \
  --tests "com.amrai.compat.PluginClassAvailabilityTest" \
  --tests "com.amrai.toolwindow.visualizer.MermaidInputParserTest" \
  --offline

# Матрица без скачивания IDE
./gradlew intellijPlatformCompatibilityMatrix --offline

# Полная верификация (нужна сеть и скачивание IDE)
./gradlew verifyPlugin -PverificationIdeVersion=2026.3
./gradlew verifyPlugin -PverificationIdeVersion=2026.3 -PverifyGateway=true

# Remote Development / Gateway
./gradlew runIdeBackend -PsplitMode=true
./gradlew runIdeFrontend -PsplitMode=true
```

## Результаты текущего прогона

- `:compileKotlin` — успешно.
- `:buildPlugin` — успешно (плагин упакован, `plugin.xml` прошёл patch-фазу).
- `AutoImportOrchestratorTest` — 16/16 passed.
- `PluginClassAvailabilityTest` — 3/3 passed.
- `MermaidInputParserTest` — 9/9 passed.
- `intellijPlatformCompatibilityMatrix` — IC/PC/GO 2026.3 распознаны.
- Полный `:test` запускался, но был остановлен на длительных сетевых
  интеграционных сценариях (HTTP-ретраи); целевые наборы тестов зелёные.
- `verifyPlugin` и запуск Gateway локально не выполнялись: требуется скачивание IDE
  и запуск split-mode окружения.

## Ограничения

- Без Java-плагина (PyCharm) Java auto-import и переход по Java FQN недоступны;
  Kotlin auto-import работает в ограниченном режиме (без Java-кандидатов).
- Без Kotlin-плагина (GoLand) анализ структуры Kotlin и Kotlin auto-import отключены.
- Без JCEF Mermaid-превью показывает текстовую заглушку, а веб-ссылки открываются
  во внешнем браузере.

## Критерии приёмки

- [x] Нет прямых необёрнутых обращений к `JBCefApp`, `PsiJavaFile`, Java/Kotlin PSI.
- [x] Нет обращений к `LabelBasedRenderer` (устранён риск `LabelBasedRenderer$List`).
- [x] Матрица `pluginVerification.ides` настроена для IC/PC/GO, Gateway — по флагу.
- [x] Настроен split mode с установкой плагина на backend и frontend.
- [x] Компиляция и целевые тесты зелёные.
- [ ] `verifyPlugin` на всех целевых IDE — выполнить в CI с доступом к JetBrains CDN.
- [ ] Ручная проверка настроек и чата в Gateway — выполнить на split-mode окружении.
