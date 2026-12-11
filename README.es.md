# GeoReminder

> Notas con ubicación para Android: escribe una nota, asóciala a un lugar y recibe un aviso cuando llegues.

[![Android](https://img.shields.io/badge/Android-8.0%2B-green)](#compilar-desde-el-código)
[![License](https://img.shields.io/github/license/fraugz/GeoReminder)](LICENSE)
[![Language](https://img.shields.io/badge/language-Kotlin-purple)](#compilar-desde-el-código)

| Idioma   | Documento |
|----------|-----------|
| English  | [README.md](README.md) |
| Español  | [README.es.md](README.es.md) |

---

## Características

- 📝 Notas vinculadas a una o varias áreas geográficas
- 📍 Notificaciones por geovallas al entrar en un área, también tras reiniciar el dispositivo
- 🔍 Búsqueda de lugares (geocodificación Photon) con selector de varios resultados y mapa
- 🔁 Número de repeticiones y tiempo de espera configurables, con reinicio del contador
- 🚶 Avisos "se ha pasado por" que no consumen una repetición
- 🕑 Historial de notificaciones e indicador del último disparo por nota
- 📱 Android 8.0 o superior (API 26), target API 35

> Para que los avisos funcionen hacen falta los permisos de ubicación en segundo plano y de notificaciones. Todos los datos se guardan en local.

Consulta [CHANGELOG.md](CHANGELOG.md) para más detalles.

## Compilar desde el código

1. Clona el repositorio y ábrelo en Android Studio (JDK 17), o usa la línea de comandos:

```bash
./gradlew :app:assembleDebug
```

En Windows usa `.\gradlew.bat`. Resultado: `app/build/outputs/apk/debug/app-debug.apk`.

## Contribuir

- Abre un issue con contexto y pasos para reproducir
- Commits pequeños y enfocados; una rama por funcionalidad o corrección

## Licencia

Distribuido bajo la licencia MIT. Consulta [LICENSE](LICENSE) para más detalles.
