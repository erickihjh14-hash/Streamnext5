# StreamNext (Andromeda)

App Android de streaming (Kotlin + Jetpack Compose + Media3/ExoPlayer + Firebase/Room)
con catálogo por fuentes, reproductor con interpolación de movimiento MEMC
bloqueada a VSync, mejora de imagen (HDR/DLSS/deblock/bloom), descargas offline
y biblioteca local. Versión **1.1.0**.

## Compilar
Requiere JDK 21 y Android SDK (API 36).
```bash
./gradlew assembleDebug        # APK debug
./gradlew testDebugUnitTest    # tests unitarios
```
El proyecto trae firma de release por variables de entorno
(`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`) y `google-services.json`.

## Interpolación de frames / fluidez
El motor MEMC vive en `player/VSyncMemcEngine.kt` + `player/VSyncPhasePacer.kt`
(pacer PLL/Bresenham sobre Choreographer, hilo dedicado para el flujo óptico).
Diagnóstico de la sensación de «60 Hz raros», correcciones de la v1.1.0 y qué
modo elegir según fuente/panel: **[docs/FLUJO_Y_FLUIDEZ.md](docs/FLUJO_Y_FLUIDEZ.md)**.

> Nota: ningún modo puede superar el refresco real al que el sistema tenga el
> panel (p. ej. 60 Hz en ahorro de batería). Compruébalo en la telemetría del
> reproductor: objetivo ≈ medido ≈ refresco.

## Seguridad
- Revoca cualquier token de GitHub que se haya compartido fuera de un gestor
  de secretos; no lo commitees nunca. Para CI usa secretos del repo.
- `firebase-appcheck-debug` solo va en builds debug.
