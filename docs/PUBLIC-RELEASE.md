# Réplica pública (variante de pago) desde este repo privado (gratuito)

Este repositorio es la **variante gratuita/privada**: aquí se desarrolla y se
prueba (v1.1.5+). La **variante pública de pago** será un repo nuevo que
creas tú en GitHub; el código se replica con una deploy key SSH de solo
escritura para ese repo.

## 1. Crea el repo público nuevo

1. GitHub → New repository → nombre público (p. ej. `StreamNext` o
   `streamnext-app`), **público**, sin README ni `.gitignore` automáticos.
2. Settings → Deploy keys → **Add deploy key**:
   - Title: `StreamNext mirror (CI/entorno)`
   - Key: pega la llave pública generada para este espejo
     (el archivo `streamnext_public_deploy.pub` vive fuera del repo, en
     `~/.ssh/` del entorno de desarrollo; la `.pub` se entrega por el chat).
   - ✅ **Allow write access** (sin esto no se puede hacer push; una deploy
     key de lectura solo sirve para clonar).
3. Pásame la URL SSH mostrada en el repo nuevo
   (`git@github.com:<usuario>/<repo>.git`).

## 2. Réplica (la ejecuto yo con la deploy key)

```bash
export GIT_SSH_COMMAND="ssh -i ~/.ssh/streamnext_public_deploy -o IdentitiesOnly=yes"
git remote add publico git@github.com:<usuario>/<repo>.git 2>/dev/null || true
git push publico HEAD:main
git push publico --tags
```

La llave privada **nunca** se commitea: está fuera del repo y `*.jks`/llaves
están en `.gitignore`. Antes de replicar se audita `git ls-files` (sin
`.jks`; `google-services.json` va versionado — su clave API se restringe por
paquete + SHA-256 del certificado en Google Cloud/Firebase).

## 3. Estrategia de variantes

| | Privada (este repo) | Pública (nuevo repo) |
|---|---|---|
| Rol | Desarrollo y pruebas (gratis) | Distribución/descargas (de pago) |
| Releases | Solo si se decide publicar la gratuita | `StreamNext.apk` + SHA-256 por etiqueta `v*` |
| `update.json` | Apunta al repo que corresponda a su canal | Apunta a `releases/latest/download/StreamNext.apk` de **su** repo |
| Firma | Misma `.jks` en ambos canales para que las actualizaciones se instalen encima sin perder datos | Misma `.jks` |
| Sincronización | — | Cada cambio relevante: commit en privado → push espejo a `publico` |

No mezcles los `update.json`: cada canal debe anunciar solo su propio APK o
los usuarios saltarán de variante sin darse cuenta.

## 4. Lanzamiento público (checklist mínima)

- [ ] Repo público creado + deploy key con write access agregada
- [ ] Réplica inicial verificada en la web (README con imagen social, sin
      enlaces rotos a `screenshots/`)
- [ ] Social Preview 1280×640 subida en Settings del repo nuevo
- [ ] Secretos de firma en el repo nuevo (ver [CI-SECRETS.md](CI-SECRETS.md))
- [ ] Etiqueta `v1.1.5` → Release automático con APK + SHA-256
- [ ] `update.json` del canal correspondiente con `versionCode 7`
- [ ] Probar en dispositivo real el salto de actualización (día 4 del plan)
