#include "WiFiS3.h"
#include "arduino_secrets.h"

// Credenciales y token cargados desde archivo externo excluido en .gitignore
char ssid[] = SECRET_SSID;
char pass[] = SECRET_PASS;
const String API_TOKEN = SECRET_API_TOKEN;

WiFiServer server(80);

// Pines Semáforo (lógica invertida / ánodo común) y Sensor Ultrasónico HC-SR04
const int pinRed = 2;
const int pinYellow = 3;
const int pinGreen = 4;
const int trigPin = 6;
const int echoPin = 7;

const int LIGHT_ON = HIGH;
const int LIGHT_OFF = LOW;

// Estados y Máquina de Estados Finitos (FSM)
int currentMode = 0; // 0: FSM Auto, 1: Override Rojo, 2: Override Verde
int seqState = 0;    // 0: Verde, 1: Amarillo, 2: Rojo
unsigned long previousMillis = 0;
unsigned long overrideStartMillis = 0;
const unsigned long OVERRIDE_TIMEOUT = 30000; // Fail-Safe: 30 segundos
unsigned long intervals[] = {4000, 1500, 4000};

// Optimización energética HC-SR04 y control exacto de extensión de ciclo
const unsigned long SENSOR_SAMPLE_MS = 500;
unsigned long lastSensorReadMs = 0;
bool extendedThisCycle = false;
long lastDistanceCm = 999;
float co2SavedGrams = 0.0;

// Contador de activaciones del HC-SR04 y factor de CO2 estimado
unsigned long sensorTriggerCount = 0;
bool objectPresent = false;
const int DETECT_ON_CM = 25;              // Activa conteo por debajo de 25 cm
const int DETECT_OFF_CM = 30;             // Rearma conteo a partir de 30 cm
const float CO2_GRAMS_PER_TRIGGER = 0.5;  // Cambia a 1.0 si prefieres 1 g por detección

// Reconexión Wi-Fi no bloqueante en loop()
unsigned long lastWifiRetryMs = 0;
const unsigned long WIFI_RETRY_INTERVAL_MS = 10000;
bool wifiWasConnected = false;

// Buffer circular en SRAM para eventos offline en el microcontrolador
// 20 registros x ~12 bytes = ~240 bytes (~0.75% de los 32 KB SRAM del RA4M1)
struct McuOfflineEvent {
  unsigned long uptimeSec;
  uint8_t eventCode; // 1=CONGESTION_EXT, 2=FAILSAFE, 3=WIFI_LOST, 4=OVERRIDE_RED, 5=OVERRIDE_GREEN
  int distCm;
};
const int MCU_BUF_CAPACITY = 20;
McuOfflineEvent mcuBuffer[MCU_BUF_CAPACITY];
int mcuBufHead = 0;
int mcuBufCount = 0;

void pushMcuBuffer(uint8_t eventCode, int distCm) {
  int idx = (mcuBufHead + mcuBufCount) % MCU_BUF_CAPACITY;
  if (mcuBufCount == MCU_BUF_CAPACITY) {
    mcuBufHead = (mcuBufHead + 1) % MCU_BUF_CAPACITY;
  } else {
    mcuBufCount++;
  }
  mcuBuffer[idx].uptimeSec = millis() / 1000;
  mcuBuffer[idx].eventCode = eventCode;
  mcuBuffer[idx].distCm = distCm;
}

void dumpMcuBufferSerial() {
  Serial.print("MCU_BUF:COUNT=");
  Serial.println(mcuBufCount);
  for (int i = 0; i < mcuBufCount; i++) {
    int idx = (mcuBufHead + i) % MCU_BUF_CAPACITY;
    Serial.print("MCU_BUF:ITEM:");
    Serial.print(mcuBuffer[idx].uptimeSec);
    Serial.print("s,code=");
    Serial.print(mcuBuffer[idx].eventCode);
    Serial.print(",dist=");
    Serial.println(mcuBuffer[idx].distCm);
  }
}

// Comparación en tiempo constante para validación de API Token (ISO/IEC 27400)
bool constantTimeEquals(const String &a, const String &b) {
  if (a.length() != b.length()) return false;
  uint8_t diff = 0;
  for (unsigned int i = 0; i < a.length(); i++) {
    diff |= (uint8_t)a[i] ^ (uint8_t)b[i];
  }
  return diff == 0;
}

// Valida cabecera X-API-KEY sin sensibilidad a mayúsculas/minúsculas en el nombre del header
bool hasValidApiKeyHeader(const String &rawReq) {
  int pos = rawReq.indexOf("\r\n");
  if (pos < 0) return false;
  pos += 2;

  while (pos < (int)rawReq.length()) {
    int lineEnd = rawReq.indexOf("\r\n", pos);
    if (lineEnd < 0) lineEnd = rawReq.length();
    if (lineEnd == pos) break; // Fin de headers

    String line = rawReq.substring(pos, lineEnd);
    int colonIdx = line.indexOf(':');
    if (colonIdx > 0) {
      String headerName = line.substring(0, colonIdx);
      headerName.trim();
      if (headerName.equalsIgnoreCase("X-API-KEY")) {
        String headerVal = line.substring(colonIdx + 1);
        headerVal.trim();
        return constantTimeEquals(headerVal, API_TOKEN);
      }
    }
    pos = lineEnd + 2;
  }
  return false;
}

// Integridad de datos: CRC-16/CCITT-FALSE (polinomio 0x1021, inicial 0xFFFF)
String computeCrc16Hex(const String &data) {
  uint16_t crc = 0xFFFF;
  for (unsigned int i = 0; i < data.length(); i++) {
    crc ^= ((uint16_t)(uint8_t)data[i]) << 8;
    for (int b = 0; b < 8; b++) {
      if (crc & 0x8000) {
        crc = (crc << 1) ^ 0x1021;
      } else {
        crc <<= 1;
      }
    }
  }
  char buf[5];
  snprintf(buf, sizeof(buf), "%04X", crc);
  return String(buf);
}

void setup() {
  Serial.begin(9600);
  Serial.setTimeout(50); // Evita bloqueos de 1000 ms en readStringUntil()
  pinMode(pinRed, OUTPUT);
  pinMode(pinYellow, OUTPUT);
  pinMode(pinGreen, OUTPUT);
  pinMode(trigPin, OUTPUT);
  pinMode(echoPin, INPUT);

  digitalWrite(pinRed, LIGHT_OFF);
  digitalWrite(pinYellow, LIGHT_OFF);
  digitalWrite(pinGreen, LIGHT_OFF);

  connectWiFiInitial();
  if (wifiWasConnected) {
    server.begin();
  }
  previousMillis = millis();
  updateLights(0);
}

void connectWiFiInitial() {
  if (WiFi.status() == WL_NO_MODULE) {
    Serial.println("ERR:NO_WIFI_MODULE");
    return; // Permite operar en modo autónomo Edge incluso sin módulo Wi-Fi
  }
  int attempts = 0;
  while (WiFi.status() != WL_CONNECTED && attempts < 5) {
    Serial.println("WIFI:CONNECTING");
    WiFi.begin(ssid, pass);
    delay(3000);
    attempts++;
  }
  if (WiFi.status() == WL_CONNECTED) {
    unsigned long ipWaitStart = millis();
    while (WiFi.localIP() == IPAddress(0, 0, 0, 0) && millis() - ipWaitStart < 5000) {
      delay(250);
    }
    if (WiFi.localIP() != IPAddress(0, 0, 0, 0)) {
      wifiWasConnected = true;
      Serial.print("WIFI:OK:");
      Serial.println(WiFi.localIP());
      return;
    }
  }
  pushMcuBuffer(3, 999);
  Serial.println("WIFI:OFFLINE_EDGE_MODE");
}

void checkWiFiReconnect() {
  if (WiFi.status() == WL_NO_MODULE) return;

  if (WiFi.status() == WL_CONNECTED && WiFi.localIP() != IPAddress(0, 0, 0, 0)) {
    if (!wifiWasConnected) {
      wifiWasConnected = true;
      server.begin();
      Serial.print("WIFI:RECONNECTED:");
      Serial.println(WiFi.localIP());
    }
    return;
  }

  if (wifiWasConnected) {
    wifiWasConnected = false;
    pushMcuBuffer(3, (int)lastDistanceCm);
    Serial.println("EVENT:WIFI_LOST_EDGE_FALLBACK");
  }

  if (millis() - lastWifiRetryMs >= WIFI_RETRY_INTERVAL_MS) {
    lastWifiRetryMs = millis();
    Serial.println("WIFI:RECONNECTING");
    WiFi.begin(ssid, pass);
  }
}

long readUltrasonicCm() {
  digitalWrite(trigPin, LOW);
  delayMicroseconds(2);
  digitalWrite(trigPin, HIGH);
  delayMicroseconds(10);
  digitalWrite(trigPin, LOW);
  long duration = pulseIn(echoPin, HIGH, 25000);
  if (duration == 0) return 999;
  return duration * 0.034 / 2;
}

void loop() {
  unsigned long currentMillis = millis();

  // 1. Supervisión y reconexión Wi-Fi resiliente
  checkWiFiReconnect();

  // 2. Fail-Safe automático tras 30s de Override
  if (currentMode != 0 && (currentMillis - overrideStartMillis >= OVERRIDE_TIMEOUT)) {
    currentMode = 0;
    seqState = 0;
    extendedThisCycle = false;
    previousMillis = currentMillis;
    updateLights(0);
    if (!wifiWasConnected) pushMcuBuffer(2, (int)lastDistanceCm);
    Serial.println("EVENT:FAILSAFE_AUTO_RETURN");
  }

  // 3. Lectura periódica del HC-SR04 y cálculo de CO2 basado en activaciones
  if (currentMillis - lastSensorReadMs >= SENSOR_SAMPLE_MS) {
    lastSensorReadMs = currentMillis;
    lastDistanceCm = readUltrasonicCm();

    if (!objectPresent && lastDistanceCm > 0 && lastDistanceCm < DETECT_ON_CM) {
      objectPresent = true;
      sensorTriggerCount++;
      co2SavedGrams = sensorTriggerCount * CO2_GRAMS_PER_TRIGGER;
      Serial.print("EVENT:SENSOR_TRIGGER,COUNT=");
      Serial.print(sensorTriggerCount);
      Serial.print(",CO2_G=");
      Serial.println(co2SavedGrams, 1);
    } else if (objectPresent && lastDistanceCm >= DETECT_OFF_CM) {
      objectPresent = false;
    }
  }

  // 4. Máquina de Estados Finitos (FSM) adaptativa
  if (currentMode == 0) {
    unsigned long currentInterval = intervals[seqState];

    if (seqState == 0) {
      if (!extendedThisCycle && lastDistanceCm > 0 && lastDistanceCm < DETECT_ON_CM) {
        extendedThisCycle = true;
        if (!wifiWasConnected) pushMcuBuffer(1, (int)lastDistanceCm);
        Serial.println("EVENT:GREEN_EXTENDED_CONGESTION");
      }
      if (extendedThisCycle) {
        currentInterval += 2000;
      }
    }

    if (currentMillis - previousMillis >= currentInterval) {
      previousMillis = currentMillis;
      seqState = (seqState + 1) % 3;
      if (seqState == 0) {
        extendedThisCycle = false;
      }
      updateLights(seqState);
    }
  }

  // 5. Comunicación Serial Bidireccional (Diagnóstico y control UART)
  if (Serial.available() > 0) {
    String cmd = Serial.readStringUntil('\n');
    cmd.trim();
    if (cmd == "RED") setOverride(1);
    else if (cmd == "GREEN") setOverride(2);
    else if (cmd == "AUTO") setOverride(0);
    else if (cmd == "STATUS") Serial.println(buildJsonStatus());
    else if (cmd == "DUMP_BUF") dumpMcuBufferSerial();
    else if (cmd == "CLEAR_BUF") {
      mcuBufCount = 0;
      mcuBufHead = 0;
      Serial.println("MCU_BUF:CLEARED");
    }
  }

  // 6. Servidor HTTP Local con validación estricta de Token y métodos HTTP
  WiFiClient client = server.available();
  if (client) {
    String req = "";
    unsigned long timeout = millis();
    while (client.connected() && millis() - timeout < 1000) {
      if (client.available()) {
        req += (char)client.read();
        if (req.endsWith("\r\n\r\n") || req.length() > 1024) break;
      }
    }

    int firstLineEnd = req.indexOf("\r\n");
    String requestLine = (firstLineEnd > 0) ? req.substring(0, firstLineEnd) : req;
    bool authorized = hasValidApiKeyHeader(req);

    if (!authorized) {
      sendHttpResponse(client, "401 Unauthorized", "{\"error\":\"Unauthorized\"}");
    } else if (requestLine.startsWith("POST /mode/red ")) {
      setOverride(1);
      lastDistanceCm = readUltrasonicCm();
      sendHttpResponse(client, "200 OK", buildJsonStatus());
    } else if (requestLine.startsWith("POST /mode/green ")) {
      setOverride(2);
      lastDistanceCm = readUltrasonicCm();
      sendHttpResponse(client, "200 OK", buildJsonStatus());
    } else if (requestLine.startsWith("POST /mode/sequence ")) {
      setOverride(0);
      lastDistanceCm = readUltrasonicCm();
      sendHttpResponse(client, "200 OK", buildJsonStatus());
    } else if (requestLine.startsWith("POST /buffer/clear ")) {
      mcuBufCount = 0;
      mcuBufHead = 0;
      sendHttpResponse(client, "200 OK", buildJsonStatus());
    } else if (requestLine.startsWith("GET /status ")) {
      lastDistanceCm = readUltrasonicCm();
      sendHttpResponse(client, "200 OK", buildJsonStatus());
    } else if (requestLine.startsWith("GET /mode/")) {
      sendHttpResponse(client, "405 Method Not Allowed", "{\"error\":\"Use POST for state-changing commands\"}");
    } else {
      sendHttpResponse(client, "404 Not Found", "{\"error\":\"Not Found\"}");
    }
    client.stop();
  }
}

void setOverride(int mode) {
  currentMode = mode;
  overrideStartMillis = millis();
  if (mode == 1) {
    digitalWrite(pinRed, LIGHT_ON);
    digitalWrite(pinYellow, LIGHT_OFF);
    digitalWrite(pinGreen, LIGHT_OFF);
    if (!wifiWasConnected) pushMcuBuffer(4, (int)lastDistanceCm);
    Serial.println("CMD:OVERRIDE_RED");
  } else if (mode == 2) {
    digitalWrite(pinRed, LIGHT_OFF);
    digitalWrite(pinYellow, LIGHT_OFF);
    digitalWrite(pinGreen, LIGHT_ON);
    if (!wifiWasConnected) pushMcuBuffer(5, (int)lastDistanceCm);
    Serial.println("CMD:OVERRIDE_GREEN");
  } else {
    seqState = 0;
    extendedThisCycle = false;
    previousMillis = millis();
    updateLights(0);
    Serial.println("CMD:AUTO_FSM");
  }
}

void updateLights(int state) {
  digitalWrite(pinRed, state == 2 ? LIGHT_ON : LIGHT_OFF);
  digitalWrite(pinYellow, state == 1 ? LIGHT_ON : LIGHT_OFF);
  digitalWrite(pinGreen, state == 0 ? LIGHT_ON : LIGHT_OFF);
}

String buildJsonStatus() {
  String light = (currentMode == 1) ? "RED" : (currentMode == 2) ? "GREEN" :
                 (seqState == 0 ? "GREEN" : (seqState == 1 ? "YELLOW" : "RED"));
  long rem = 0;
  if (currentMode != 0) {
    unsigned long elapsed = millis() - overrideStartMillis;
    rem = (elapsed < OVERRIDE_TIMEOUT) ? (OVERRIDE_TIMEOUT - elapsed) / 1000 : 0;
  }
  String core = "{\"mode\":" + String(currentMode) +
                ",\"light\":\"" + light + "\"" +
                ",\"dist_cm\":" + String(lastDistanceCm) +
                ",\"co2_g\":" + String(co2SavedGrams, 1) +
                ",\"remaining_s\":" + String(rem) +
                ",\"mcu_buf\":" + String(mcuBufCount);
  String crcHex = computeCrc16Hex(core);
  return core + ",\"chk\":\"" + crcHex + "\"}";
}

void sendHttpResponse(WiFiClient &client, const String &status, const String &body) {
  client.println("HTTP/1.1 " + status);
  client.println("Content-Type: application/json");
  client.println("Content-Length: " + String(body.length()));
  client.println("X-Content-Type-Options: nosniff");
  client.println("Connection: close");
  client.println();
  client.print(body);
}