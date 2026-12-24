# CircuitLab (Bushmonidze_MC)

Мобильный редактор и симулятор электрических схем на Android (Jetpack Compose,
материал MVP из ТЗ): рисование схемы пальцем, запуск DC/транзиентного расчёта
(MNA, метод Гаусса, обратный Эйлер), подсветка тока по проводам, показания
вольтметров/амперметров, горящий светодиод, сохранение проектов в JSON,
три готовых примера. Интерфейс — на русском.

## Возможности

- **Палитра**: резистор, источники напряжения/тока, конденсатор, катушка,
  диод, светодиод, выключатель, вольтметр, амперметр, земля, режим провода.
- **Редактор**: выбор тапом, перетаскивание с привязкой к сетке, поворот,
  удаление, правка номиналов, отмена/возврат (undo/redo).
- **Симуляция**: кнопки «Запуск»/«Остановить»; DC-анализ MNA (Гаусс с выбором
  ведущего элемента, кусочно-линейная модель диода: Vth = 1.8 В (LED) /
  0.7 В (диод)); транзиентный анализ методом обратного Эйлера с шагом 1 мс
  (модели конденсатора/катушки — companion-схемы).
- **Физика по проводам**: провода — элементы с сопротивлением 1 мкОм, поэтому
  по ним считается реальный ток; при |I| > 1 мкА провод светится, направление
  тока отмечено стрелкой. Светодиод горит при токе ≥ 0.1 мА.
- **Ошибки без падений**: нет земли, разомкнутая цепь, короткое замыкание,
  некорректный номинал, пустая схема — понятные сообщения на русском.
- **Хранение**: проекты — JSON-файлы в `filesDir/projects/`; при первом
  запуске создаются три примера из ТЗ (делитель, LED + резистор, зарядка RC).

## Стек

AGP 8.13.2 · Kotlin 2.3.21 · Compose 1.11.4 / Material3 1.4.0 ·
Gradle 8.13 · JDK 17 (target) / 21 (сборка) · compileSdk/targetSdk 36,
minSdk 26 · kotlinx-serialization-json 1.9.0 (ручное сопоставление
JsonElement, без кодогенерации) · JUnit 4.

## Сборка

```bash
export JAVA_HOME=/path/to/jdk21
export ANDROID_HOME=/path/to/android-sdk   # platforms/android-35,36 + build-tools/35.0.0
./gradlew assembleDebug
./gradlew testDebugUnitTest   # 8 физических тестов
./gradlew lintDebug
```

В офлайн-окружении песочницы используются дополнительно:

```bash
export CIRCUITLAB_OFFLINE_MAVEN=file:///path/to/local-maven
./gradlew assembleDebug --offline -Pandroid.builder.sdkDownload=false
```

`CIRCUITLAB_OFFLINE_MAVEN` подключает локальное Maven-зеркало вместо
google()/mavenCentral(); без переменной сборка идёт по стандартным
репозиториям. Зависимости в `app/build.gradle.kts` закреплены через
`constraints{}` версиями, присутствующими в зеркале.

## Структура

```
app/src/main/java/com/circuitlab/
  domain/model/    — Circuit, Component, Pin, Wire, Project
  domain/engine/   — Netlist, MnaSolver, TransientSimulator, ошибки
  data/            — CircuitJson, ProjectRepository, Examples
  ui/              — MainActivity, projects/, editor/ (canvas, палитра, VM)
app/src/test/      — PhysicsTest (8 тестов по ТЗ)
docs/QA_REPORT.md  — отчёт о проверке
```

Подробности реализации и компромиссы — в `docs/QA_REPORT.md`.
