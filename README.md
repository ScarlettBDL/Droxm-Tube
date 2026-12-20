# Droxm Tube

Cliente de YouTube para Android (Kotlin, Compose, Media3). Android 8.0 o superior.
No es oficial: usa la API interna de YouTube, que puede cambiar sin aviso.

## Funciones

- **Inicio** con recomendaciones (personalizadas si iniciás sesión) y fichas por tema.
- **Buscador** con sugerencias, historial de búsquedas y filtros (hoy, esta semana, cortos, largos, más vistos, canales).
- **Canales**: página de cada canal, seguir y dejar de seguir, y una pestaña de **Suscripciones** con las novedades de los canales seguidos (por RSS, sin cuenta). Con sesión se pueden importar las suscripciones de la cuenta.
- **Biblioteca**: Ver más tarde, **Playlists** propias (crear, agregar videos, reproducir y eliminar), **Me gusta**, historial y descargas, todo guardado en el equipo.
- **Retomar donde quedó**: cada video recuerda por dónde ibas y la miniatura muestra una barra roja con lo visto.
- **Accesos rápidos** sobre la miniatura (ver más tarde y a la cola) y fila de **Tus canales** en el inicio.
- **Reproductor** con acciones de solo ícono (me gusta, ver más tarde, playlist, cola, descargar con aro de progreso, compartir, repetir) y controles propios: doble toque para saltar 5/10/15/30 s, mantener apretado para 2x, barra de progreso, pantalla completa, ventana flotante (PiP) y segundo plano con notificación.
- **Velocidad** de 0.25x a 3x (chips y deslizador), calidad por resolución, repetir, temporizador de apagado y reproducción automática del siguiente relacionado.
- **Cola** de reproducción y videos relacionados debajo del video.
- **Descargas** en segundo plano (cola, notificación con progreso): video en MP4 (H.264 + AAC, hasta 1080p) en `Movies/Droxm` o solo audio M4A en `Music/Droxm`. Se reproducen sin conexión desde Biblioteca → Descargas.
- Inicio de sesión con la cuenta de Google (WebView) y registro de reproducción para diagnosticar fallos.

## Pendiente

- Playlists de la cuenta (las locales ya están) y comentarios.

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
