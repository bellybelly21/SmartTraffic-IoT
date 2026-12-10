<div align="center">

# 🚦 SmartTraffic IoT
### Sistema ciberfísico de semaforización inteligente y control de emergencias

[![Kotlin](https://img.shields.io/badge/Kotlin-Android%20Nativo-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Android SDK](https://img.shields.io/badge/Android-SDK%2024%E2%80%9335-3DDC84?style=for-the-badge&logo=android&logoColor=white)](https://developer.android.com/)
[![Material 3](https://img.shields.io/badge/UI-Material%20Design%203-6750A4?style=for-the-badge&logo=materialdesign&logoColor=white)](https://m3.material.io/)
[![Arduino UNO R4 WiFi](https://img.shields.io/badge/Hardware-Arduino%20UNO%20R4%20WiFi-00979D?style=for-the-badge&logo=arduino&logoColor=white)](https://docs.arduino.cc/hardware/uno-r4-wifi/)
[![Firebase](https://img.shields.io/badge/Backend-Firebase%20Auth%20%26%20Firestore-FFCA28?style=for-the-badge&logo=firebase&logoColor=black)](https://firebase.google.com/)
[![Security](https://img.shields.io/badge/Seguridad-ISO%2FIEC%2027400%20%7C%20AES--256--GCM-0F172A?style=for-the-badge&logo=shield&logoColor=white)](#4-auditoría-de-seguridad-isoiec-27400-e-integridad)

**Gestión adaptativa de flujo vehicular en tiempo real, extensión dinámica por densidad de tráfico, reducción de emisiones de CO₂ y prioridad de paso para vehículos de emergencia en el Cruce Principal A-B.**

[Arquitectura](#-1-arquitectura-del-ecosistema) • [Stack Tecnológico](#-2-stack-tecnológico-y-componentes) • [Comunicaciones](#-3-selección-del-protocolo-de-comunicación) • [Seguridad](#-4-auditoría-de-seguridad-isoiec-27400-e-integridad) • [Resiliencia y Energía](#-5-almacenamiento-offline-energía-y-contingencia) • [Estructura](#-6-estructura-del-repositorio) • [Despliegue](#-7-guía-rápida-de-configuración-y-pruebas)

</div>

---

## 📱 Vista Previa de la Aplicación Móvil (Material 3)

La aplicación nativa en **Kotlin** soporta modo claro y oscuro (`values/` y `values-night/`), vectoriales dinámicos para la representación del semáforo y sincronización resiliente en tiempo real:

<div align="center">
  <table>
    <tr>
      <td align="center">
        <img src="https://github.com/user-attachments/assets/6bdd7dca-dca1-4fb1-9289-03a1b0dbac12" width="270" alt="Pantalla de Inicio de Sesión"/>
        <br />
        <sub><b>1. Autenticación Segura</b><br/>Firebase Auth (TLS) con sanitización de errores</sub>
      </td>
      <td align="center">
        <img src="https://github.com/user-attachments/assets/77837134-940e-42ae-bb5f-0d5e8f771449" width="270" alt="Panel de Control y Telemetría"/>
        <br />
        <sub><b>2. Telemetría y Control de Emergencias</b><br/>Estado en vivo, radar HC-SR04, ahorro CO₂ y Override</sub>
      </td>
    </tr>
  </table>
</div>

---

## 🏗️ 1. Arquitectura del Ecosistema

Los cruces semafóricos de tiempo fijo generan congestión innecesaria, emisiones evitables de CO₂ por ralentí y demoras críticas ante emergencias. **SmartTraffic IoT** resuelve este escenario acoplando tres capas independientes y tolerantes a fallos:

```mermaid
flowchart LR
    subgraph EDGE["🔌 Capa de Borde (Arduino UNO R4 WiFi)"]
        direction TB
        MCU["Renesas RA4M1 + ESP32-S3<br/>(FSM Autónoma + API HTTP)"]
        SENSOR["Sensor Ultrasónico HC-SR04<br/>(Detección < 25 cm)"]
        LEDS["Módulo Semáforo LED<br/>(Lógica Activa en Bajo)"]
        SRAM["Buffer Circular SRAM<br/>(20 eventos offline)"]
        SENSOR -->|Echo / Trigger| MCU
        MCU -->|Exclusión Mutua| LEDS
        MCU <-->|Sin Wi-Fi| SRAM
    end

    subgraph MOBILE["📱 Capa Móvil (Android Kotlin)"]
        direction TB
        UI["ControlActivity (Material 3)<br/>Polling 4s + Override Emergencia"]
        CRC["IntegrityUtils<br/>Verificación CRC-16/CCITT-FALSE"]
        DB["OfflineDbHelper + CryptoHelper<br/>SQLite + AES-256-GCM (Keystore)"]
        UI <--> CRC
        UI <-->|Sin Internet| DB
    end

    subgraph CLOUD["☁️ Capa Nube (Firebase)"]
        direction TB
        AUTH["Firebase Authentication<br/>(Sesión TLS)"]
        FS["Cloud Firestore<br/>(Log Inmutable Append-Only)"]
    end

    MCU <-->|"HTTP REST LAN (< 50 ms)<br/>JSON + X-API-KEY + CRC-16"| CRC
    UI <-->|"HTTPS / TLS"| AUTH
    UI -->|"HTTPS / TLS (Sync Atómica)"| FS
```

### Máquina de Estados Finitos (FSM) y *Fail-Safe* en Hardware

El microcontrolador opera de forma autónoma en el borde sin depender de conexión a Internet ni de la aplicación móvil:

```mermaid
stateDiagram-v2
    [*] --> VERDE
    VERDE --> VERDE : Congestión detectada (< 25 cm)\nExtiende +2s (1 vez/ciclo) + Registra CO₂
    VERDE --> AMARILLO : Tiempo cumplido (4s base / 6s ext.)
    AMARILLO --> ROJO : 1.5s
    ROJO --> VERDE : 4s

    VERDE --> OVERRIDE : POST /mode/red o /mode/green
    AMARILLO --> OVERRIDE : POST /mode/red o /mode/green
    ROJO --> OVERRIDE : POST /mode/red o /mode/green

    OVERRIDE --> VERDE : POST /mode/sequence\no Fail-Safe automático (30s)
```

---

## 🧰 2. Stack Tecnológico y Componentes

| Capa | Tecnología / Componente | Rol en el Sistema | Archivos Clave |
| :--- | :--- | :--- | :--- |
| **Hardware IoT** | **Arduino UNO R4 WiFi** (Renesas RA4M1 + ESP32-S3) | Ejecución de FSM, servidor HTTP embebido, cálculo de CO₂ y buffer SRAM. | `arduino/arduino_txt/arduino_txt.ino` |
| **Sensores y Actuadores** | **HC-SR04** + **Módulo Semáforo LED** | Detección vehicular no bloqueante (`timeout 25 ms`) y señalización visual activa en bajo. | `arduino/arduino_txt/arduino_txt.ino` |
| **App Nativa** | **Kotlin + Coroutines** (`lifecycleScope`, `Dispatchers.IO`) | Concurrencia sin bloqueo de UI (ANR) para peticiones HTTP LAN y SQLite. | `ControlActivity.kt`, `LoginActivity.kt` |
| **UI / UX Móvil** | **Material 3** + Vector Drawables XML | Interfaz responsiva (`ScrollView`), soporte Light/Dark Mode y compatibilidad `minSdk 24`–`targetSdk 35` (`ARMv7`, `ARM64`, `x86`, `x86_64`). | `res/layout/`, `res/drawable/`, `res/values-night/` |
| **Criptografía e Integridad** | **Android Keystore (AES-256-GCM)** + **CRC-16/CCITT-FALSE** | Cifrado en reposo de datos locales y validación de integridad de paquetes JSON. | `CryptoHelper.kt`, `IntegrityUtils.kt`, `OfflineDbHelper.kt` |
| **Nube y Auditoría** | **Firebase Auth** + **Cloud Firestore** | Autenticación de operadores sobre TLS y registro histórico inmutable (*append-only*). | `firebase/firestore.rules`, `google-services.json` |

### Detalle de Módulos Implementados

* **Firmware de Borde (`arduino_txt.ino`):**
  * **Endpoints HTTP Locales:** Telemetría JSON firmada con checksum `"chk":"XXXX"` (**CRC-16/CCITT-FALSE**) y contador `"mcu_buf"`, más comandos de emergencia `POST /mode/green`, `POST /mode/red` y `POST /mode/sequence`.
  * **Consola de Diagnóstico UART (`9600 baud`):** Soporta comandos seriales directos (`RED`, `GREEN`, `AUTO`, `STATUS`, `DUMP_BUF`, `CLEAR_BUF`) para inspección en campo.
* **Aplicación Android (`com.example.smarttraffic`):**
  * `LoginActivity.kt`: Inicio de sesión con Firebase Auth y mitigación de enumeración de cuentas.
  * `ControlActivity.kt`: Monitoreo cada `4000 ms`, despacho de comandos con cabecera `X-API-KEY` y sincronización automática con Firestore.
  * `IntegrityUtils.kt`: Recalcula el CRC-16 de cada trama recibida; si el paquete fue alterado o corrupto, se descarta y alerta en pantalla.
  * `OfflineDbHelper.kt` & `CryptoHelper.kt`: Cola FIFO cifrada en SQLite (`smarttraffic_cache.db` v2) con sincronización atómica mediante `AtomicBoolean`.

---

## 📡 3. Selección del Protocolo de Comunicación

| Criterio Técnico | **Wi-Fi Local HTTP (Elegido)** | Bluetooth / BLE | MQTT sobre Broker Externo |
| :--- | :--- | :--- | :--- |
| **Alcance / Distancia** | **30 – 100 m** (LAN / AP local) | 5 – 15 m (insuficiente en cruces viales) | Ilimitado (exige Internet permanente) |
| **Consumo Energético** | Medio-Alto (~120–160 mA en MCU; alimentado en poste) | Muy Bajo (~10–25 mA) | Medio (*keep-alive* TCP/TLS continuo) |
| **Estabilidad y Latencia** | **Alta en LAN (< 50 ms)**; opera sin Internet | Sensible a interferencias y emparejamiento | Alta en nube, pero pierde control si cae el ISP |
| **Adecuación al Caso** | **Óptima:** Control inmediato de emergencia en el sitio aun ante cortes de Internet. | Limitado por rango físico de operación. | Dependencia crítica de conectividad externa. |

---

## 🛡️ 4. Auditoría de Seguridad (ISO/IEC 27400) e Integridad

| Control ISO/IEC 27400 | Implementación en SmartTraffic IoT | Evidencia en el Repositorio |
| :--- | :--- | :--- |
| **Gestión de Secretos** | Credenciales Wi-Fi y `API_TOKEN` aislados del código fuente mediante archivos excluidos en `.gitignore` e inyección vía `BuildConfig`. | `arduino/.gitignore`, `app/build.gradle.kts`, `Config.kt` |
| **Seguridad de Transporte** | `cleartextTrafficPermitted="false"` a nivel global (exige HTTPS/TLS hacia Firebase e Internet) con excepción estricta solo para subredes locales de laboratorio. | `res/xml/network_security_config.xml`, `AndroidManifest.xml` |
| **Control de Acceso y API** | Acciones físicas restringidas exclusivamente a `POST` (`GET /mode/*` retorna `405 Method Not Allowed`), validación estricta de `X-API-KEY` y reglas Firestore *append-only* (`<= 512` bytes). | `arduino_txt.ino`, `ControlActivity.kt`, `firebase/firestore.rules` |
| **Integridad de Datos** | Cada payload JSON del Arduino incluye firma **CRC-16/CCITT-FALSE** (`"chk"`). Android valida la firma antes de actualizar UI o subir registros. | `arduino_txt.ino`, `IntegrityUtils.kt`, `ExampleUnitTest.kt` |
| **Privacidad y Cifrado en Reposo** | `allowBackup="false"`, sin caché redundante en disco de Firestore (`MemoryCacheSettings`), y **`uid` + payload cifrados con AES-256-GCM (Android Keystore)** en SQLite. | `LoginActivity.kt`, `CryptoHelper.kt`, `OfflineDbHelper.kt` |

---

## ⚡ 5. Almacenamiento Offline, Energía y Contingencia

### Resiliencia Offline en Ambos Extremos
* **Móvil (SQLite Cifrado — `smarttraffic_cache.db`):** Verifica conectividad real con `ConnectivityManager` + `NET_CAPABILITY_VALIDATED`. Ante pérdida de Internet, almacena hasta **500 eventos FIFO** (`~420 bytes/registro` cifrado = **~210 KB totales**, `< 0.001%` del almacenamiento), garantizando **> 8 horas** de operación continua offline (a 1 comando/min) sin colisiones ni duplicados (`AtomicBoolean`).
* **Microcontrolador (Buffer Circular en SRAM):** El Renesas RA4M1 (`32 KB` SRAM / `256 KB` Flash / `8 KB` Data Flash) mantiene un ring buffer `McuOfflineEvent mcuBuffer[20]` (`240 bytes` = **0.75% de la SRAM**) que registra eventos críticos durante cortes de Wi-Fi y los reporta al reconectar (`"mcu_buf"`).

### Perfil de Consumo Energético
* **Nodo IoT (`~165 mA @ 5V` / `~0.83 W`):**
  * Muestreo del sensor HC-SR04 restringido a intervalos de `500 ms` **únicamente durante luz verde** (`SENSOR_SAMPLE_MS = 500`), reduciendo **> 95%** las ráfagas ultrasónicas.
  * Exclusión mutua de LEDs en FSM (`15–20 mA`) y reconexión Wi-Fi espaciada cada `10 s`.
  * **Autonomía estimada:** **~51 horas** continuas con una batería de respaldo de `10,000 mAh` (5V, eficiencia 85%).
* **Dispositivo Móvil:** `ControlActivity.onPause()` cancela `pollingJob` inmediatamente (**0 mA** en segundo plano); en primer plano, el polling cada `4000 ms` (~110 bytes/trama) consume **< 1.5% de batería/hora**.

### Plan de Contingencia y Recuperación (RTO)

| Escenario de Falla | Mecanismo Automático de Respuesta | RTO |
| :--- | :--- | :--- |
| **Caída de Wi-Fi local** | Arduino mantiene la FSM autónoma en el borde, guarda eventos en `mcuBuffer` y reintenta conexión cada `10 s`. | `< 10 s` tras volver el AP |
| **Cierre de app durante Override** | Temporizador *Fail-Safe* por hardware (`OVERRIDE_TIMEOUT = 30000 ms`) retorna el semáforo al ciclo adaptativo. | Exactamente `30 s` |
| **Corte de Internet (sin Firebase)** | Operación local Wi-Fi ininterrumpida; auditoría cifrada en SQLite con sincronización automática al recuperar red. | `0 ms` (continuidad total) |
| **Desconexión del sensor HC-SR04** | `pulseIn(..., 25000)` aplica timeout de `25 ms` devolviendo `999` sin bloquear el bucle; opera con tiempos base. | `0 ms` (degradación elegante) |
| **Trama corrupta o manipulada** | `IntegrityUtils.verifyPayloadIntegrity()` descarta el paquete con CRC inválido y notifica en el badge superior. | Siguiente ciclo (`4 s`) |

---

## 📂 6. Estructura del Repositorio

```text
SmartTraffic-IoT/
├── arduino/
│   └── arduino_txt/
│       ├── arduino_txt.ino               # Firmware FSM, Servidor HTTP, CRC-16, Buffer SRAM y UART
│       └── arduino_secrets.h.example     # Plantilla de credenciales Wi-Fi y API Key
├── SmartTrafficIoT/
│   ├── app/
│   │   ├── build.gradle.kts              # Configuración SDK 24-35, Material 3, Firebase y BuildConfig
│   │   └── src/
│   │       ├── main/
│   │       │   ├── AndroidManifest.xml
│   │       │   ├── java/com/example/smarttraffic/
│   │       │   │   ├── Config.kt         # Gestión de tokens y parámetros de red
│   │       │   │   ├── ControlActivity.kt# Dashboard en vivo, polling, overrides y sync
│   │       │   │   ├── CryptoHelper.kt   # Cifrado AES-256-GCM respaldado por Android Keystore
│   │       │   │   ├── IntegrityUtils.kt # Validación CRC-16/CCITT-FALSE y sanitización IP
│   │       │   │   ├── LoginActivity.kt  # Autenticación segura con Firebase Auth
│   │       │   │   └── OfflineDbHelper.kt# Persistencia local cifrada en SQLite (FIFO 500)
│   │       │   └── res/                  # Layouts Material 3, drawables LED, temas Light/Dark y XML security
│   │       ├── test/                     # Pruebas unitarias JVM (CRC-16, manipulación de paquetes, IPs)
│   │       └── androidTest/              # Pruebas instrumentadas Android
│   ├── firebase/
│   │   └── firestore.rules               # Reglas de seguridad append-only y validación de esquema
│   └── local.properties.example          # Plantilla para SMARTTRAFFIC_API_TOKEN
└── README.md
```

---

## 🚀 7. Guía Rápida de Configuración y Pruebas

1. **Firmware (Arduino IDE):**
   * Copia `arduino/arduino_txt/arduino_secrets.h.example` como `arduino_secrets.h`.
   * Define tu red Wi-Fi `2.4 GHz`, contraseña y `API_TOKEN` (ej. `ST_IOT_2026_SECURE`).
   * Carga `arduino_txt.ino` en la placa **Arduino UNO R4 WiFi** y verifica la IP asignada en el Monitor Serial (`9600 baud`).
2. **Backend (Firebase Console):**
   * Habilita **Authentication** (Correo/Contraseña) y **Cloud Firestore**.
   * Despliega las reglas de seguridad contenidas en `SmartTrafficIoT/firebase/firestore.rules` y coloca tu `google-services.json` en `SmartTrafficIoT/app/`.
3. **Aplicación Móvil (Android Studio):**
   * Añade en `SmartTrafficIoT/local.properties` (ver `local.properties.example`):
```properties
SMARTTRAFFIC_API_TOKEN=ST_IOT_2026_SECURE
```
   * Compila e instala en un dispositivo o emulador con **Android 7.0 (API 24) o superior**.
4. **Ejecución de Pruebas Unitarias:**
   ```bash
   cd SmartTrafficIoT
   ./gradlew test
   ```
   Valida el cálculo de checksum **CRC-16/CCITT-FALSE**, el rechazo de payloads alterados y la validación estricta de direcciones IP locales (`ExampleUnitTest.kt`).
