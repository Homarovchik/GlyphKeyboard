# Сборка GlyphBoard на Linux

Нужны JDK 17, curl, unzip, sha256sum и Android SDK. Скрипт `build.sh` скачивает Gradle 8.11.1 при первом запуске и затем использует локальный кеш. Интернет требуется для загрузки Gradle и зависимостей сборки, но не приложению.

## Arch Linux

```bash
sudo pacman -S --needed jdk17-openjdk curl unzip coreutils
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk
export ANDROID_HOME="$HOME/Android/Sdk"
```

Установи Android SDK Command-line Tools (например, пакет `android-sdk-cmdline-tools-latest` из AUR либо с официального сайта Android). Добавь `$ANDROID_HOME/cmdline-tools/latest/bin` в `PATH`. Утилита `sdkmanager` из новых выпусков может выводить предупреждение о переходе на `android sdk`; если она всё ещё доступна и выполняет команду, это предупреждение не мешает установке платформы.

```bash
sdkmanager --sdk_root="$ANDROID_HOME" "platforms;android-36" "build-tools;35.0.0" "platform-tools"
```

Не запускай сборку через `sudo`. Из корня проекта:

```bash
chmod +x build.sh
./build.sh
```

Скрипт скачивает Gradle, проверяет SHA-256 по контрольной сумме с сервера Gradle, создаёт официальный Gradle Wrapper и запускает `assembleDebug`. APK: `app/build/outputs/apk/debug/app-debug.apk`. Установка: `adb install -r app/build/outputs/apk/debug/app-debug.apk` при включённой USB-отладке.

Версии: AGP 8.10.1, Kotlin 2.1.21, Gradle 8.11.1, compileSdk 36, Build Tools 35.0.0.
