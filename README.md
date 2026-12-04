# Canales RD — App Android TV para TiVo Stream

App de televisión con canales dominicanos en vivo. Se maneja solo con el mando:
**▲ ▼ cambian de canal**, como en una tele normal.

---

## 1. Conseguir el APK (sin instalar nada en el ordenador)

1. Crea una cuenta en https://github.com (si no tienes).
2. Crea un repositorio nuevo (botón **New**), por ejemplo `canales-rd`.
   **Tiene que ser público** (Public): la app lee la lista de canales desde ahí.
   La lista solo contiene direcciones públicas de los canales; no hay nada privado.
3. Dentro del repositorio pulsa **"uploading an existing file"** y arrastra
   **todo el contenido** de esta carpeta (no la carpeta en sí).
   Comprueba que se sube también la carpeta `.github`.
4. Pulsa **Commit changes**.
5. Ve a la pestaña **Actions**. Verás "Compilar APK" en marcha (tarda unos 5 minutos).
6. Cuando salga en verde ✅, entra en él y, abajo, en **Artifacts**, descarga
   **CanalesRD-apk**. Es un zip; dentro está `CanalesRD.apk`.

Cada vez que cambies código en GitHub se genera un APK nuevo automáticamente.

---

## 2. Instalar en el TiVo Stream

### Activar el modo desarrollador (solo la primera vez)
1. En el TiVo: **Ajustes → Preferencias del dispositivo → Información**.
2. Baja hasta **Compilación** y pulsa OK **7 veces** seguidas. Saldrá "Ya eres desarrollador".
3. Vuelve a **Preferencias del dispositivo → Opciones para desarrolladores**
   y activa **Depuración USB**.
4. Apunta la IP del TiVo: **Ajustes → Red e Internet → (tu wifi)**.

### Instalar con ADB desde el ordenador (Windows)
1. Descarga "SDK Platform-Tools" de Google y descomprímelo.
2. Abre una terminal en esa carpeta y ejecuta:
   ```
   adb connect IP_DEL_TIVO:5555
   adb install -r CanalesRD.apk
   ```
3. La primera vez, el TiVo pregunta si permites la depuración: marca
   "Permitir siempre" y acepta.

> Si `adb connect` no conecta, alternativa: instala en el TiVo y en el móvil la
> app **"Send files to TV"**, envía el APK y ábrelo desde el TiVo (te pedirá
> permitir "orígenes desconocidos" para esa app).

Para actualizar, repite `adb install -r CanalesRD.apk`: se instala encima, sin perder nada.

---

## 3. Uso con el mando

| Botón | Acción |
|---|---|
| ▲ / CH+ | Canal siguiente |
| ▼ / CH- | Canal anterior |
| OK | Muestra qué canal es |
| ◀ / ▶ | Abre la guía de canales |
| En la guía: ▲▼ y OK | Elegir canal |
| ATRÁS | Cierra la guía. En la tele, pulsar **dos veces** para salir |
| Números (si el mando tiene) | Ir directo a un canal |

- La app recuerda el último canal y arranca en él.
- Al encender el TiVo (arranque completo) la app se abre sola.
- **Diagnóstico del mando**: al final de la guía. Muestra el código de cada
  botón pulsado; sirve para comprobar qué botones llegan a la app.

---

## 4. Añadir, quitar o cambiar canales (sin recompilar)

Edita `channels/channels.json` directamente en GitHub (icono del lápiz ✏️) y
pulsa **Commit changes**. El TiVo descarga la lista nueva la próxima vez que se
abra la app (GitHub puede tardar unos 5 minutos en servir la versión nueva).

Si no hay internet o GitHub falla, la app usa la última lista buena que
descargó, y si no, la que va dentro del APK.

### Campos de cada canal

```json
{
  "number": 5,
  "name": "Telemicro",
  "logo": "https://.../logo.png",
  "type": "hls",
  "url": "https://.../playlist.m3u8",
  "enabled": true,
  "fallback": { "type": "web", "url": "https://.../en-vivo/" }
}
```

| Campo | Qué es |
|---|---|
| `number` | Número del canal (como en la tele) |
| `name` | Nombre que aparece en pantalla |
| `logo` | Imagen del logo (puede ir vacío: `""`) |
| `type` | `hls` (m3u8), `dash` (mpd), `dailymotion`, `web` |
| `url` | Dirección de la señal |
| `enabled` | `false` para ocultarlo sin borrarlo |
| `fallback` | Opcional. Plan B si la señal principal falla |

### Cómo encontrar la dirección de un canal nuevo
1. Abre la página "En vivo" del canal en Chrome (mejor en incógnito, Ctrl+Shift+N).
2. **Ctrl+Shift+I** → pestaña **Network** → escribe `m3u8` en Filter.
3. Recarga y dale a play. Copia la **primera** línea (Request URL).
   - Si no lleva `token=`, `sig=`, `sec=`, `expires=`… → `type: "hls"`.
   - Si lleva esos parámetros, caduca: no sirve.
4. Si aparece Dailymotion, filtra por `geo.dailymotion` y usa esa URL con
   `type: "dailymotion"`.

> Cuidado con las comas: cada canal va entre `{ }` y separado del siguiente
> por una coma; el último no lleva coma. Puedes validar el fichero en
> https://jsonlint.com antes de guardarlo. Si el JSON está mal, la app lo
> ignora y sigue usando la lista anterior.

---

## 5. Limitaciones conocidas de este prototipo

- Si un canal no funciona, la app reintenta, prueba el plan B y, si nada va,
  muestra un aviso y reintenta cada 30 s. Todavía no salta solo los canales
  caídos al hacer zapping.
- Los canales de Dailymotion pueden mostrar un anuncio antes de empezar; termina solo.
- Algunos programas se bloquean fuera de RD por derechos: se verá el aviso del propio canal.
- El arranque automático funciona tras encender el TiVo de cero; al despertar
  de reposo vuelve a la pantalla de inicio del TiVo.
- La clave de firma (`app/debug.keystore`) está en el repositorio para que las
  actualizaciones se instalen encima. Es suficiente para una app privada.
