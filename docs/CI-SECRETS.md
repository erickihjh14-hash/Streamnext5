# Secretos, llave de firma y publicación automática

Guía de operación para que el flujo de release funcione sin exponer credenciales.
Todo esto corresponde al punto 3 y 4 de la hoja de ruta.

## 1. La llave de subida (`.jks`) — intocable

La app se distribuye **fuera de tiendas**, por GitHub Releases. La firma de
release usa siempre la **misma llave** (`my-upload-key.jks`, alias `upload`):
es la que permite que una instalación existente se actualice sin desinstalar.

- **Jamás** se sube al repositorio: `*.jks` está en `.gitignore`.
- Guarda **dos copias cifradas** en ubicaciones seguras distintas (gestor de
  contraseñas corporativo, disco externo cifrado, cofre de un servicio de
  secrets…). Si se pierde, **nunca más podrás actualizar las instalaciones
  existentes** (habría que publicar como app nueva y los usuarios deberían
  desinstalar).
- Anota en un lugar seguro: `storePassword`, `keyPassword` y el SHA-256 del
  certificado (lo pide Firebase para reforzar App Check):
  ```bash
  keytool -list -v -keystore my-upload-key.jks -alias upload \
    -storepass TU_STORE_PASSWORD | grep "SHA256:"
  ```

## 2. Secretos del repositorio (GitHub → Settings → Secrets and variables → Actions)

Un secreto por valor. El workflow [`.github/workflows/release.yml`](../.github/workflows/release.yml)
los consume al compilar:

| Secreto | Valor | Cómo obtenerlo |
|---|---|---|
| `KEYSTORE_BASE64` | El `.jks` en Base64 | `base64 -w0 my-upload-key.jks` (o `base64 -i my-upload-key.jks \| tr -d '\n'` en macOS) y pegar la línea resultante |
| `STORE_PASSWORD` | Contraseña del almacén | la que fijaste al crear la llave |
| `KEY_PASSWORD` | Contraseña de la clave | la del alias `upload` |

Para actualizar la llave (por ejemplo al caducar), solo hay que reemplazar los
tres valores; el workflow no cambia.

## 3. Publicar una versión

1. Sube `versionCode` y `versionName` en `app/build.gradle.kts`
   (p. ej. `6` / `1.1.4`).
2. Actualiza [`update.json`](../update.json): `versionCode`, `versionName`,
   `changeLog` (lo verá el usuario en el diálogo) y, si aplica,
   `forceUpdate: true` para una actualización obligatoria (reparación masiva de
   extractores o problema de seguridad).
3. Comitea en `main` y crea la etiqueta:
   ```bash
   git tag -a v1.1.4 -m "StreamNext 1.1.4"
   git push origin v1.1.4
   ```
4. El workflow `Publicar Release (APK firmado)` compila, firma y publica
   `StreamNext.apk` + `StreamNext.apk.sha256` en Releases automáticamente.
5. Comprueba el Release; la app detectará la versión nueva al abrirse
   (`update.json` apunta a `releases/latest/download/StreamNext.apk`).

## 4. Kill-switch y avisos (sin publicar APK)

En [`update.json`](../update.json):

- `isAppEnabled: false` → la app muestra un aviso de mantenimiento y no deja
  navegar (útil si una fuente rompe la experiencia o hay que cortar por
  abuso). Combinado con `maintenanceMessage` puedes explicar el motivo.
- `forceUpdate: true` → obliga a instalar la versión nueva (bloquea el uso
  hasta que se instale).
- Vuelta a la normalidad: poner `isAppEnabled: true` y `forceUpdate: false`;
  la app lo detecta al reabrirse (botón «Reintentar»).

## 5. Revisar que todo está blindado

- **App Check**: en la consola de Firebase → App Check, con el producto
  *ReCaptcha* configurado (la llave `recaptcha_site_key` ya está en
  `firebase_applet_config.xml`), activa **enforcement** para Firestore y Auth
  con el SHA-256 del certificado de subida. Sin enforcement, las reglas de
  [`firestore.rules`](../firestore.rules) siguen protegiendo los datos, pero
  el refuerzo Anti-abuso es menor.
- **Reglas de Firestore**: publicar cambios con
  `firebase deploy --only firestore:rules` (o desde CI) y mantener la prueba
  `firestore.test.js` en verde.
- **Costes**: alertas de presupuesto en Firebase (Spark/Blaze) y revisión
  semanal de lecturas/escrituras; el snapshot de catálogo
  (`CatalogSnapshotCache`) ya evita consultar de más.

## 6. Qué hacer si algo sale mal

| Síntoma | Causa típica | Arreglo |
|---|---|---|
| El APK release sale sin firmar | faltan secretos o la ruta | revisa los tres secretos y `KEYSTORE_PATH` |
| El release falla al firmar | contraseñas caducadas/rotas | reemplaza `STORE_PASSWORD`/`KEY_PASSWORD` |
| Usuarios no reciben la actualización | `versionCode` remoto ≤ instalado | sube `versionCode` en `update.json` |
| Usuarios «ven» la app bloqueada sin motivo | kill-switch activado por error | `isAppEnabled: true` y commitea |
| Trazas de crash ofuscadas | mapping sin subir | el plugin de Crashlytics corre en cada `assembleRelease`; revisa el log del workflow |