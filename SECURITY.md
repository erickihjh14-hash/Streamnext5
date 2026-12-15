# Política de seguridad — StreamNext

Gracias por ayudar a mantener StreamNext seguro. Si encuentras una
vulnerabilidad, repórtala de forma responsable y privada:

- **Correo:** erickihjh14@gmail.com con el asunto «StreamNext — seguridad».
- **GitHub:** abre un *Private vulnerability report* desde la pestaña
  **Security** del repositorio (si está disponible).

Por favor **no** abras un Issue público con detalles explotables hasta que
haya arreglo. Incluye: versión de la app (`versionCode`), dispositivo y
Android, pasos para reproducir y el impacto estimado.

## Alcance

- El código de la app (este repositorio), el flujo de actualización
  (`update.json` + APK firmado) y las reglas de Firestore (`firestore.rules`).
- Quedan fuera las fuentes y add-ons externos que cada usuario configura:
  StreamNext actúa solo como cliente y no controla esos servicios.

## Lo que ya hacemos

- Cada usuario solo accede a **sus** documentos en Firestore
  (`request.auth.uid == userId`); probado con la suite de reglas.
- App Check (reCAPTCHA) con el provider de depuración **solo** en builds
  debug; en release va el provider de producción.
- El APK de release se firma con la misma llave de subida en cada versión
  (los secretos viven solo en GitHub Actions) y se publica con su
  **SHA-256** para verificar la descarga.
- `google-services.json` no contiene secretos de servidor: su clave API se
  restringe por paquete y SHA-256 del certificado en Google Cloud.
