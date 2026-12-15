# Cierre del plan de pulido final — auditoría punto por punto

Auditoría del «Plan de Pulido Final y Cierre Técnico» contra el código real.
La mayoría de los puntos ya estaban implementados (v1.1.4); esta pasada
cerró los huecos que quedaban y dejó tests para los dos puntos con lógica
de disco nueva.

## 1. Auto-actualización y permisos ✅

- `REQUEST_INSTALL_PACKAGES` y `POST_NOTIFICATIONS` declarados en el
  manifest; permiso de notificaciones pedido en tiempo de ejecución
  (Android 13+) desde `MainActivity`.
- `res/xml/file_paths.xml` + `FileProvider` con autoridad
  `${applicationId}.fileprovider`. La ruta es `Download/` porque ahí
  descarga `AppUpdater` (`getExternalFilesDir(DIRECTORY_DOWNLOADS)`):
  coincide con el `external-files-path` declarado.
- `update.json` en la raíz (v6 / 1.1.4, APK `StreamNext.apk`): es posterior
  al `versionCode 1 / 1.0.0` del plan y el nombre coincide con el que
  publica `release.yml`. No se degrada.

## 2. Módulos nuevos

| Punto | Estado |
|---|---|
| Perfiles: historial/favoritos/nube por `profileId` | **Corregido.** `profile_*` no se reconocía como bucket local: leer historial/marcadores caía en Firestore (`users/profile_...`). Ahora `isLocalOnlyUserId` incluye `profile_*`, el ViewModel usa el mismo bucket efectivo para leer y escribir (antes el historial con cuenta en la nube + perfil escribía en local y leía de la nube), y favoritos/historial escriben en Room **y** en el almacén local con el mismo id. `CloudLibrarySync` migra los favoritos de todos los perfiles locales (antes solo `local_invitado`). |
| VIP offline con caducidad | ✅ Ya estaba: plan + `expiresAtMs` en `SubscriptionManager` (SharedPreferences), caducado sin red al abrir. |
| Caché de subtítulos 50 MB / 30 días | ✅ Tope 50 MB + poda por edad (7 días, más estricta que los 30 del plan). **Corregido:** la poda por edad ahora solo toca `.srt`/`.vtt` (la carpeta es dedicada, pero no se borra nada ajeno). |
| Alertas en WorkManager | ✅ `EpisodeUpdateWorker` periódico (12 h) con `NetworkType.CONNECTED` + `requiresBatteryNotLow`, programado al arrancar. |
| XMLTV en flujo + IO + caché | ✅ StreamParser en `Dispatchers.IO`. **Añadido:** el resultado parseado se guarda en `CatalogSnapshotCache` (misma vida útil de 12 h) y `XmltvParser.parseAsyncCached` lo reutiliza sin reabrir el stream. |

## 3. Compilación, paquete y R8 ✅

- Paquete definitivo `com.streamnext.app` (namespace + applicationId) y
  primer cliente de `google-services.json` con ese `package_name`.
- Release con `isMinifyEnabled`/`isShrinkResources` y `-keep` para modelos
  JSON/XML, Room y Firestore (`app/proguard-rules.pro`).
- Armado de release en CI por etiqueta `v*` con la llave desde secretos
  (ver [CI-SECRETS.md](CI-SECRETS.md)). La copia cifrada de la `.jks` fuera
  del equipo es un paso manual del operador: el archivo vive solo local
  (`*.jks` en `.gitignore`) y en los secretos del repo.

## 4. Saneamiento del repositorio ✅

- Nada de `public/` ni del zip de AI Studio está versionado (ni siquiera
  existe en el árbol); `token-squeeze-plugin/` tampoco está versionado
  (`git ls-files` vacío para ambas rutas) y está en `.gitignore`. Es una
  herramienta local del entorno de desarrollo: no forma parte del repo.
- `README.md` completo: logo, insignias, capturas de `screenshots/`,
  instalación en Android y Fire TV, enlaces a `PRIVACY.md`/`TERMS.md` y
  soporte.

## Verificación

- `:app:compileDebugKotlin` en verde. De paso se corrigió un error previo:
  `@file:OptIn` aparecía después del `package` en `CineHubViewModel.kt`
  (sintaxis inválida).
- Tests nuevos: `AutoSubtitleStoreTest` (poda 7 días + tope 50 MB sin tocar
  otros archivos), `LocalProfileBucketTest` (clasificación de buckets) y
  round-trip de la guía XMLTV en `CatalogSnapshotCacheTest`.
- El entorno local de cierre es ARM64 y `aapt2` de Android es x86_64 sin
  emulación, así que `processDebugResources` no puede ejecutarse ahí; la
  suite completa y el APK release se validan en CI (`android.yml` /
  `release.yml`, x86_64). Los tests puros se ejecutaron con JUnit directo
  sobre las clases compiladas: 5/5 verdes, y el test de caché compila
  contra la API nueva.

## Pendiente solo en dispositivo (día 4 del plan)

Instalar el APK release firmado en teléfono y Fire TV Stick y probar el
salto de actualización `versionCode` (p. ej. publicar `v1.1.5` y comprobar
que la app instalada desde Releases se actualiza sola). Nada de esto se
puede automatizar desde el repo.
