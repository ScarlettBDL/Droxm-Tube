# Droxm Tube

Cliente de YouTube para Android (Kotlin, Compose, Media3). Android 8.0 o superior.
No es oficial: usa la API interna de YouTube, que puede cambiar sin aviso.

## Funciones

- Búsqueda de videos.
- Reproductor con selector de calidad y velocidad, pantalla completa y segundo plano.
- Cola de reproducción y mini reproductor.
- Inicio de sesión con la cuenta de Google (WebView).
- Registro de reproducción para diagnosticar fallos.

## Pendiente

- Playlists y "Ver más tarde" de la cuenta.
- Inicio, canales y comentarios.
- Descarga de videos.
- Picture-in-picture.

## Compilar

El workflow `Build APK` genera el artefacto `droxm-tube-release`.
Localmente: `gradle :app:assembleRelease`.

## Firma

`keystore/droxm-temp.p12` es una clave **temporal** y pública. Para distribuir la app
cargá la propia en los secretos `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD` y `KEY_ALIAS`.

## Créditos y licencia

El inicio de sesión y parte de la resolución de streams vienen de
[Droxm-Music](https://github.com/ScarlettBDL/Droxm-Music), adaptados a su vez de
[BitChord](https://github.com/kushagrasinghx/BitChord) (GPL-3.0). El solver de firmas
es el de yt-dlp. Este proyecto se distribuye bajo **GPL-3.0**; ver `LICENSE`.
