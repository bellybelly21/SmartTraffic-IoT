# SmartTraffic IoT — Sistema de Semaforización Inteligente y Control de Emergencias

Sistema ciberfísico IoT para la gestión adaptativa de tráfico vehicular y prioridad de paso de emergencias en el **Cruce Principal A-B**, integrando un nodo de borde **Arduino UNO R4 WiFi** (Renesas RA4M1 + ESP32-S3), un **sensor ultrasónico HC-SR04**, un **módulo semáforo LED** (lógica activa en bajo), una aplicación nativa **Android en Kotlin (Material 3)** y respaldo de auditoría en **Firebase (Authentication + Cloud Firestore)**.

---

## 1. Problemática, Arquitectura y Stack Android

### Problemática y Ecosistema Conectado
Los cruces semafóricos de tiempo fijo generan congestión innecesaria, emisiones evitables de CO₂ por ralentí y demoras críticas para vehículos de emergencia. **SmartTraffic IoT** resuelve este escenario mediante tres capas acopladas de forma resiliente:

1. **Capa de Borde (Arduino UNO R4 WiFi):** Ejecuta una Máquina de Estados Finitos (FSM) autónoma (`Verde 4s → Amarillo 1.5s → Rojo 4s`), extiende dinámicamente la luz verde (+2s) cuando el sensor HC-SR04 detecta congestión (`< 25 cm`), registra el ahorro estimado de CO₂ (una vez por ciclo extendido) y aplica un retorno seguro (*Fail-Safe* a 30s) ante cualquier *Override* manual.
2. **Capa Móvil (Android Kotlin):** Permite a operadores autenticados visualizar el estado en vivo, monitorear telemetría, ejecutar comandos de emergencia (`POST /mode/green`, `POST /mode/red`, `POST /mode/sequence`) y persistir eventos localmente si se pierde Internet.
3. **Capa Nube (Firebase):** Centraliza la autenticación de operadores vía **Firebase Auth (TLS)** y almacena un log inmutable (*append-only*) en **Cloud Firestore**.

### Justificación de Herramientas y Compatibilidad Multi-dispositivo
* **Lenguaje y Asincronía:** Kotlin con `lifecycleScope` y `Dispatchers.IO` evita bloqueos del hilo principal (ANR) tanto en red HTTP como en operaciones SQLite.
* **UI Moderna y Multi-arquitectura:** Material 3 con recursos vectoriales (`.xml`), layouts `ScrollView` responsivos y bytecode puro (sin binarios `.so` nativos), garantizando compatibilidad en arquitecturas **ARMv7, ARM64 (arm64-v8a), x86 y x86_64**.
* **Compatibilidad de SDK y Tema Oscuro:** Configurado con `minSdk = 24` (Android 7.0+, cobertura >98% de dispositivos activos y soporte nativo de Android Keystore AES-256-GCM) y `targetSdk = 35`, con soporte completo para modo claro y oscuro (`values/themes.xml` y `values-night/themes.xml` + `values-night/colors.xml`).

---

## 2. Selección del Método de Comunicación Inalámbrica

| Criterio Técnico | **Wi-Fi Local HTTP (Elegido)** | Bluetooth / BLE | MQTT sobre Broker Externo |
| :--- | :--- | :--- | :--- |
| **Alcance / Distancia** | **30 – 100 m** (LAN / AP local) | 5 – 15 m (limitado para cruces viales) | Ilimitado (requiere acceso permanente a Internet) |
| **Consumo Energético** | Medio-Alto (~120–160 mA en MCU; mitigado con alimentación externa en poste) | Muy Bajo (~10–25 mA) | Medio (requiere *keep-alive* TCP/TLS constante) |
| **Estabilidad y Latencia** | **Alta en LAN (< 50 ms)**; opera sin depender de Internet | Sensible a interferencias y emparejamiento manual | Alta en nube, pero pierde control local si cae el ISP |
| **Adecuación al Proyecto** | **Óptima:** Un semáforo cuenta con red eléctrica fija y requiere control de baja latencia aun sin Internet. | Insuficiente por distancia física en un cruce real. | Excesiva dependencia de broker externo para emergencias locales. |

*Nota metodológica:* Adicionalmente, el microcontrolador mantiene **comunicación serial UART bidireccional** (`9600 baud`) para diagnóstico y control directo (`RED`, `GREEN`, `AUTO`, `STATUS`, `DUMP_BUF`, `CLEAR_BUF`).

---

## 3. Auditoría de Seguridad (ISO/IEC 27400), Integridad y Protección de Datos

| Control ISO/IEC 27400 | Implementación en SmartTraffic IoT | Archivo(s) de Evidencia |
| :--- | :--- | :--- |
| **Gestión de Secretos** | Credenciales Wi-Fi y `API_TOKEN` extraídos del código fuente hacia archivos ignorados en `.gitignore` (`arduino_secrets.h` y `local.properties` vía `BuildConfig`). | `arduino/.gitignore`, `app/build.gradle.kts`, `Config.kt` |
| **Seguridad de Transporte** | Política `network_security_config.xml` con `cleartextTrafficPermitted="false"` global (obliga HTTPS/TLS a Firebase e Internet) y excepción estricta solo a IPs de laboratorio local. | `res/xml/network_security_config.xml`, `AndroidManifest.xml` |
| **Semántica y Control de Acceso** | Comandos con efecto físico restringidos a `POST` (`GET /mode/*` retorna `405 Method Not Allowed`), validación exacta de cabecera `X-API-KEY` y reglas Firestore *append-only* con validación de esquema y tamaño (`<= 512` bytes). | `arduino_txt.ino`, `ControlActivity.kt`, `firebase/firestore.rules` |
| **Integridad en Codificación** | Cada respuesta JSON del Arduino incluye un checksum **CRC-16/CCITT-FALSE** (`"chk":"XXXX"`). Android recalcula y valida el CRC antes de actualizar la UI o guardar en la nube; paquetes alterados son descartados. | `arduino_txt.ino`, `IntegrityUtils.kt`, `ExampleUnitTest.kt` |
| **Protección de Datos Personales** | Credenciales gestionadas únicamente por Firebase Auth; mensajes de error sanitizados contra enumeración de usuarios; `allowBackup="false"`; **`uid` y payload cifrados en reposo con AES-256-GCM (Android Keystore)** dentro de SQLite. | `LoginActivity.kt`, `CryptoHelper.kt`, `OfflineDbHelper.kt` |

---

## 4. Evaluación de Almacenamiento Temporal Offline y Sincronización

### Dispositivo Móvil (Android — SQLite Cifrado)
* **Mecanismo:** `OfflineDbHelper.kt` (base `smarttraffic_cache.db`, versión 2) almacena `uid_enc`, `accion`, `valor_enc` y `created_at_ms` con cifrado AES-256-GCM.
* **Evitación de colisión con Firestore:** Se desactivó la caché en disco redundante de Firestore (`MemoryCacheSettings`) y se valida conectividad real mediante `ConnectivityManager` + `NET_CAPABILITY_VALIDATED` (aprovechando `ACCESS_NETWORK_STATE`). Si no hay Internet, el evento cae inmediatamente en SQLite cifrado.
* **Sincronización segura:** `syncOfflineEvents()` emplea un bloqueo atómico (`AtomicBoolean`) que impide condiciones de carrera y duplicados.
* **Capacidad estimada:** Cada registro cifrado ocupa ~420 bytes. Con la cuota FIFO de **500 eventos** (`MAX_PENDING_EVENTS = 500`), el consumo máximo de disco es **~210 KB** (menos del 0.001% del almacenamiento móvil), soportando más de **8 horas** de operación continua offline a 1 comando/minuto.

### Microcontrolador (Arduino UNO R4 WiFi — Buffer Circular en SRAM)
* **Recursos de hardware:** El microcontrolador Renesas RA4M1 dispone de **32 KB de SRAM**, **256 KB de Flash** y **8 KB de Data Flash (EEPROM emulada)**.
* **Mecanismo implementado:** Estructura circular `McuOfflineEvent mcuBuffer[20]` en SRAM (`~12 bytes/registro` = **240 bytes totales**, equivalente al **0.75% de la SRAM**). Cuando el Wi-Fi se desconecta, registra automáticamente eventos críticos (congestión extendida, retorno *Fail-Safe*, pérdida de enlace y *overrides* por Serial), expone el contador `"mcu_buf"` en el JSON al reconectar y permite auditoría por UART (`DUMP_BUF`).
* **Evaluación de capacidad:** Si se requiriera persistencia ante cortes eléctricos (no volátil), los 8 KB de Data Flash soportarían hasta ~650 eventos, considerando un límite de desgaste de ~100,000 ciclos de borrado/escritura.

---

## 5. Evaluación y Optimización del Consumo Energético

### Nodo IoT (Alimentación 5V DC)
| Componente | Consumo Estimado | Optimización Aplicada |
| :--- | :--- | :--- |
| Arduino UNO R4 WiFi (RA4M1 + ESP32-S3 activo) | ~130 – 160 mA | Reconexión Wi-Fi espaciada cada `10 s` en caso de caída en lugar de escaneo continuo. |
| Sensor Ultrasónico HC-SR04 | ~15 mA (en disparo) / ~2 mA (reposo) | **Muestreo restringido a `500 ms` solo durante luz verde** (`SENSOR_SAMPLE_MS = 500`), reduciendo >95% las ráfagas ultrasónicas y eliminando bloqueos de `pulseIn()`. |
| Módulo Semáforo LED (1 LED activo a la vez) | ~15 – 20 mA | Exclusión mutua en FSM (`LIGHT_ON`/`LIGHT_OFF`), evitando encendido simultáneo de múltiples canales. |
| **Total Sistema IoT (Promedio)** | **~165 mA @ 5V (~0.83 W)** | Con una batería de respaldo de 10,000 mAh (5V, eficiencia 85%), ofrece **~51 horas** de autonomía continua. |

### Dispositivo Móvil (Android)
* **Control de ciclo de vida:** `ControlActivity.onPause()` cancela inmediatamente `pollingJob`, llevando el consumo de red en segundo plano a **0 mA**.
* **Intervalo de consulta:** `POLLING_INTERVAL_MS = 4000 ms` (15 peticiones ligeras/minuto de ~110 bytes) evita mantener la radio Wi-Fi en estado de alta potencia continua, consumiendo `< 1.5%` de batería por hora de monitoreo activo en pantalla.

---

## 6. Plan de Contingencia y Continuidad Operativa

| Escenario de Falla | Mecanismo de Contingencia Automático | Tiempo de Recuperación (RTO) |
| :--- | :--- | :--- |
| **Caída de señal Wi-Fi local** | Arduino continúa ejecutando la FSM de forma autónoma en el borde (*Edge Computing*), registra eventos en `mcuBuffer` y reintenta conexión cada 10s sin detener el semáforo. | Automático (< 10 s tras volver el AP) |
| **Desconexión de la app durante un Override** | Temporizador *Fail-Safe* en hardware (`OVERRIDE_TIMEOUT = 30000 ms`) devuelve automáticamente el semáforo al ciclo inteligente. | Exactamente 30 segundos |
| **Caída de Internet (sin acceso a Firebase)** | La app detecta ausencia de `NET_CAPABILITY_VALIDATED`, mantiene el control local del cruce por Wi-Fi y guarda el log cifrado en SQLite hasta que regrese Internet. | Inmediato (0 pérdida de operación local) |
| **Falla física o desconexión del sensor HC-SR04** | `pulseIn(echoPin, HIGH, 25000)` aplica timeout de 25 ms devolviendo `999` (sin bloqueo); el semáforo opera con tiempos base nominales. | 0 ms (degradación elegante) |
| **Paquete corrupto o manipulado en red** | `IntegrityUtils.verifyPayloadIntegrity()` rechaza cualquier JSON cuyo CRC-16 no coincida y muestra alerta en el badge superior. | Inmediato (siguiente ciclo de polling) |

---

## 7. Configuración Rápida y Pruebas

1. **Arduino IDE:** Copia `arduino/arduino_txt/arduino_secrets.h.example` como `arduino_secrets.h` y completa tu SSID 2.4 GHz, contraseña y token (`ST_IOT_2026_SECURE`).
2. **Android Studio:** Agrega al archivo `SmartTrafficIoT/local.properties` la línea `SMARTTRAFFIC_API_TOKEN=ST_IOT_2026_SECURE` (ver `local.properties.example`).
3. **Pruebas unitarias:** Ejecuta `./gradlew test` (o clic derecho → *Run 'ExampleUnitTest'* en Android Studio) para validar CRC-16, detección de paquetes manipulados y validación estricta de IPs.
