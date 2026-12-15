# Política de Privacidad — StreamNext

_Última actualización: 15 de diciembre de 2026_

StreamNext es un reproductor multimedia y gestor de add-ons para Android y
Android TV. Esta política explica de forma clara qué datos recoge la app, para
qué y durante cuánto tiempo.

## 1. Lo más corto primero

- La app **no tiene servidores propios** de vídeo: no aloja, sube ni distribuye
  películas, series ni ningún contenido.
- No vendemos datos ni los compartimos con terceros con fines publicitarios.
- Puedes usar la app en **modo local sin cuenta**; algunas funciones (copias en
  la nube, varios perfiles) necesitan inicio de sesión con Google.

## 2. Qué datos recogemos

### 2.1 Cuenta (solo si inicias sesión con Google)

Usamos **Firebase Authentication** de Google. Recibimos un identificador
anónimo (`uid`), tu nombre visible y tu correo electrónico, exclusivamente para
identificar tu perfil dentro de la app. No accedemos a contactos, calendario ni
a ningún otro dato de tu cuenta de Google.

### 2.2 Biblioteca y preferencias

Para poder sincronizar entre dispositivos guardamos en **Cloud Firestore**
(atado a tu `uid`):

- Historial de reproducción y favoritos.
- Preferencias: calidad preferida, subtítulos, filtros, Marcadores de \"saltar\".
- Perfiles locales creados por ti.

Puedes borrar esta información en cualquier cerrando sesión y borrando los
datos de la app en Android (Ajustes → Apps → StreamNext → Borrar datos).

### 2.3 Informes de fallos (anónimos)

Con **Firebase Crashlytics** recogemos la traza del error, modelo del
dispositivo, versión de Android y de la app. No incluye datos personales: no
se adjuntan rutas, contraseñas ni el contenido que estuvieras viendo. Si la app
se cierra inesperadamente, además guarda un diagnóstico **en tu propio
dispositivo** que solo se envía si tú pulsas «Copiar diagnóstico» y lo
compartes.

### 2.4 Lo que **no** recogemos

- No rastreamos qué enlaces, fuentes o add-ons configuras.
- No analizamos el tráfico de red hacia sitios de terceros con fines propios.
- No recogemos identificadores publicitarios ni perfilamos hábitos.

## 3. Orígenes de terceros

La app reproduce contenido que **tú** configuras desde fuentes y add-ons
externos. StreamNext actúa únicamente como cliente: esas fuentes pueden tener
sus propias políticas de privacidad y sus propias cookies; revísalas antes de
usarlas. No somos responsables del tratamiento que hagan de datos esos
servicios ajenos.

## 4. Seguridad

- El acceso a tus datos en Firestore está restringido por reglas de seguridad a
  tu usuario autenticado.
- **Firebase App Check** limita el acceso a la base de datos a instancias
  legítimas de la app.
- La llave de firma del APK y las contraseñas viven solo en tu equipo y en los
  secretos cifrados del repositorio; nunca en el código.

## 5. Cuánto tiempo

Los datos de biblioteca y preferencias se conservan mientras exista tu cuenta.
Puedes eliminarlos en cualquier momento desde los ajustes de Android o
escribiendo a soporte para que los borremos de Firestore.

## 6. Menores

La app no está dirigida a menores de 13 años y no recoge datos a sabiendas de
menores.

## 7. Cambios

Si esta política cambia, se publicará la nueva versión en este archivo con su
fecha. Los cambios materiales se anunciarán en la pantalla de actualización de
la app.

## 8. Contacto

Para cualquier duda de privacidad o para ejercer tus derechos:
**[TU_CORREO_DE_SOPORTE]** o mediante los
[Issues del repositorio](https://github.com/erickihjh14-hash/Streamnext5/issues).