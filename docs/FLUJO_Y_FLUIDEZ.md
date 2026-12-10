# Fluidez e interpolación de frames — diagnóstico y ajustes (v1.1.0)

## Síntoma
La interpolación «mejora pero se siente a tirones, como a 60 raros», aunque el
panel sea de 90/120 Hz y el modo elegido pida más.

## Causas encontradas en el código (corregidas en v1.1.0)

### 1. Ráfaga inicial del Bresenham de cadencia (`VSyncPhasePacer`)
El acumulador de cadencia fraccional arrancaba en `1.0`. Para un objetivo
como 60 Hz en panel de 120 Hz el patrón salía torcido:
**emitir, emitir, saltar, emitir, saltar…** en vez de
**emitir, saltar, emitir, saltar…**. Esa primera ráfaga doble + el arrastre del
resto al cambiar de objetivo (60→120 al conmutar el panel) se percibe como un
micro-tirón periódico.

- Ahora la semilla es centrada (`0.5`, igual que
  `VideoEnhancementMath.INITIAL_PHASE_ACCUMULATOR`) y el acumulador se
  recentra cuando cambia el objetivo de salida.
- El modo full-rate ya no envenena el acumulador en `1.0`.

### 2. Degradación silenciosa 72 Hz → 60 Hz (la dejó «en 60»)
La escalera fija 120→90→60 degradaba cualquier objetivo intermedio:
24p×3 = **72 Hz pedía en realidad 60 Hz de panel** (y de ventana con
`preferredRefreshRate`), perdiendo el 20 % de fluidez.

- Nueva regla en `VSyncPhasePacer.panelHzForTarget()`: se pide el **menor modo
  real del panel ≥ objetivo**; si no hay ninguno, el máximo. 72 Hz en un panel
  60/120 → panel a **120 Hz** y el pacer emite 72 con cadencia fraccional
  pareja (3 de cada 5 vsync). El pacer ya sabe emitir fracciones exactas; el
  panel solo tiene que dar vsync suficientes.
- Aplicado en los tres sitios que deben coincidir: `Surface.setFrameRate`
  (motor), `preferredRefreshRate`/`preferredDisplayModeId` (ventana) y la
  lista real de `Display.supportedModes` que ahora el `SurfaceView` entrega
  al motor.

### 3. Compatibilidad de frame-rate inadecuada
`Surface.setFrameRate` usaba `FRAME_RATE_COMPATIBILITY_FIXED_SOURCE`, pensada
para fuentes a tasa fija. Nuestro render sale en cada vsync del panel; con
`FIXED_SOURCE` un objetivo sin modo exacto (72 Hz) no conmutaba nunca.
Ahora `FRAME_RATE_COMPATIBILITY_DEFAULT` + `CHANGE_FRAME_RATE_ALWAYS`, con el
voto ya resuelto a un modo real por el punto 2.

### 4. Cuantización de fase por suelo en modos exactos (2x/3x)
`quantizeExactMidPhase` tomaba el bucket por suelo. Como los vsync llegan con
fase arbitraria respecto a la captura del frame fuente, el borde de bucket
caía entre vsync: un paso **repetido** (duplicado) y el siguiente **saltado**.
Nuevo `quantizeNearestMidPhase()`: cuantiza al paso sintetizado **más cercano**
(centrado en 0, 1/n, 2/n…), que reparte el error en vez de concentrarlo.

### 5. Snap a fps canónicos desfasado por velocidad
`snapNearCanonicalPeriod` comparaba la cadencia efectiva (`canon × velocidad`)
contra `canon` a secas: solo enganchaba a velocidad 1× y a 2× confundía un
24p visto a 48 fps con un 48p real, deformando el periodo estimado (fase).
Ahora compara contra `canon × speed` en ambos lados.

## Qué NO puede hacer ninguna app (física del panel)
- Si el panel está bloqueado a 60 Hz (ahorro de batería, modo del sistema),
  **no hay interpolación que supere 60 fps reales**: Choreographer dispara a
  60 y SurfaceFlinger presenta a 60. Se pide el modo alto por ventana +
  superficie, pero el OEM puede ignorarlo. Comprueba en el overlay de
  telemetría que `displayRefreshHz` medido ≈ objetivo: si dice 60 con
  objetivo 120, el panel no conmutó (revisa ajustes de pantalla del sistema).
- Más fps ≠ más fluido si la cadencia es irregular. 72 parejos se sienten
  mejor que 120 con ráfagas. Por eso el arreglo es de cadencia, no de forzar Hz.

## Recomendación de modo según fuente/panel
| Fuente | Panel | Modo recomendado | Real |
|---|---|---|---|
| 24p | 120 Hz | 1 Mid (2x) o 120 Hz Pro | 120 (5 pasos/pareja) |
| 24p | 120 Hz | 2 Mid (3x) | 72 parejos (3 de 5 vsync) |
| 30p | 120 Hz | 1 Mid (2x) | 120 (4 pasos/pareja) |
| 25p | 120 Hz | 2 Mid (3x) o 120 Hz | 75 / 120 continuo |
| 60p | 120 Hz | 1 Mid (2x) | 120 |
| cualquiera | 60 Hz | 60 Hz / 1 Mid | 60 (tope del panel) |

## Cómo verificar en el dispositivo
1. Activa el overlay de telemetría en el reproductor.
2. Debe coincidir: objetivo ≈ medido ≈ refresco del panel.
3. Si objetivo=120 y refresco=60 → el panel no conmutó (ajuste del sistema
   u OEM); si medido oscila ±15 fps → carga de GPU (baja DLSS/efectos o el
   pase fino cae a grueso y se nota menos fluido, no más tirones).

## Otros pulidos de esta versión
- `firebase-appcheck-debug` solo en `debugImplementation` (antes iba en
  release: puerta a tokens debug en producción).
- `versionCode 2 / versionName 1.1.0`.
- Eliminadas las carpetas `.github/.github` duplicadas (CI Java 17 obsoleta).
- Tests nuevos en `VSyncMemcEngineTest`: `panelHzForTarget`,
  `quantizeNearestMidPhase` y cadencia centrada sin ráfaga inicial.

## Perfiles extremos (v1.1.2): Calidad RTX y Fluidez Pura
En el panel de mejora (Perfiles Rápidos) hay dos chips nuevos, los primeros:

- **Calidad RTX (60 Hz):** todo al tope *eficiente* — interpolación a 60 Hz,
  HDR Cine cálido (saturación contenida + `nightWarmth` 0.35: imagen acogedora,
  no modo noche), bloom Cinema, obturador 180°, DLSS Calidad ×1.05 (nitidez
  limpia sin halos), FSR Ultra, deblock fuerte y deband de cine. Sin upscale
  4K: al ser un solo pase fusionado a 60 fps, el coste cabe sin bajar fluidez.
- **Fluidez Pura:** objetivo 144 Hz (el pacer lo capa al máximo real del panel:
  120/144), postproceso visual **apagado** (sin bloom/blur/HDR/deblock/deband)
  y DLSS Rendimiento solo para no perder detalle. Toda la GPU queda para el
  flujo MEMC: es el máximo de frames, a cambio de imagen más cruda.

Ambos desactivan la autocalibración (para que nada pise el perfil al entrar
un stream). En [ConnectionStabilityPolicy] y [VSyncPhasePacer] están las
políticas puras testeables detrás del watchdog de extracción y la rejilla
temporal (v1.1.1).
