# 01 — GitHub Actions CI (`testDebugUnitTest` + `assembleDebug`)

**What to build:** Добавить автоматическую проверку проекта в GitHub Actions на каждый `push` и `pull_request` в ветку `main`. Пайплайн поднимает стандартное Linux-окружение с JDK 21 и Android SDK, прогоняет всю JVM unit-сюиту (`testDebugUnitTest`) и проверяет сборку debug APK (`assembleDebug`), чтобы любая регрессия или поломка сборки ловилась сразу.

**Blocked by:** None — can start immediately

**Status:** done

- [x] Создан workflow GitHub Actions, запускающийся на `push` и `pull_request` в `main`
- [x] Workflow настраивает JDK 21, кэширование Gradle и выполняет `testDebugUnitTest` и `assembleDebug`
- [x] Сборка в CI не требует секретного локального файла окружения (при необходимости корректно подхватывает Android SDK из окружения раннера)
- [x] Локальный прогон `testDebugUnitTest` и `assembleDebug` остаётся зелёным без изменений поведения приложения
