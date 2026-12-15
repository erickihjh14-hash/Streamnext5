# Registro de cambios — StreamNext

Todas las versiones notables del proyecto. El APK de cada versión se publica
en [GitHub Releases](https://github.com/erickihjh14-hash/Streamnext5/releases)
junto a su archivo `.sha256`.

## 1.1.5 — código 7

- **Perfiles aislados de verdad:** historial y favoritos ya no se mezclan
  entre perfiles (antes el bucket de perfil caía en la ruta equivocada).
- **Soporte y privacidad dentro de la app:** botón «Soporte» en Inicio con
  resumen de privacidad, términos y canales oficiales.
- **Recetas remotas:** las reglas de extracción pueden repararse sin nuevo
  APK (`recipes.json` del repositorio, validado y persistido en el dispositivo).
- Guía XMLTV cacheada (12 h) tras el primer parseo en flujo.
- Poda de la caché de subtítulos limitada a `.srt`/`.vtt` (tope 50 MB).

## 1.1.4 — código 6

- Auto-actualización desde GitHub Releases con verificación SHA-256.
- Firebase Crashlytics y diagnóstico local tras cierres inesperados.
- mv: contacto real (correo/WhatsApp) en docs, Issues y app; paquete propio
  `com.streamnext.app`.
- README de lanzamiento, `PRIVACY.md`, `TERMS.md`, landing y guía de secretos.

## 1.1.3 — código 5

- Retención (continuar viendo, saltos de intro), red y monetización de prueba.

## 1.1.1 — código 3/4

- Watchdog de extracción y rejilla temporal (`ConnectionStabilityPolicy`,
  `VSyncPhasePacer`); perfiles de rendimiento RTX/Fluidez Pura.
