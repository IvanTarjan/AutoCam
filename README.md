# AutoCam (CamView)

Visor de cámara delantera y trasera para head units Topway TS10 / UIS7862 (Android 10) con sistema 360.
Reemplaza a la app 360 del fabricante cuando solo se necesitan las cámaras delantera y trasera.

- Lee la cámara 0 (mosaico 2x2 de las cuatro entradas AHD) y aplana el ojo de pez en un shader OpenGL.
- Se abre sola al poner marcha atrás (trasera); al soltarla muestra la delantera 10 s, con botón "Mantener".
- Tocar la imagen alterna delantera / trasera. Barra lateral estilo Android Auto: Cerrar, Mantener, Enfocado / Amplio, Ajustes.
- Líneas de guía de distancia sobre el piso (rojo → ámbar → verde), ajustables en Ajustes (altura, ancho del auto, cabeceo, campo de visión).

## Cómo funciona la marcha atrás

`ReverseService` se suscribe por reflexión a `android.tw.john.TWCan` (API del fabricante, la misma que usa la app 360) y
recibe `onReverse(int)`. Necesita, una sola vez por adb:

```
adb install -r camview.apk
adb shell pm grant org.headunit.camview android.permission.CAMERA
adb shell appops set org.headunit.camview SYSTEM_ALERT_WINDOW allow
adb shell cmd notification allow_listener org.headunit.camview/org.headunit.camview.EarlyStartListener
```

La última línea hace que el sistema inicie la app muy temprano en el arranque.
Si la app 360 del fabricante (`com.baony.tw360`) sigue activa, las dos pelean por la cámara: `pm disable-user --user 0 com.baony.tw360`.

## Compilar

Sin Gradle: Android SDK (build-tools 35, platform android-35) y JDK; `./build.sh` genera `camview.apk` (firma con un
`debug.keystore` que se crea solo la primera vez).

Probado solo en un Toyota Corolla 2016 con las cámaras centradas; los valores por defecto de altura, ancho y cabeceo son
estimaciones y se afinan en Ajustes.
