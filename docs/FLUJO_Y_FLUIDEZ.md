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

---

# Pipeline MEMC v2 — síntesis separada y capa de realismo

A partir de la versión actual el motor MEMC trabaja en **cinco passes** con la
síntesis de movimiento separada de la presentación. El objetivo: que el frame
sintetizado no se sienta "vacío ni simulado" sino como un frame más de la fuente.

## Passes

| Pass | Resolución | Cuándo | Qué hace |
|---|---|---|---|
| A — Captura OES | completa | por frame decodificado | copia el frame del decodificador a un slot |
| B — Block-matching grueso | 1/4 | por par, hilo de flujo | SAD + diamante logarítmico (±48 px) + corte de escena |
| C — Fine refine | 1/2 | por par, hilo de flujo | gather bilateral + tensor sub-píxel + **competición de hipótesis** |
| **C2 — Síntesis** | **1/2** | **por vsync** | **síntesis context-aware + capa de realismo** |
| D — Presente | completa | por vsync | remuestrea C2 y aplica DLSS/FSR/deblock/HDR/bloom |

## Por qué C2 está separado (y a 1/2 res)

Antes el presente deformaba la imagen **y** aplicaba todos los efectos en el
mismo shader a resolución completa: los taps se los comían los efectos y no
quedaba presupuesto para ningún algoritmo de movimiento ambicioso.

Ahora C2 sintetiza a 1/2 res (mismo tamaño que el flujo fino: el par de vídeo se
muestrea 1:1) y el presente solo la remuestrea y le pone los efectos encima.
El presente perdió ~40 taps de trabajo de movimiento por tick.

**`MOTION_GATHER_GLSL`** es el bloque GLSL compartido por C2 y el presente: si
cada uno calculara su propio vector, la fase del warp y los gates se
desalinearían y volvería la vibración.

## Síntesis context-aware por trayectoria (adiós huecos vacíos)

El warp bidireccional de 2 taps confiaba en **un** vector. Donde ese vector se
queda corto o largo (fronteras de movimiento, disoclusiones, follaje) el muestreo
caía donde **no** está el contenido y salía el parche congelado o estirado.

Ahora se evalúan varios desplazamientos **sobre la propia trayectoria** (±25 % y
±50 % del vector) y se combinan con peso suave según lo bien que cada uno explica
el frame (prev y curr coinciden en el sitio correcto). El hueco se rellena solo,
porque el candidato correcto siempre está en la línea de movimiento.

- Peso **racional** `1/(1+coste/T)`: softmax sin `exp()`, que este motor prohíbe
  por coste transcendental.
- **Atajo por velocidad**: por debajo de 0,75 px/frame se queda el warp de 2 taps
  (planos fijos, diálogo, UI) — la mayor parte del contenido real.
- **Búsqueda perpendicular** solo si la trayectoria no explica el píxel
  (oclusión real): ahí es donde de verdad se paga el gasto.

Presupuesto: 2 taps en zonas quietas, 10 en movimiento, 18 solo en oclusión real.

## Competición de hipótesis (fin de la deformación de goma)

En una frontera de movimiento los 4 vecinos del campo grueso no son ruido que
suavizar: son hipóteses reales y distintas (el fondo y el objeto que cruza).
Promediarlas daba un vector que no corresponde a ningún objeto → el objeto se
estiraba como goma. Cada hipótesis se evalúa ahora con su coste de consistencia
bidireccional y se adopta solo con ganancia clara (20 % menos coste) y desacuerdo
real (>1,5 px).

## Capa de realismo

Un frame sintetizado se delata por tres cosas, y las tres se corrigen en C2:

1. **Obturador real** — la exposición se integra sobre una ventana centrada en la
   fase del frame y de amplitud proporcional al movimiento real (ángulo base
   ~126°). El valor final sigue la intensidad de *motion blur* del usuario: con el
   blur apagado no se emborrona nada.
2. **Paridad de detalle** — el warp remuestrea con bilineal, así que el sintetizado
   sale más blando que sus vecinos. Se extrae la banda de alta frecuencia de
   **ambos** extremos (en sus posiciones deformadas) y se reinyecte con el peso de
   la fase.
3. **Grano** — se devuelve textura de ruido con la magnitud que la propia fuente
   tiene en ese punto, anclada a la escena (hash en la posición deformada), no a la
   pantalla.

## Constantes afinables

Todas viven en el `companion object` de `VSyncMemcEngine`, para poder ajustarlas
sin tocar GLSL:

| Constante | Valor | Efecto |
|---|---|---|
| `SYNTH_SPLAT_TEMP` | 0.22 | exigencia del pesado suave (menor = más selectivo) |
| `SYNTH_SPLAT_QUALITY` | 2 | 0 = solo warp, 1 = trayectoria, 2 = + perpendicular |
| `SYNTH_SHUTTER_ANGLE` | 0.35 | ángulo de obturador base (~126°) |
| `SYNTH_DETAIL_PARITY` | 0.32 | reinyección de banda alta (>0.5 da halos) |
| `SYNTH_GRAIN` | 0.45 | textura de ruido copiada de la fuente |
| `MOTION_SAMPLE_EVERY` / `MOTION_SAMPLE_STRIDE` | 4 / 2 | cadencia y paso del muestreo de movimiento |

## Límite honesto

Con fuente 24p en panel 120 Hz se pide 4:1. Ahí **ninguna** técnica se ve
perfecta: para calidad máxima conviene limitar la interpolación a 2:1 y dejar el
resto al panel.

---

# Funciones nuevas (v1.1.3): retención, red y monetización de prueba

## 1. Continuar viendo con sync (`CloudLibrarySync.pullHistoryMerge`)
Al entrar con cuenta Google se baja el historial de la nube y se fusiona con el
local: gana la fila con `watchedAtMillis` más reciente por
detalle+episodio. La posición exacta viaja entre dispositivos.

## 2. Avisos de episodios nuevos (`EpisodeUpdateDetector` + `NewEpisodeNotifier`)
Al abrir el detalle de una serie se compara el conteo conocido con el actual.
Si creció, notificación (canal `nuevos_episodios`). Se evalúa al abrir detalle:
sin WorkManager ni polling, cero gasto en segundo plano.

## 3. Descarga automática del siguiente episodio
Con el ajuste activado y en WiFi, al reproducir un episodio se encola el
siguiente con la calidad elegida por el usuario
(`StreamNextPreferences.autoNextEpisodeDownload`).

## 4. Perfiles con PIN y modo niños (`ProfileManager`)
Cada perfil tiene su propio «continuar viendo» (el `userId` del historial pasa
a ser el perfil activo) y el perfil infantil filtra el catálogo a géneros
familiares (`ProfileManager.filterKidsSafe`, aplicado al emitir el catálogo,
así cubre Inicio y Buscar). El PIN se guarda como SHA-256 con sal de app:
bloqueo local, no seguridad bancaria.

## 5. Velocidad real en el selector de servidores
`WebPageFetcher.measureThroughputKbps` baja un rango acotado (256 KB) y mide
KB/s reales. El detalle de cada servidor muestra «12.4 MB/s · 84 ms», y el
orden prioriza servidores rápidos, no solo vivos.

## 6. Subtítulos automáticos (`SubtitleAutoDownloader`)
Si la fuente no trae pista y el usuario pegó su API key gratuita de
OpenSubtitles en Ajustes, se baja el .srt y se adjunta como pista más
(`AutoSubtitleStore` escribe en caché; el reproductor lo suma a las pistas del
stream).

## 7. Telemetría anónima de fallos (`PlaybackTelemetry`)
Solo host del servidor + categoría cerrada (`http_403`, `timeout`, `embed_only`,
`dead`…) + versión. Nunca URL completa, títulos ni cuentas. Apagable en
Ajustes; sin cuenta Google no sale nada del dispositivo.

## 8. Auto-actualización desde GitHub (`GitHubUpdateChecker`)
Un GET al día a `releases/latest`. Si la versión publicada supera la instalada,
aviso con botón para bajar el APK.

## 9. Deportes en vivo (`SportsFilter`)
Fila propia en Inicio derivada de los canales en vivo (detección por palabras
clave sin acentos). «mundial» solo cuenta con contexto deportivo extra, para no
pescar falsos positivos.

## 10. Perfiles/PIN y planes

### Monetización de prueba (`SubscriptionPlans` + `SubscriptionManager`)
Tres planes: **Lite $5**, **Pro $20**, **Ultra $50** MXN/mes. El cobro pasa por
un `SubscriptionBillingGateway`; hoy se entrega `SimulatedBillingGateway`
(simulado, con recibo `TEST-…`) para validar el flujo completo: elegir plan →
cobrar → activar → restaurar → cancelar. El estado se refleja best-effort en
`users/{uid}/billing/subscription`.

**Ninguna función depende del plan**: es una prueba de cobro, no de gating.
Para cobro real se añade la dependencia de Google Play Billing y se implementa
la misma interfaz contra `BillingClient`; el resto de la app no cambia.

### Guía EPG (`XmltvParser`)
Parser XMLTV estándar con Jsoup en modo XML (sin dependencias nuevas):
programas, horas normalizadas a epoch ms UTC y `nowAndNext` por canal.
