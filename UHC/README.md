# UHC para Paper 26.2

Plugin Kotlin para Paper 26.2, compilación con Java 25 y Gradle Kotlin DSL.

## Compilar

Requiere JDK 25. El script `gradlew` descarga Gradle 9.1.0 en el primer uso. Desde esta carpeta:

```bash
./gradlew build
```

El archivo se genera en `build/libs/UHC.jar`.

## Instalación

Copiar `build/libs/UHC.jar` a `plugins/` y reiniciar Paper. La configuración inicial se genera en `plugins/UHC/config.yml`.

## Comandos

- `/teams`
- `/uhc teamsize <número>`
- `/uhc scenario <nombre|list|gui>` (para cambiar por comando: `/uhc scenario <nombre> on|off`)
- `/uhc craft <golden_head|light_apple> <on|off>`
- `/uhc start`
- `/uhc stop`
- `/uhc reload`

Permiso administrativo: `uhc.admin`.
