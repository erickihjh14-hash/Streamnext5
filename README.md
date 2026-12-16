<div align="center">

<img src="docs/social-preview.png" width="100%" alt="StreamNext — Tu cine, series y add-ons en un solo reproductor">

# StreamNext

**Tu cine, series y add-ons en un solo reproductor — para Android y Android TV.** 📺

### ⚡ Rápido · 🔄 Se actualiza solo · 📥 Offline · 🆓 Sin cuenta obligatoria · 🔒 Con hash SHA-256

[![Última versión](https://img.shields.io/github/v/release/erickihjh14-hash/Streamnext5?style=flat&label=versi%C3%B3n)](https://github.com/erickihjh14-hash/Streamnext5/releases/latest)
[![Descargas](https://img.shields.io/github/downloads/erickihjh14-hash/Streamnext5/total?style=flat&label=descargas)](https://github.com/erickihjh14-hash/Streamnext5/releases)
[![Android](https://img.shields.io/badge/Android-7.0%2B%20(API%2024)-3ddc84?style=flat&logo=android&logoColor=white)](https://github.com/erickihjh14-hash/Streamnext5/releases/latest)
[![Licencia](https://img.shields.io/badge/licencia-Apache--2.0-blue?style=flat)](LICENSE)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7f52ff?style=flat&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285f4?style=flat&logo=jetpackcompose&logoColor=white)](https://developer.android.com/jetpack/compose)

<br>

<a href="https://github.com/erickihjh14-hash/Streamnext5/releases/latest">
  <img src="https://img.shields.io/badge/DESCARGAR_APK_GRATIS-StreamNext-16a34a?style=for-the-badge&logo=android&logoColor=white" alt="Descargar APK gratis de StreamNext" height="44">
</a>
<br>
<sub>✅ Gratis · ✅ Sin registro · ✅ 33 MB aprox. · ✅ Verificado con SHA-256 · 📱 Android 7+ y 📺 Fire TV Stick</sub>

</div>

<details>
<summary>⚡ <b>Instalar en 30 segundos</b> (toca para desplegar)</summary>

1. Toca el botón verde **DESCARGAR APK GRATIS** de arriba.
2. Abre el archivo descargado y acepta **«instalar apps desconocidas»**.
3. ¡Listo! Añade tus fuentes/add-ons y a ver. 🎬

**En Fire TV Stick / Android TV:** envía el APK con *Send Files to TV* (mismo Wi-Fi)
o ejecuta `adb connect <ip-del-firetv> && adb install StreamNext.apk`.

**Verificar la descarga (opcional, recomendado):**
```bash
sha256sum StreamNext.apk   # debe coincidir con StreamNext.apk.sha256 del Release
```

</details>

<details>
<summary>❓ <b>Preguntas rápidas</b></summary>

- **¿Necesito cuenta?** No. La app funciona en local; la cuenta de Google solo sincroniza tu biblioteca entre dispositivos.
- **¿Incluye películas/series?** No — es un reproductor: el contenido llega de las fuentes y add-ons **que tú configuras**. No alojamos material protegido.
- **¿Se actualiza sola?** Sí: avisa, descarga e instala. Y si una fuente cambia su web, las recetas se reparan solas sin nuevo APK.
- **¿Qué datos recoge?** Solo los necesarios para sincronizar y reportes de fallos anónimos. Detalle en [PRIVACY.md](PRIVACY.md).

</details>

Reproductor multimedia avanzado y gestor de add-ons externos para **Android** y
**Android TV / Fire TV Stick**. Búsqueda unificada por fuentes, reproductor
fluido con interpolación de movimiento (MEMC) y mejora de imagen, descargas
offline, biblioteca sincronizada en la nube y auto-reparación de fuentes.

La app **no aloja ni distribuye contenido**: solo organiza y reproduce lo que
tú configuras desde tus propias fuentes y add-ons.

---

## 📸 Así se ve

<img src="docs/social-preview.png" width="100%" alt="StreamNext en Android y Android TV">

> 📱 **Instálala en 30 segundos:** descarga el APK de arriba, ábrelo y acepta
> «instalar apps desconocidas». Sin registro, sin tiendas, sin esperas.
> En Fire TV: súbelo con *Send Files to TV* o `adb install StreamNext.apk`.

---

## 🚀 Por qué StreamNext (y no otro reproductor)

| | StreamNext | Apps típicas de «instalar y ver» |
| :--- | :--- | :--- |
| 📱 **Android + TV/Fire TV** | ✅ Mismo catálogo y reproductor con mando | ⚠️ Solo móvil (o visor TV básico) |
| 🔄 **Se repara solo** | ✅ Si una fuente cambia, la app ajusta la receta sin nuevo APK | ❌ Esperar a que publiquen arreglo |
| 📥 **Offline real** | ✅ Pelis y capítulos descargables, calidad elegible | ⚠️ Opción limitada o de pago |
| 🔒 **Privacidad clara** | ✅ Sin cuenta obligatoria; datos solo si inicias sesión | ❌ Registro forzoso y rastreo |
| 🛡️ **Verificable** | ✅ APK firmado + hash SHA-256 en cada Release | ❌ Descargas sin comprobar |
| 🆓 **Precio** | ✅ **Gratis** (sin tiendas ni suscripción) | 💸 Suscripción mensual |

## 🎬 Se ve y se oye mejor, sin tocar nada

- **Video más fluido a 60/120 FPS** — tus películas y series se ven sin tirones, como en el cine. 📺
- **Colores y nitidez mejorados en tiempo real** — imagen más viva y limpia, ajustada sola según tu teléfono (en gama baja arranca sin efectos para que no se trabe).
- **Compatible con tu control remoto de TV** — en Fire TV/Android TV todo se mueve con el mando, sin tocar la pantalla.
- **Descargas para ver sin internet** — guarda lo que quieras ver en el avión, el camión o donde no haya señal.
- **Se actualiza sola** — y si una fuente cambia su web, la app se repara sin que descargues nada nuevo.

## ✨ Qué hace

- 🎬 **Catálogo unificado** — busca en varias fuentes a la vez, ordena por
  calidad de imagen, idioma y servidor, y sigue series con detectar de
  episodios nuevos y saltos de intro.
- ⚡ **Reproductor fluido** — Media3/ExoPlayer con interpolación de movimiento
  (MEMC) enganchada a VSync, HDR/DLSS-like, deblock, bloom y shaders que se
  ajustan solos a la memoria RAM del dispositivo (en gama baja arrancan
  desactivados para no colgarse).
- 📥 **Descargas offline** — guarda películas y capítulos con calidad elegible
  por red (solo Wi-Fi si quieres) y reprodúcelas sin conexión.
- 📺 **Android TV nativo** — banner Leanback, navegación con mando D-pad,
  mismo catálogo y mismo reproductor.
- 🧩 **Add-ons externos** — añade manifiestos compatibles con el ecosistema
  (tipo Stremio) a partir de un enlace; el gestor valida y autocorrige
  incidencias.
- 🛠 **Auto-reparación** — si una fuente cambia su estructura, la salud de
  fuentes lo detecta, oculta la rota y ajusta la receta sin que toques nada;
  las recetas también pueden llegar por JSON remoto.
- ☁️ **Sincronización** — historial, favoritos y preferencias en tu cuenta
  (Google) con Firebase; la biblioteca local se migra sola la primera vez.
- 🔄 **Actualización sola** — avisa al abrir, descarga en segundo plano e
  instala; si hace falta una reparación masiva, la actualización puede ser
  obligatoria (`forceUpdate`) y la app puede mostrar un aviso global de
  mantenimiento sin publicar APK nueva.
- 🛡 **Cierre inesperado, cierre controlado** — si algo peta, la app guarda el
  diagnóstico anónimo, se reinicia sola y te ofrece un botón para reportarlo
  (además llega a Crashlytics).

---

## 📲 Instalar

1. Abre la página de
   [Releases](https://github.com/erickihjh14-hash/Streamnext5/releases/latest).
2. Descarga **`StreamNext.apk`** (y si quieres, compara su hash con
   `StreamNext.apk.sha256`):
   ```bash
   sha256sum StreamNext.apk
   ```
3. Ábrelo; Android pedirá autorizar **«instalar apps desconocidas»** para tu
   navegador o gestor de archivos: acéptalo y termina la instalación.
4. En **Android TV / Fire TV Stick** puedes subir el APK con
   [Send Files to TV](https://play.google.com/store/apps/details?id=com.yabluno.sendfilestotv)
   o `adb install StreamNext.apk`.

> La app se actualiza sola desde la misma página; no hace falta repetir esto.

---

## 🔧 Compilar

```bash
# Requisitos: JDK 21 y Android SDK (API 36 + build-tools 36)
git clone https://github.com/erickihjh14-hash/Streamnext5.git
cd Streamnext5
./gradlew assembleDebug        # APK de pruebas
./gradlew testDebugUnitTest    # suite de tests
```

**Release firmado** (la llave **nunca** va en el repositorio):

```bash
export KEYSTORE_PATH=/ruta/a/my-upload-key.jks
export STORE_PASSWORD=...
export KEY_PASSWORD=...
./gradlew assembleRelease
```

La publicación está automatizada: al empujar una etiqueta `v*`,
[`.github/workflows/release.yml`](.github/workflows/release.yml) compila el APK
firmado con los secretos del repo y lo sube a Releases con su SHA-256. Los
secretos y el respaldo de la llave se explican en
[`docs/CI-SECRETS.md`](docs/CI-SECRETS.md).

---

## 🗂 Estructura

| Carpeta | Qué hay |
|---|---|
| `app/src/main/java/…/core/` | infraestructura: rendimiento, red, App Check, CrashGuard, auto-actualización |
| `app/src/main/java/…/player/` | motor MEMC/VSync y mejora de imagen |
| `app/src/main/java/…/data/extractor/` | resolvedores, recetas de fuentes y salud de fuentes |
| `app/src/main/java/…/data/downloads/` | descargas offline |
| `app/src/main/java/…/ui/` | pantallas Compose (móvil y TV) |
| `update.json` | control remoto: versión, APK, changeLog, forceUpdate, kill-switch |

---

## 📄 Documentación y soporte

- [Política de privacidad](PRIVACY.md) · [Términos de uso](TERMS.md)
- [Fluidez e interpolación de frames](docs/FLUJO_Y_FLUIDEZ.md)
- [Página de descarga](docs/index.html) (GitHub Pages)
- Soporte: **erickihjh14@gmail.com** · WhatsApp <https://wa.me/528143365194>
- ¿Un fallo o una fuente caída? Abre un **Issue** con las plantillas
  ([fallo](.github/ISSUE_TEMPLATE/bug_report.yml),
  [fuente caída](.github/ISSUE_TEMPLATE/source_down.yml),
  [sugerencia](.github/ISSUE_TEMPLATE/feature_request.yml)).

## ⚖️ Licencia

[Apache 2.0](LICENSE). StreamNext es software libre: el código no incluye
contenido protegido; cada usuario es responsable de las fuentes y add-ons que
configura.