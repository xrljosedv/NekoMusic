# NekoMusic v2.0.0 APK

Reproductor de música online estilo Spotify Pro con álbumes completos, perfiles de artistas, reproducción en segundo plano (con controles en notificaciones y pantalla de bloqueo), ecualizador de 5 bandas, temporizador de sueño, letras sincronizadas en vivo, personalización de fondo/temas y cuentas de usuario.

- **Creador:** José Elber (`@xrljosedv`)
- **Paquete:** `com.xrljosedv.nekomusic`

## Compilar en GitHub Actions desde Termux

```bash
git config --global --add safe.directory /storage/emulated/0/NekoMusic
git config --global user.name "xrljosedv"
git config --global user.email "ffnueca@gmail.com"
cd /storage/emulated/0/NekoMusic
git init
git add .
git commit -m "NekoMusic v2.0.0"
git branch -M main
git remote remove origin 2>/dev/null
git remote add origin https://github.com/xrljosedv/NekoMusic.git
git push -u origin main --force
```
