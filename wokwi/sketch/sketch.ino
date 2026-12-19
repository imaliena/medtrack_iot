// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

#include <Adafruit_GFX.h>
#include <Adafruit_NeoPixel.h>
#include <Arduino.h>
#include <ArduinoJson.h>
#include <PubSubClient.h>
#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <Preferences.h> // memorie permanenta (NVS): Wi-Fi primit prin Bluetooth
#include "qrcode.h"      // generator QR inclus in ESP32 (esp_qrcode)

#define ENABLE_BLE 1
#if ENABLE_BLE
#include <NimBLEDevice.h>
#endif

#define WOKWI_SIM 0
// Necesita biblioteca „Rtc by Makuna”.
#define USE_RTC_DS1302 1
#define USE_POWER_SWITCH 0

#if USE_RTC_DS1302
#include <ThreeWire.h>
#include <RtcDS1302.h>
#endif

#include "secrets.h"

struct SoundStep {
  int freq;       // 0 = pauza
  uint16_t ms;    // durata pasului
  bool vib;       // vibratie in timpul pasului
};

// Programul unui sertar (= o alarma a zilei). Vine din aplicatie si se pastreaza in NVS,
// cutia suna singura la ora, chiar fara internet.
struct DrawerPlan {
  char name[21];  // ex. "Dimineata"
  uint8_t h, m;   // ora
  uint8_t days;   // bit0 = Luni ... bit6 = Duminica (0x7F = zilnic)
  uint8_t on;     // 1 = pornit
  char meds[61];  // medicamentele din sertar, ex. "Paracetamol, Vit D"
};
#include <Wire.h>
#include <time.h>

// SELECTOR ECRAN OLED:

#define USE_SH1106_OLED 1

#if USE_SH1106_OLED
#include <Adafruit_SH110X.h>
#define OLED_WHITE SH110X_WHITE
#define OLED_BLACK SH110X_BLACK
#else
#include <Adafruit_SSD1306.h>
#define OLED_WHITE SSD1306_WHITE
#define OLED_BLACK SSD1306_BLACK
#endif

// PROTOTIPURI FUNCTII (FORWARD DECLARATIONS C++)

void triggerAlarm(int compartment, String medName, String dosage,
                  unsigned long timeoutMs = 30000);
void confirmPillTaken(int compartment);
void handleAlarmTimeout();
void stopAlertOutputs();
void clearAllStrips();
void setCompartmentLed(int compartment, bool state);
void showStatusColorOnAllStrips(uint8_t r, uint8_t g, uint8_t b);
void setVibration(bool state);
void playBeep(int freq, int durationMs);
void updateInternalClock();
String formatTwoDigits(int number);
void drawStandbyScreen();
void drawAlarmScreen();
void drawResultScreen(bool taken);
void drawSettingsScreen();
void handleSettingsNavigation();
void setupWiFi();
void reconnectMQTT();
void mqttCallback(char *topic, byte *payload, unsigned int length);
void initDeviceIdentity();
void startPairingMode();
void drawPairingScreen();
void connectWiFi(const String &ssid, const String &pass, unsigned long timeoutMs, bool fromBle = false);
void updateWiFi();
void startNtpSync();
void updateNtp();
void updateSound();
void updateBootAnimation();
void updateStatusLed();
void bleSetStatus(const char *st);
void setupBLE();
void rtcSave();
#if USE_RTC_DS1302
void rtcInit();
void rtcLoad();
#endif
void loadSchedule();
void saveSchedule();
void applyScheduleJson(const String &json);
void publishBoxSchedule();
void publishTaken(int slot);
void flushPending();
int isoDow();
bool ringsToday(int i);
uint32_t utcEpochNow();
void checkScheduledAlarms();
void handleDrawers();
void updateScreenBrightness();
void drawStatusIcons();
bool hasDoseToday(int i);
void printCentered(int y, const String &t, int size);

// CONFIGURARE AFISAJ OLED (128x64 I2C)

#define SCREEN_WIDTH 128
#define SCREEN_HEIGHT 64
#define OLED_RESET -1

#if USE_SH1106_OLED
Adafruit_SH1106G display(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, OLED_RESET);
#else
Adafruit_SSD1306 display(SCREEN_WIDTH, SCREEN_HEIGHT, &Wire, OLED_RESET);
#endif

// CONFIGURARE PINI HARDWARE 
// LED-uri WS2812B: 3 module (cate unul pe sertar) legate IN LANT

#define PIN_LEDS 18
#define NUM_LEDS 3
const uint8_t LED_OF_DRAWER[3] = {0, 1, 2};
Adafruit_NeoPixel leds(NUM_LEDS, PIN_LEDS, NEO_GRB + NEO_KHZ800);

// Modul motor vibratii (IN)
#define PIN_VIBRATION 27

// Buzzer: GPIO 25 -> 1 kΩ -> baza BC547 (colectorul trage minusul buzzerului)
#define PIN_BUZZER 25
// 1 = buzzer ACTIV (2 picioare, unul mai lung, suna singur la curent): la volum 100% primeste
//     curent continuu = cel mai tare. 0 = buzzer PASIV (are nevoie de ton; maxim la 50%).
#define BUZZER_ACTIVE 0

// 3x reed N/O, Sertar inchis = magnet langa reed = LOW.
#define PIN_REED_C1 4  // Sertar 1 (sus)
#define PIN_REED_C2 16 // Sertar 2 (mijloc)
#define PIN_REED_C3 17 // Sertar 3 (jos)
const uint8_t REED_PIN[3] = {PIN_REED_C1, PIN_REED_C2, PIN_REED_C3};

// 4x butoane 6x6 (la GND, cu INPUT_PULLUP)
#define PIN_BTN_STOP 14  // OK / STOP ALARMA
#define PIN_BTN_SET 32   // SET (meniu)
#define PIN_BTN_PLUS 33  // PLUS (+)
#define PIN_BTN_MINUS 26 // MINUS (-)

// Ceas DS1302 
#define PIN_RTC_CLK 19
#define PIN_RTC_DAT 23
#define PIN_RTC_RST 13

// Ecran OLED (I2C)
#define PIN_OLED_SDA 21
#define PIN_OLED_SCL 22
#if USE_RTC_DS1302
ThreeWire rtcWire(PIN_RTC_DAT, PIN_RTC_CLK, PIN_RTC_RST);
RtcDS1302<ThreeWire> rtc(rtcWire);
bool rtcOk = false;
#endif

// Comutator ON/OFF + LED martor (doar daca USE_POWER_SWITCH = 1)
// Nu exista momentan, dar voi face la urmatoarea versiune ... sper :D
#define PIN_POWER_SW 15
#define PIN_PWR_LED 2

// CONFIGURARE WI-FI & MQTT BROKER
// Broker MQTT privat EMQX Serverless (conexiune criptata TLS + utilizator/parola)
// M-am conectat poe server de Asia , deoarece pe EU nu era disponibil.
const char *MQTT_BROKER = "fa2012dd.ala.asia-southeast1.emqxsl.com";
const int MQTT_PORT = 8883;

// Fiecare cutie are un ID unic (din adresa MAC), ex: PB-A1B2C3.
// Topicurile sunt separate pe cutie: upt/iot/pillbox/<ID>/...
char DEVICE_ID[12];
char TOPIC_STATUS[64];
char TOPIC_EVENTS[64];
char TOPIC_CMD_ALARM[64];
char TOPIC_CMD_STOP[64];
char TOPIC_CMD_TIME[64];
char TOPIC_CMD_PAIR_START[64];  // aplicatia cere afisarea codului de asociere
char TOPIC_CMD_PAIR_VERIFY[64]; // aplicatia trimite codul tastat de utilizator
char TOPIC_PAIR_RESULT[64];     // cutia raspunde daca e corect
char TOPIC_SCHEDULE[64];        // aplicatia -> cutie: programul sertarelor (retained)
char TOPIC_SCHEDULE_BOX[64];    // cutie -> aplicatie: program schimbat din meniul cutiei (retained)
char TOPIC_TAKEN_BASE[64];      // cutie -> aplicatie: .../taken/<sertar> {"date","time"} (retained)
char TOPIC_CMD_TAKEN[64];       // aplicatie -> cutie: .../cmd/taken/<sertar> {"date"} = confirmat pe telefon (retained)
// Topicuri comune pentru gasirea cutiilor din retea (modul Wi-Fi)
const char *TOPIC_DISCOVER_REQ = "upt/iot/pillbox/discover/req";
const char *TOPIC_DISCOVER_RESP = "upt/iot/pillbox/discover/resp";

// Wi-Fi folosit: intai cel primit prin Bluetooth (salvat in NVS), altfel cel din secrets.h
Preferences prefs;
String wifiSsid = "";
String wifiPass = "";

// Asociere: cod din 4 cifre afisat pe ecran (+ cod QR) timp de 2 minute
char pairCode[5] = "0000";
unsigned long pairingUntil = 0;
unsigned long stopPressedSince = 0;
bool pendingWifiConnect = false;

WiFiClientSecure espClient; // TLS

// Certificatul radacina al brokerului EMQX (DigiCert Global Root G2, valabil pana in 2038).
// Cutia verifica asa ca vorbeste cu brokerul real, nu cu cineva care se da drept el.
// Daca vreodata EMQX schimba autoritatea de certificare, pun 0 temporar si actualizez.
#define MQTT_VERIFY_CERT 1
static const char MQTT_ROOT_CA[] PROGMEM = R"PEM(
-----BEGIN CERTIFICATE-----
MIIDjjCCAnagAwIBAgIQAzrx5qcRqaC7KGSxHQn65TANBgkqhkiG9w0BAQsFADBh
MQswCQYDVQQGEwJVUzEVMBMGA1UEChMMRGlnaUNlcnQgSW5jMRkwFwYDVQQLExB3
d3cuZGlnaWNlcnQuY29tMSAwHgYDVQQDExdEaWdpQ2VydCBHbG9iYWwgUm9vdCBH
MjAeFw0xMzA4MDExMjAwMDBaFw0zODAxMTUxMjAwMDBaMGExCzAJBgNVBAYTAlVT
MRUwEwYDVQQKEwxEaWdpQ2VydCBJbmMxGTAXBgNVBAsTEHd3dy5kaWdpY2VydC5j
b20xIDAeBgNVBAMTF0RpZ2lDZXJ0IEdsb2JhbCBSb290IEcyMIIBIjANBgkqhkiG
9w0BAQEFAAOCAQ8AMIIBCgKCAQEAuzfNNNx7a8myaJCtSnX/RrohCgiN9RlUyfuI
2/Ou8jqJkTx65qsGGmvPrC3oXgkkRLpimn7Wo6h+4FR1IAWsULecYxpsMNzaHxmx
1x7e/dfgy5SDN67sH0NO3Xss0r0upS/kqbitOtSZpLYl6ZtrAGCSYP9PIUkY92eQ
q2EGnI/yuum06ZIya7XzV+hdG82MHauVBJVJ8zUtluNJbd134/tJS7SsVQepj5Wz
tCO7TG1F8PapspUwtP1MVYwnSlcUfIKdzXOS0xZKBgyMUNGPHgm+F6HmIcr9g+UQ
vIOlCsRnKPZzFBQ9RnbDhxSJITRNrw9FDKZJobq7nMWxM4MphQIDAQABo0IwQDAP
BgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBhjAdBgNVHQ4EFgQUTiJUIBiV
5uNu5g/6+rkS7QYXjzkwDQYJKoZIhvcNAQELBQADggEBAGBnKJRvDkhj6zHd6mcY
1Yl9PMWLSn/pvtsrF9+wX3N3KjITOYFnQoQj8kVnNeyIv/iPsGEMNKSuIEyExtv4
NeF22d+mQrvHRAiGfzZ0JFrabA0UWTW98kndth/Jsw1HKj2ZL7tcu7XUIOGZX1NG
Fdtom/DzMNU+MeKNhJ7jitralj41E6Vf8PlwUHBHQRFXGU7Aj64GxJUTFy8bJZ91
8rGOmaFvE7FBcf6IKshPECBV1/MUReXgRPTqh5Uykw7+U0b6LJ3/iyK5S9kJRaTe
pLiaWN0bfVKfjllDiIGknibVb63dDcY3fe0Dkhvld1927jyNxF1WW6LZZm6zNTfl
MrY=
-----END CERTIFICATE-----
)PEM";
PubSubClient mqttClient(espClient);

// CEAS INTERN & ORAR ALARME (FUNCTIONEAZA SI OFFLINE)
// Initializam la 07:59:50 pentru ca utilizatorul sa vada
// alarma de la 08:00 declansandu-se automat dupa 10 secunde de test!
int currentHour = 7;
int currentMinute = 59;
int currentSecond = 50;
int currentDay = 23;
int currentMonth = 11;
int currentYear = 2026;
bool timeSynced = false;

unsigned long lastClockTick = 0;

// Programul celor 3 sertare (implicit pana vine cel din aplicatie)
DrawerPlan plan[3] = {
    {"Dimineata", 8, 0, 0x7F, 1, ""},
    {"Pranz", 13, 0, 0x7F, 1, ""},
    {"Seara", 20, 0, 0x7F, 1, ""},
};
uint32_t planVersion = 0;   // „v” din ultimul program aplicat (secunde UTC)
bool planFromApp = false;   // a primit vreodata program din aplicatie (stie ce e in sertare)
bool pendingBoxSchedule = false;
// cat suna cutia singura pana marcheaza doza NELUATA
const unsigned long RING_MS = 5UL * 60UL * 1000UL;

// Ziua in care a sunat ultima data fiecare alarma (ca sa sune o singura data pe zi,
// chiar daca ora se schimba din meniu / aplicatie / NTP)
long lastAlarmDay[3] = {-1, -1, -1};
// ziua in care s-a confirmat fiecare sertar (nu mai suna a doua oara in aceeasi zi)
long takenDay[3] = {-1, -1, -1};
// alarma de test („Suna acum” din aplicatie) NU conteaza ca doza luata / omisa
bool pendingTest = false, activeTest = false;
// confirmari facute cat cutia era fara internet: le trimitem la reconectare
bool takenPending[3] = {false, false, false};
char takenDate[3][11];
char takenTime[3][6];
char takenAt[3][6]; // ora alarmei confirmate (ora sertarului)
long dayKey() { return (long)currentYear * 400L + currentMonth * 32L + currentDay; }
// „luat” si „a sunat” tin de ORA alarmei: daca sertarul primeste alta ora azi, suna din nou
int takenMin[3] = {-1, -1, -1};
int planMin(int i) { return plan[i].h * 60 + plan[i].m; }
long alarmKey(int i) { return dayKey() * 1440L + planMin(i); }
bool takenNow(int i) { return takenDay[i] == dayKey() && takenMin[i] == planMin(i); }

// ICONITE ECRAN (desenate cu drawBitmap)
const uint8_t ICON_WIFI[] PROGMEM = {0x3F, 0x80, 0x40, 0x40, 0x9F, 0x20, 0x20, 0x80, 0x0E, 0x00, 0x11, 0x00, 0x04, 0x00, 0x00, 0x00}; // 11x8
const uint8_t ICON_NOWIFI[] PROGMEM = {0x3F, 0xA0, 0x40, 0x40, 0x9F, 0xA0, 0x21, 0x80, 0x0E, 0x00, 0x31, 0x00, 0x44, 0x00, 0x80, 0x00}; // 11x8
const uint8_t ICON_CLOUD[] PROGMEM = {0x0E, 0x00, 0x11, 0x00, 0x70, 0xC0, 0x80, 0x20, 0x80, 0x20, 0x7F, 0xC0, 0x00, 0x00, 0x00, 0x00}; // 11x8
const uint8_t ICON_NOCLOUD[] PROGMEM = {0x0E, 0x20, 0x11, 0x40, 0x70, 0x80, 0x81, 0x20, 0x82, 0x20, 0x7F, 0xC0, 0x10, 0x00, 0x20, 0x00}; // 11x8
const uint8_t ICON_PILL[] PROGMEM = {0x7F, 0x00, 0xF8, 0x80, 0xF8, 0x80, 0x7F, 0x00}; // 9x4
const uint8_t ICON_CHECK[] PROGMEM = {0x02, 0x04, 0x88, 0x50, 0x20}; // 7x5

// Noaptea (22:00 – 06:00): ecran minimal cu ora mare si luminozitate redusa
bool isNight() { return currentHour >= 22 || currentHour < 6; }
bool screenDimmed = false;

// Butoanele cutiei blocate din aplicatie (Cont -> Pacienti -> permisiuni): merge doar OK.
// Deblocare temporara pe loc (10 min): tine apasat SET + MINUS 5 secunde.
bool buttonsLocked = false;
unsigned long unlockUntil = 0;
bool menuAllowed() { return !buttonsLocked || (unlockUntil && millis() < unlockUntil); }

// Setarile cutiei, alese din aplicatie (tab-ul Cutie -> Setari cutie), trimise in programul JSON ("cfg")
uint8_t cfgNight = 10;   // luminozitatea ecranului noaptea, in % (100 = ca ziua)
uint8_t cfgVolume = 100; // volumul soneriei, in %
unsigned long previewUntil = 0; // dupa o schimbare din aplicatie: arata cateva secunde lumina de noapte
bool cfgSound = true;   // false = la alarma doar luminitele (fara sonerie)
bool cfgVib = true;     // vibratia la alarma
bool cfgLed = true;     // beculetul albastru de pe ESP (starea conexiunii)

// Textele din aplicație vin în UTF-8 („Prânz”, „Seară”); fontul ecranului știe doar ASCII.
void asciiFold(const char *in, char *out, size_t size) {
  size_t o = 0;
  const uint8_t *p = (const uint8_t *)in;
  while (*p && o + 1 < size) {
    uint8_t c = p[0];
    if (c < 0x80) { out[o++] = (char)c; p++; continue; }
    char r = 0;
    uint16_t cp = 0;
    int len = (c & 0xE0) == 0xC0 ? 2 : (c & 0xF0) == 0xE0 ? 3 : (c & 0xF8) == 0xF0 ? 4 : 1;
    if (len == 2 && p[1]) cp = ((c & 0x1F) << 6) | (p[1] & 0x3F);
    switch (cp) {
      case 0x103: case 0xE2: case 0xE1: case 0xE0: case 0xE4: r = 'a'; break; // ă â á à ä
      case 0x102: case 0xC2: case 0xC1: case 0xC0: case 0xC4: r = 'A'; break;
      case 0xEE: case 0xED: r = 'i'; break;                                   // î í
      case 0xCE: case 0xCD: r = 'I'; break;
      case 0x219: case 0x15F: r = 's'; break;                                 // ș ş
      case 0x218: case 0x15E: r = 'S'; break;
      case 0x21B: case 0x163: r = 't'; break;                                 // ț ţ
      case 0x21A: case 0x162: r = 'T'; break;
      case 0xE9: case 0xE8: case 0xEB: r = 'e'; break;
      case 0xC9: case 0xC8: r = 'E'; break;
      case 0xF3: case 0xF6: r = 'o'; break;
      case 0xD3: case 0xD6: r = 'O'; break;
      case 0xFA: case 0xFC: r = 'u'; break;
      case 0xDA: case 0xDC: r = 'U'; break;
    }
    if (r) out[o++] = r;
    for (int i = 0; i < len && *p; i++) p++;
  }
  out[o] = 0;
}

// Sonerie cu volum reglabil: PWM pe pinul buzzer-ului, cu factor de umplere mai mic = mai incet
bool buzzerAttached = false;
void buzzerOff();
void buzzerTone(int freq) {
  if (!cfgSound || freq <= 0) { buzzerOff(); return; }
  // factor de umplere din 1023 (512 = 50% = cel mai tare)
  uint32_t v = constrain(cfgVolume, 1, 100);
#if BUZZER_ACTIVE
  // Buzzerul activ isi face singur tonul: daca il pornim/oprim la frecventa notei (2 kHz) suna
  // ragusit. Il alimentam la 20 kHz (nu se aude), iar factorul de umplere da doar volumul;
  // la 100% primeste curent continuu (1024 = mereu pornit) 
  freq = 20000;
  uint16_t duty = v >= 100 ? 1024 : max<uint32_t>(2, v * v * 1024 / 10000);
#else
  uint16_t duty = max<uint32_t>(2, v * v * 512 / 10000);  // pasiv: 50% e maximul util
#endif
#if defined(ESP_ARDUINO_VERSION_MAJOR) && ESP_ARDUINO_VERSION_MAJOR >= 3
  if (!buzzerAttached) buzzerAttached = ledcAttach(PIN_BUZZER, freq, 10);
  else ledcChangeFrequency(PIN_BUZZER, freq, 10);
  if (buzzerAttached) ledcWrite(PIN_BUZZER, duty);
#else
  ledcSetup(0, freq, 10);
  if (!buzzerAttached) { ledcAttachPin(PIN_BUZZER, 0); buzzerAttached = true; }
  ledcWrite(0, duty);
#endif
}
void buzzerOff() {
  if (!buzzerAttached) { digitalWrite(PIN_BUZZER, LOW); return; }
#if defined(ESP_ARDUINO_VERSION_MAJOR) && ESP_ARDUINO_VERSION_MAJOR >= 3
  ledcWrite(PIN_BUZZER, 0);
#else
  ledcWrite(0, 0);
#endif
}

// STARI SISTEM & MENIU SETARI
enum SystemState {
  STATE_IDLE,         // Ecran ceas mare standby
  STATE_ALARM_ACTIVE, // Alarma activa: DESCHIDE SERTAR X
  STATE_CONFIRMED,    // Doza luata cu succes
  STATE_MISSED,       // Doza omisa
  STATE_SETTINGS,     // Meniu configurare ceas & alarme
  STATE_PAIRING       // Asociere cu aplicatia: cod QR + cod din 4 cifre
};

SystemState currentState = STATE_IDLE;

// Meniu: 0 = ora ceas, 1 = minut ceas, apoi pentru fiecare sertar: ora, minut
// (2,3 = sertar 1; 4,5 = sertar 2; 6,7 = sertar 3)
const int SETTINGS_COUNT = 8;
int currentSetting = 0;
bool planEdited = false;

// Date despre alarma activa
int activeCompartment = 0; // 1, 2 sau 3
String activeMedName = "";
String activeDosage = "";
unsigned long alarmStartTime = 0;
unsigned long alarmDurationLimit = 30000; // 30 secunde limita

// Timere non-blocante
unsigned long lastBlinkTime = 0;
bool alertPulseState = false;
unsigned long stateChangeTime = 0;

// Debounce butoane si senzori Reed
unsigned long lastDebounceStop = 0;
unsigned long lastDebounceSet = 0;
unsigned long lastDebouncePlus = 0;
unsigned long lastDebounceMinus = 0;
unsigned long lastDebounceC1 = 0;
unsigned long lastDebounceC2 = 0;
unsigned long lastDebounceC3 = 0;
const unsigned long DEBOUNCE_DELAY = 180;

// CONTROL HARDWARE (3 BUCATI WS2812B SEPARATE, VIBRATIE, BUZZER)
void clearAllStrips() {
  leds.clear();
  leds.show();
}

// Culoarea fiecarui sertar: 1 = verde (dimineata), 2 = galben (pranz), 3 = albastru (seara)
uint32_t drawerColor(int compartment) {
  if (compartment == 1) return leds.Color(0, 255, 40);
  if (compartment == 2) return leds.Color(255, 180, 0);
  return leds.Color(0, 140, 255);
}

// Aprinde doar LED-ul sertarului cerut (1, 2 sau 3); restul stinse
void setCompartmentLed(int compartment, bool state) {
  leds.clear();
  if (state && compartment >= 1 && compartment <= 3)
    leds.setPixelColor(LED_OF_DRAWER[compartment - 1], drawerColor(compartment));
  leds.show();
}

void showStatusColorOnAllStrips(uint8_t r, uint8_t g, uint8_t b) {
  for (int i = 0; i < NUM_LEDS; i++)
    leds.setPixelColor(i, leds.Color(r, g, b));
  leds.show();
}

void setVibration(bool state) {
  digitalWrite(PIN_VIBRATION, (state && cfgVib) ? HIGH : LOW);
}

// ---- Sunete + vibratii: o secventa de pasi redata din loop() ----
SoundStep soundSeq[6];
uint8_t soundLen = 0, soundIdx = 0;
unsigned long soundStepStart = 0;
bool soundPlaying = false;
bool soundUsedVib = false;

void startSoundStep() {
  const SoundStep &st = soundSeq[soundIdx];
  buzzerTone(st.freq);
  if (st.vib || soundUsedVib) setVibration(st.vib);
  soundStepStart = millis();
}

void playSequence(const SoundStep *steps, uint8_t n) {
  soundLen = n > 6 ? 6 : n;
  soundUsedVib = false;
  for (uint8_t i = 0; i < soundLen; i++) { soundSeq[i] = steps[i]; soundUsedVib |= steps[i].vib; }
  soundIdx = 0;
  soundPlaying = soundLen > 0;
  if (soundPlaying) startSoundStep();
}

void updateSound() {
  if (!soundPlaying || millis() - soundStepStart < soundSeq[soundIdx].ms) return;
  if (++soundIdx < soundLen) { startSoundStep(); return; }
  soundPlaying = false;
  buzzerOff();
  if (soundUsedVib) setVibration(false);
}

void playBeep(int freq, int durationMs) {
  SoundStep st = {freq, (uint16_t)durationMs, false};
  playSequence(&st, 1);
}

void stopAlertOutputs() {
  soundPlaying = false;
  buzzerOff();
  setVibration(false);
  clearAllStrips();
}

// ACTUALIZARE CEAS INTERN (OFFLINE / STANDALONE)
int daysInMonth(int m, int y) {
  static const uint8_t d[] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
  if (m == 2 && ((y % 4 == 0 && y % 100 != 0) || y % 400 == 0)) return 29;
  return d[(m - 1) % 12];
}

// ziua saptamanii 1 = Luni ... 7 = Duminica (algoritmul lui Sakamoto)
int isoDow() {
  static const int t[] = {0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4};
  int y = currentYear - (currentMonth < 3);
  int d = (y + y / 4 - y / 100 + y / 400 + t[currentMonth - 1] + currentDay) % 7; // 0 = Duminica
  return d == 0 ? 7 : d;
}

bool ringsToday(int i) {
  return plan[i].on && (plan[i].days & (1 << (isoDow() - 1)));
}

void checkScheduledAlarms() {
  if (currentState != STATE_IDLE) return;
  long today = dayKey();
  for (int i = 0; i < 3; i++) {
    // porneste oricand in minutul respectiv (nu doar la secunda 0), o singura data pe zi
    if (currentHour != plan[i].h || currentMinute != plan[i].m || lastAlarmDay[i] == alarmKey(i)) continue;
    lastAlarmDay[i] = alarmKey(i);
    if (!ringsToday(i) || takenNow(i)) continue;
    // dupa ce aplicatia a trimis programul, suna doar sertarele in care sunt medicamente
    if (planFromApp && plan[i].meds[0] == 0) continue;
    triggerAlarm(i + 1, plan[i].meds[0] ? String(plan[i].meds) : String("Medicamentele"), String(plan[i].name), RING_MS);
    return;
  }
}

void updateInternalClock() {
  while (millis() - lastClockTick >= 1000) {
    lastClockTick += 1000;
    if (++currentSecond >= 60) {
      currentSecond = 0;
      if (++currentMinute >= 60) {
        currentMinute = 0;
        if (++currentHour >= 24) {
          currentHour = 0;
          if (++currentDay > daysInMonth(currentMonth, currentYear)) {
            currentDay = 1;
            if (++currentMonth > 12) { currentMonth = 1; currentYear++; }
          }
        }
#if USE_RTC_DS1302
        rtcLoad(); // o data pe ora corectam ceasul intern dupa DS1302
#endif
      }
    }
  }
  checkScheduledAlarms();
}

// CEAS DS1302 + ORE ALARME SALVATE (memorie permanenta)
#if USE_RTC_DS1302
void rtcInit() {
  rtc.Begin();
  if (rtc.GetIsWriteProtected()) rtc.SetIsWriteProtected(false);
  if (!rtc.GetIsRunning()) rtc.SetIsRunning(true);
  RtcDateTime now = rtc.GetDateTime();
  rtcOk = now.IsValid() && now.Year() >= 2024 && now.Year() < 2100;
  Serial.println(rtcOk ? F("[RTC] DS1302 gasit, ora citita.") : F("[RTC] DS1302 fara ora valida (o setez la prima sincronizare)."));
  if (rtcOk) rtcLoad();
}
void rtcLoad() {
  RtcDateTime now = rtc.GetDateTime();
  if (!now.IsValid() || now.Year() < 2024 || now.Year() >= 2100) return;
  currentYear = now.Year(); currentMonth = now.Month(); currentDay = now.Day();
  currentHour = now.Hour(); currentMinute = now.Minute(); currentSecond = now.Second();
  lastClockTick = millis();
}
#endif
// scrie ora curenta in DS1302 (dupa NTP, aplicatie sau meniu)
void rtcSave() {
#if USE_RTC_DS1302
  rtc.SetDateTime(RtcDateTime(currentYear, currentMonth, currentDay, currentHour, currentMinute, currentSecond));
  rtcOk = true;
  Serial.println(F("[RTC] Ora salvata in DS1302."));
#endif
}

void loadSchedule() {
  prefs.begin("pillbox", true);
  if (prefs.getBytesLength("plan") == sizeof(plan)) {
    prefs.getBytes("plan", plan, sizeof(plan));
  } else {
    // cutie actualizata de la versiunea veche: pastram orele salvate atunci
    plan[0].h = prefs.getInt("a1h", plan[0].h);
    plan[1].h = prefs.getInt("a2h", plan[1].h);
    plan[2].h = prefs.getInt("a3h", plan[2].h);
  }
  planVersion = prefs.getUInt("planv", 0);
  planFromApp = prefs.getBool("planapp", false);
  buttonsLocked = prefs.getBool("lock", false);
  cfgNight = prefs.getUChar("cNightP", 10);
  cfgVolume = prefs.getUChar("cVolP", 100);
  cfgSound = prefs.getBool("cSound", true);
  cfgVib = prefs.getBool("cVib", true);
  cfgLed = prefs.getBool("cLed", true);
  prefs.end();
}

void saveSchedule() {
  prefs.begin("pillbox", false);
  prefs.putBytes("plan", plan, sizeof(plan));
  prefs.putUInt("planv", planVersion);
  prefs.putBool("planapp", planFromApp);
  prefs.putBool("lock", buttonsLocked);
  prefs.putUChar("cNightP", cfgNight);
  prefs.putUChar("cVolP", cfgVolume);
  prefs.putBool("cSound", cfgSound);
  prefs.putBool("cVib", cfgVib);
  prefs.putBool("cLed", cfgLed);
  prefs.end();
}

// secunde UTC acum: din NTP daca il avem, altfel din ceasul intern (ora Romaniei -> UTC)
uint32_t utcEpochNow() {
  time_t t = time(nullptr);
  if (t > 1700000000) return (uint32_t)t;
  // zile de la 1970 (algoritmul lui Howard Hinnant)
  int y = currentYear - (currentMonth <= 2);
  int era = y / 400;
  int yoe = y - era * 400;
  int mp = (currentMonth + 9) % 12;
  int doy = (153 * mp + 2) / 5 + currentDay - 1;
  int doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
  long days = (long)era * 146097L + doe - 719468L;
  // ora de vara (EEST, +3) intre aprilie si septembrie, plus aproximativ in martie/octombrie
  int offset = (currentMonth >= 4 && currentMonth <= 9) ? 3 : 2;
  if (currentMonth == 3 && currentDay >= 25) offset = 3;
  if (currentMonth == 10 && currentDay < 25) offset = 3;
  return (uint32_t)(days * 86400L + (long)currentHour * 3600L + currentMinute * 60L + currentSecond - offset * 3600L);
}

// Program primit din aplicatie: {"v":..,"src":"app","d":[{"s":1,"n":"Dimineata","t":"08:00","days":[1,2],"on":1,"m":"Paracetamol"}]}
void applyScheduleJson(const String &json) {
  DynamicJsonDocument doc(1536);
  if (deserializeJson(doc, json)) { Serial.println(F("[PROGRAM] JSON invalid")); return; }
  uint32_t v = doc["v"] | 0;
  const char *src = doc["src"] | "app";
  if (String(src) != "app") return;
  // setarile cutiei se aplica mereu, chiar daca programul din meniu e mai nou
  JsonObject cfg = doc["cfg"];
  if (!cfg.isNull()) {
    uint8_t oldNight = cfgNight, oldVol = cfgVolume;
    bool oldSound = cfgSound;
    cfgNight = constrain((int)(cfg["night"] | cfgNight), 1, 100);
    cfgVolume = constrain((int)(cfg["vol"] | cfgVolume), 1, 100);
    cfgSound = (cfg["sound"] | (cfgSound ? 1 : 0)) != 0;
    cfgVib = (cfg["vib"] | (cfgVib ? 1 : 0)) != 0;
    cfgLed = (cfg["led"] | (cfgLed ? 1 : 0)) != 0;
    buttonsLocked = (doc["lock"] | 0) != 0;
    saveSchedule();
    // previzualizare: lumina noua de noapte 4 s pe ecran, un bip la volumul nou
    if (cfgNight != oldNight) previewUntil = millis() + 4000;
    if ((cfgVolume != oldVol || (cfgSound && !oldSound)) && currentState == STATE_IDLE) playBeep(2000, 250);
    updateScreenBrightness();
    Serial.printf("[SETARI] noapte %d, volum %d, sunet %d, vibratie %d, led %d\n", cfgNight, cfgVolume, cfgSound, cfgVib, cfgLed);
  }
  if (v <= planVersion) { Serial.println(F("[PROGRAM] Deja am un program mai nou (din meniu).")); return; }
  for (JsonObject d : doc["d"].as<JsonArray>()) {
    int s = d["s"] | 0;
    if (s < 1 || s > 3) continue;
    DrawerPlan &pl = plan[s - 1];
    asciiFold(d["n"] | pl.name, pl.name, sizeof(pl.name)); // „Pranz” -> „Pranz”
    const char *t = d["t"] | "";
    int hh, mm;
    if (sscanf(t, "%d:%d", &hh, &mm) == 2 && hh >= 0 && hh < 24 && mm >= 0 && mm < 60) { pl.h = hh; pl.m = mm; }
    uint8_t mask = 0;
    for (int day : d["days"].as<JsonArray>())
      if (day >= 1 && day <= 7) mask |= 1 << (day - 1);
    pl.days = mask ? mask : 0x7F; // gol = zilnic
    pl.on = (d["on"] | 1) ? 1 : 0;
    asciiFold(d["m"] | "", pl.meds, sizeof(pl.meds));
  }
  planVersion = v;
  planFromApp = true;
  buttonsLocked = (doc["lock"] | 0) != 0; // apartinatorul a blocat meniul cutiei
  saveSchedule();
  // Aplicatia retrimite programul la fiecare deschidere / reimprospatare. Inainte, asta bloca
  // alarma daca mesajul sosea chiar in minutul ei -> nu mai blocam nimic: daca e ora, suna.
  // (o alarma deja pornita azi sau o doza confirmata nu se repeta: lastAlarmDay / takenDay)
  Serial.printf("[PROGRAM] Primit din aplicatie: %02d:%02d %02d:%02d %02d:%02d\n",
                plan[0].h, plan[0].m, plan[1].h, plan[1].m, plan[2].h, plan[2].m);
  playBeep(1600, 60);
}

// Programul schimbat din meniul cutiei -> aplicatia (care il salveaza pe server)
void publishBoxSchedule() {
  planVersion = utcEpochNow();
  saveSchedule();
  if (!mqttClient.connected()) { pendingBoxSchedule = true; return; }
  DynamicJsonDocument doc(1536);
  doc["v"] = planVersion;
  doc["src"] = "box";
  JsonArray arr = doc.createNestedArray("d");
  for (int i = 0; i < 3; i++) {
    JsonObject d = arr.createNestedObject();
    d["s"] = i + 1;
    d["n"] = plan[i].name;
    d["t"] = formatTwoDigits(plan[i].h) + ":" + formatTwoDigits(plan[i].m);
    JsonArray days = d.createNestedArray("days");
    if (plan[i].days != 0x7F)
      for (int k = 0; k < 7; k++) if (plan[i].days & (1 << k)) days.add(k + 1);
    d["on"] = plan[i].on;
    d["m"] = plan[i].meds;
  }
  String out;
  serializeJson(doc, out);
  pendingBoxSchedule = !mqttClient.publish(TOPIC_SCHEDULE_BOX, out.c_str(), true);
  Serial.println(F("[PROGRAM] Trimis aplicatiei (schimbat din meniu)."));
}

// Confirmare de pe cutie, pastrata pe broker pana o preia aplicatia (chiar daca telefonul e offline)
void publishTaken(int slot) {
  int i = slot - 1;
  snprintf(takenDate[i], sizeof(takenDate[i]), "%04d-%02d-%02d", currentYear, currentMonth, currentDay);
  snprintf(takenTime[i], sizeof(takenTime[i]), "%02d:%02d", currentHour, currentMinute);
  snprintf(takenAt[i], sizeof(takenAt[i]), "%02d:%02d", plan[i].h, plan[i].m);
  takenPending[i] = true;
  flushPending();
}

void flushPending() {
  if (!mqttClient.connected()) return;
  for (int i = 0; i < 3; i++) {
    if (!takenPending[i]) continue;
    char topic[72], body[96];
    snprintf(topic, sizeof(topic), "%s%d", TOPIC_TAKEN_BASE, i + 1);
    snprintf(body, sizeof(body), "{\"date\":\"%s\",\"time\":\"%s\",\"at\":\"%s\"}", takenDate[i], takenTime[i], takenAt[i]);
    if (mqttClient.publish(topic, body, true)) takenPending[i] = false;
  }
  if (pendingBoxSchedule) publishBoxSchedule();
}

// ECRANE OLED 1.3" (128x64)
String formatTwoDigits(int number) {
  if (number < 10)
    return "0" + String(number);
  return String(number);
}

// text centrat pe orizontala (fontul are 6 px pe caracter la marimea 1)
void printCentered(int y, const String &t, int size) {
  display.setTextSize(size);
  display.setCursor(max(0, (128 - (int)t.length() * 6 * size) / 2), y);
  display.print(t);
}

// iconitele de stare, sus in dreapta: nor = legat la aplicatie, Wi-Fi
void drawStatusIcons() {
  display.drawBitmap(103, 0, mqttClient.connected() ? ICON_CLOUD : ICON_NOCLOUD, 11, 8, OLED_WHITE);
  display.drawBitmap(116, 0, WiFi.status() == WL_CONNECTED ? ICON_WIFI : ICON_NOWIFI, 11, 8, OLED_WHITE);
}

// sertarul are o doza azi? (pornit, zi buna, cu medicamente)
bool hasDoseToday(int i) {
  return ringsToday(i) && !(planFromApp && plan[i].meds[0] == 0);
}

void drawStandbyScreen() {
  display.clearDisplay();
  display.setTextColor(OLED_WHITE);
  String hhmm = formatTwoDigits(currentHour) + ":" + formatTwoDigits(currentMinute);
  long today = dayKey();

  if (isNight()) {
    // ---- D: noaptea, doar ora mare + iconite + urmatoarea doza ----
    drawStatusIcons();
    printCentered(18, hhmm, 4);
    int best = -1, nowMin = currentHour * 60 + currentMinute;
    // dupa miezul noptii: urmatoarea de azi; seara (dupa 22:00): prima de maine
    auto keyOf = [&](int i) {
      int t = plan[i].h * 60 + plan[i].m;
      return (currentHour < 6 && t >= nowMin) ? t : t + 24 * 60;
    };
    for (int i = 0; i < 3; i++) {
      if (!plan[i].on || (planFromApp && plan[i].meds[0] == 0)) continue;
      if (best < 0 || keyOf(i) < keyOf(best)) best = i;
    }
    if (best >= 0) printCentered(55, "urm. " + formatTwoDigits(plan[best].h) + ":" + formatTwoDigits(plan[best].m), 1);
    display.display();
    return;
  }

  // ---- B: ziua, ceasul mare si cele 3 sertare de azi ----
  static const char *ZILE[7] = {"Luni", "Marti", "Miercuri", "Joi", "Vineri", "Sambata", "Duminica"};
  static const char *LUNI[12] = {"ian", "feb", "mar", "apr", "mai", "iun", "iul", "aug", "sep", "oct", "noi", "dec"};
  display.setTextSize(1);
  display.setCursor(0, 0);
  display.print(ZILE[isoDow() - 1]);
  display.print(F(" "));
  display.print(currentDay);
  display.print(F(" "));
  display.print(LUNI[(currentMonth - 1) % 12]);
  drawStatusIcons();

  printCentered(13, hhmm, 3);

  for (int i = 0; i < 3; i++) {
    int x = 2 + i * 43;
    String t = formatTwoDigits(plan[i].h) + ":" + formatTwoDigits(plan[i].m);
    display.setTextSize(1);
    if (hasDoseToday(i) && takenNow(i)) {
      // luata: casuta plina, ora si bifa „in negativ”
      display.fillRect(x, 42, 40, 21, OLED_WHITE);
      display.setTextColor(OLED_BLACK);
      display.setCursor(x + 5, 44);
      display.print(t);
      display.drawBitmap(x + 17, 54, ICON_CHECK, 7, 5, OLED_BLACK);
      display.setTextColor(OLED_WHITE);
    } else {
      display.drawRect(x, 42, 40, 21, OLED_WHITE);
      display.setCursor(x + 5, 44);
      display.print(t);
      if (hasDoseToday(i)) display.drawBitmap(x + 16, 54, ICON_PILL, 9, 4, OLED_WHITE); // urmeaza
      else display.drawLine(x + 16, 56, x + 24, 56, OLED_WHITE);                     // azi nu are doza
    }
  }
  display.display();
}

// Luminozitatea ecranului: redusa noaptea in standby, normala la alarma / meniu
// Lumina de noapte se alege din aplicatie, in % (100 = ca ziua).
void updateScreenBrightness() {
  bool preview = previewUntil && millis() < previewUntil;
  bool dim = (isNight() && currentState == STATE_IDLE) || preview;
  uint32_t n = constrain(cfgNight, 1, 100);
  uint8_t contrast = dim ? max<uint32_t>(1, n * n * 0x7F / 10000) : 0x7F;
  static int lastContrast = -1;
  screenDimmed = dim;
  if (contrast == lastContrast) return;
  lastContrast = contrast;
#if USE_SH1106_OLED
  display.setContrast(contrast);
#else
  display.ssd1306_command(SSD1306_SETCONTRAST);
  display.ssd1306_command(contrast);
#endif
}

void drawAlarmScreen() {
  display.clearDisplay();
  display.setTextColor(OLED_WHITE);

  // Antet ALARMA
  display.fillRect(0, 0, 128, 12, OLED_WHITE);
  display.setTextColor(OLED_BLACK, OLED_WHITE);
  display.setTextSize(1);
  display.setCursor(8, 2);
  display.println(F("! ORA MEDICAMENT !"));

  display.setTextColor(OLED_WHITE);

  // MESAJ PROMINENT: DESCHIDE SERTARUL X
  display.setTextSize(1);
  display.setCursor(0, 16);
  display.print(F("> DESCHIDE SERTAR "));
  display.print(activeCompartment);
  display.println(F(" <"));

  display.setCursor(0, 28);
  if (activeCompartment >= 1 && activeCompartment <= 3) {
    static const char *POS[3] = {"Sus", "Mijloc", "Jos"};
    display.print(POS[activeCompartment - 1]);
    display.print(F(" - "));
    display.println(String(plan[activeCompartment - 1].name).substring(0, 14));
  }

  display.setCursor(0, 40);
  display.println(activeMedName.substring(0, 21));

  // Timp ramas si buton de oprire
  unsigned long elapsed = millis() - alarmStartTime;
  int remainingSec = (alarmDurationLimit > elapsed)
                         ? (alarmDurationLimit - elapsed) / 1000
                         : 0;
  display.setCursor(0, 54);
  display.print(F("Timp: "));
  display.print(remainingSec / 60);
  display.print(F(":"));
  display.print(formatTwoDigits(remainingSec % 60));
  display.print(F(" | [OK]"));

  display.display();
}

void drawResultScreen(bool taken) {
  display.clearDisplay();
  display.setTextColor(OLED_WHITE);

  if (taken) {
    display.fillRect(0, 0, 128, 14, OLED_WHITE);
    display.setTextColor(OLED_BLACK, OLED_WHITE);
    display.setCursor(20, 3);
    display.println(F("DOZA CONFIRMATA"));

    display.setTextColor(OLED_WHITE);
    display.setTextSize(1);
    display.setCursor(0, 22);
    display.print(F("Sertar "));
    display.print(activeCompartment);
    display.println(F(" confirmat!"));
    display.setCursor(0, 36);
    display.println(F("Doza administrata!"));
    display.setCursor(0, 50);
    display.println(F("Multumim! Sanatate."));
  } else {
    display.fillRect(0, 0, 128, 14, OLED_WHITE);
    display.setTextColor(OLED_BLACK, OLED_WHITE);
    display.setCursor(22, 3);
    display.println(F("ATENTIE: OMIS!"));

    display.setTextColor(OLED_WHITE);
    display.setTextSize(1);
    display.setCursor(0, 22);
    display.print(F("Sertar "));
    display.print(activeCompartment);
    display.println(F(" neconfirmat!"));
    display.setCursor(0, 36);
    display.println(F("Alerta trimisa la"));
    display.setCursor(0, 50);
    display.println(F("ingrijitor prin MQTT!"));
  }
  display.display();
}

void drawSettingsScreen() {
  display.clearDisplay();
  display.setTextColor(OLED_WHITE);

  display.fillRect(0, 0, 128, 12, OLED_WHITE);
  display.setTextColor(OLED_BLACK, OLED_WHITE);
  display.setTextSize(1);
  display.setCursor(18, 2);
  display.println(F("MENIU SETARI"));

  display.setTextColor(OLED_WHITE);
  display.setTextSize(1);
  display.setCursor(0, 18);

  if (currentSetting <= 1) {
    display.println(currentSetting == 0 ? F("1. Ora CEAS:") : F("2. Minut CEAS:"));
    display.setTextSize(2);
    display.setCursor(35, 30);
    display.print(formatTwoDigits(currentHour));
    display.print(F(":"));
    display.print(formatTwoDigits(currentMinute));
    // subliniem valoarea care se schimba
    display.drawLine(currentSetting == 0 ? 35 : 71, 47, currentSetting == 0 ? 57 : 93, 47, OLED_WHITE);
  } else {
    int d = (currentSetting - 2) / 2;   // sertarul 0..2
    bool minute = (currentSetting - 2) % 2;
    display.print(currentSetting + 1);
    display.print(F(". S"));
    display.print(d + 1);
    display.print(F(" "));
    display.print(String(plan[d].name).substring(0, 10));
    display.println(minute ? F(" min") : F(" ora"));
    display.setTextSize(2);
    display.setCursor(35, 30);
    display.print(formatTwoDigits(plan[d].h));
    display.print(F(":"));
    display.print(formatTwoDigits(plan[d].m));
    display.drawLine(minute ? 71 : 35, 47, minute ? 93 : 57, 47, OLED_WHITE);
  }

  display.setTextSize(1);
  display.setCursor(0, 54);
  display.print(F("[+] Mareste [-] Scade"));
  display.display();
}

// LOGICA ALARME SI TRANZITII
void triggerAlarm(int compartment, String medName, String dosage,
                  unsigned long timeoutMs) {
  activeCompartment = compartment;
  activeTest = pendingTest;
  pendingTest = false;
  activeMedName = medName;
  activeDosage = dosage;
  alarmDurationLimit = (timeoutMs > 0) ? timeoutMs : 30000;
  alarmStartTime = millis();
  currentState = STATE_ALARM_ACTIVE;

  Serial.println(F("\n[SISTEM] >>> ALARMA DECLANSATA <<<"));
  Serial.printf("DESCHIDE SERTAR %d | Medicament: %s | Dozaj: %s\n",
                compartment, medName.c_str(), dosage.c_str());

  // Publicare pe MQTT
  StaticJsonDocument<200> doc;
  doc["event"] = "ALARM_STARTED";
  doc["compartment"] = compartment;
  if (activeTest) doc["test"] = true;
  doc["drawer"] = "DESCHIDE SERTAR " + String(compartment);
  doc["medName"] = medName;
  doc["time"] =
      formatTwoDigits(currentHour) + ":" + formatTwoDigits(currentMinute);
  char buffer[256];
  serializeJson(doc, buffer);
  mqttClient.publish(TOPIC_EVENTS, buffer);
}

void confirmPillTaken(int compartment) {
  if (currentState != STATE_ALARM_ACTIVE)
    return;

  Serial.printf("\n[CONFIRMARE] -> Sertar %d confirmat! Oprire alarma...\n",
                compartment);

  currentState = STATE_CONFIRMED;
  stateChangeTime = millis();
  stopAlertOutputs();
  if (compartment >= 1 && compartment <= 3 && !activeTest) {
    takenDay[compartment - 1] = dayKey();
    takenMin[compartment - 1] = planMin(compartment - 1);
    publishTaken(compartment); // aplicatia o salveaza pe server (scade din stoc)
  }

  // Aprinde toate cele 3 sertare in VERDE de succes + feedback haptic scurt
  showStatusColorOnAllStrips(0, 200, 30);
  static const SoundStep okSound[] = {{1200, 120, true}, {0, 50, false}, {1800, 140, false}};
  playSequence(okSound, 3); // dublu bip + impuls haptic, fara sa blocheze

  Serial.printf("[SISTEM] -> SERTAR %d CONFIRMAT! Pastila a fost luata.\n",
                compartment);

  // Notificare MQTT
  StaticJsonDocument<200> doc;
  doc["event"] = "TAKEN";
  doc["compartment"] = compartment;
  if (activeTest) doc["test"] = true;
  doc["medName"] = activeMedName;
  doc["reactionTimeSec"] = (millis() - alarmStartTime) / 1000;
  char buffer[256];
  serializeJson(doc, buffer);
  mqttClient.publish(TOPIC_EVENTS, buffer);

  drawResultScreen(true);
}

void handleAlarmTimeout() {
  currentState = STATE_MISSED;
  stateChangeTime = millis();
  stopAlertOutputs();

  // Aprinde toate cele 3 sertare in ROSU de avertizare (doza omisa)
  showStatusColorOnAllStrips(255, 0, 0);
  static const SoundStep missSound[] = {{450, 400, true}};
  playSequence(missSound, 1); // ton grav de avertizare, fara sa blocheze

  Serial.printf("[SISTEM] -> EXPIRAT! Doza de la SERTAR %d a fost OMISA!\n",
                activeCompartment);

  // Alerta MQTT
  StaticJsonDocument<200> doc;
  doc["event"] = "MISSED";
  doc["compartment"] = activeCompartment;
  if (activeTest) doc["test"] = true;
  doc["medName"] = activeMedName;
  doc["alert"] = "Pacientul nu a deschis sertarul la timp!";
  char buffer[256];
  serializeJson(doc, buffer);
  mqttClient.publish(TOPIC_EVENTS, buffer);

  drawResultScreen(false);
}

// CALLBACK MQTT
void mqttCallback(char *topic, byte *payload, unsigned int length) {
  String message = "";
  for (unsigned int i = 0; i < length; i++)
    message += (char)payload[i];
  Serial.printf("\n[MQTT] Mesaj pe [%s]: %s\n", topic, message.c_str());

  if (String(topic) == TOPIC_CMD_ALARM) {
    StaticJsonDocument<256> doc;
    DeserializationError error = deserializeJson(doc, message);
    if (!error) {
      int comp = doc["compartment"] | 1;
      const char *name = doc["medName"] | "Medicament General";
      const char *dose = doc["dosage"] | "1 buc";
      unsigned long timeout =
          doc["timeoutSec"] ? ((unsigned long)doc["timeoutSec"] * 1000) : 30000;
      bool test = doc["test"] | false;
      if (comp < 1 || comp > 3) comp = 1;
      // cutia suna deja singura pentru acest sertar, sau doza e deja confirmata azi
      if (currentState == STATE_ALARM_ACTIVE && comp == activeCompartment) return;
      if (!test && takenNow(comp - 1)) return;
      if (!test) lastAlarmDay[comp - 1] = alarmKey(comp - 1);
      char nameA[64], doseA[32];
      asciiFold(name, nameA, sizeof(nameA));
      asciiFold(dose, doseA, sizeof(doseA));
      pendingTest = test;
      triggerAlarm(comp, String(nameA), String(doseA), timeout < RING_MS && !test ? RING_MS : timeout);
    }
  } else if (String(topic) == TOPIC_SCHEDULE) {
    applyScheduleJson(message);
  } else if (strncmp(topic, TOPIC_CMD_TAKEN, strlen(TOPIC_CMD_TAKEN)) == 0) {
    // doza a fost confirmata pe telefon: sertarul nu mai suna azi (si se opreste daca suna acum)
    int slot = atoi(topic + strlen(TOPIC_CMD_TAKEN));
    StaticJsonDocument<96> doc;
    if (slot >= 1 && slot <= 3 && !deserializeJson(doc, message)) {
      char today[11];
      snprintf(today, sizeof(today), "%04d-%02d-%02d", currentYear, currentMonth, currentDay);
      if (String((const char *)(doc["date"] | "")) == today) {
        takenDay[slot - 1] = dayKey();
        // ora alarmei confirmate („at”); mesajele vechi fara ea tin de ora actuala a sertarului
        const char *at = doc["at"] | "";
        int ah, am;
        // mesaj vechi fara ora (de la versiunea dinainte): nu mai blocheaza alarmele de azi
        takenMin[slot - 1] = (sscanf(at, "%d:%d", &ah, &am) == 2) ? ah * 60 + am : -1;
        if (currentState == STATE_ALARM_ACTIVE && activeCompartment == slot) {
          stopAlertOutputs();
          currentState = STATE_IDLE;
          drawStandbyScreen();
        }
        Serial.printf("[CONFIRMARE] Sertar %d confirmat pe telefon -> nu mai sun azi.\n", slot);
      }
    }
  } else if (String(topic) == TOPIC_CMD_STOP) {
    stopAlertOutputs();
    currentState = STATE_IDLE;
    drawStandbyScreen();
    Serial.println(F("[MQTT] Alarma oprita din aplicatie!"));
  } else if (String(topic) == TOPIC_DISCOVER_REQ) {
    // aplicatia cauta cutiile din retea -> ne prezentam
    String resp = String("{\"id\":\"") + DEVICE_ID + "\",\"name\":\"Smart Pillbox\"}";
    mqttClient.publish(TOPIC_DISCOVER_RESP, resp.c_str());
  } else if (String(topic) == TOPIC_CMD_PAIR_START) {
    startPairingMode();
  } else if (String(topic) == TOPIC_CMD_PAIR_VERIFY) {
    StaticJsonDocument<128> doc;
    bool ok = false;
    if (!deserializeJson(doc, message)) {
      const char *code = doc["code"] | "";
      ok = (currentState == STATE_PAIRING) && String(code) == String(pairCode);
    }
    mqttClient.publish(TOPIC_PAIR_RESULT, ok ? "{\"ok\":true}" : "{\"ok\":false}");
    if (ok) {
      Serial.println(F("[ASOCIERE] Cod corect -> cutie asociata cu aplicatia!"));
      playBeep(1800, 80);
      currentState = STATE_IDLE;
      drawStandbyScreen();
    }
  } else if (String(topic) == TOPIC_CMD_TIME) {
    StaticJsonDocument<256> doc;
    if (!deserializeJson(doc, message)) {
      if (doc.containsKey("hour")) currentHour = doc["hour"].as<int>() % 24;
      if (doc.containsKey("minute")) currentMinute = doc["minute"].as<int>() % 60;
      if (doc.containsKey("second")) currentSecond = doc["second"].as<int>() % 60;
      if (doc.containsKey("day")) currentDay = doc["day"].as<int>();
      if (doc.containsKey("month")) currentMonth = doc["month"].as<int>();
      if (doc.containsKey("year")) currentYear = doc["year"].as<int>();
      timeSynced = true;
      lastClockTick = millis();
      rtcSave();
      Serial.printf("[TIME] Ora sincronizata din aplicatie: %02d:%02d:%02d %02d.%02d.%04d\n",
                    currentHour, currentMinute, currentSecond, currentDay, currentMonth, currentYear);
      if (currentState == STATE_IDLE) drawStandbyScreen();
    }
  }
}

// ---- Ora din internet (NTP) NEBLOCANT: pornim cererea, apoi verificam din loop() ----
bool ntpPending = false;
unsigned long ntpStart = 0;

void startNtpSync() {
  // Fus orar Romania (EET/EEST cu schimbare automata ora vara/iarna)
  configTzTime("EET-2EEST,M3.5.0/3,M10.5.0/4", "ro.pool.ntp.org", "pool.ntp.org", "time.google.com");
  ntpPending = true;
  ntpStart = millis();
}

void updateNtp() {
  if (!ntpPending) return;
  static unsigned long lastCheck = 0;
  if (millis() - lastCheck < 250) return;
  lastCheck = millis();
  struct tm timeinfo;
  if (getLocalTime(&timeinfo, 0)) { // 0 = nu asteapta, doar verifica
    ntpPending = false;
    currentHour = timeinfo.tm_hour;
    currentMinute = timeinfo.tm_min;
    currentSecond = timeinfo.tm_sec;
    currentDay = timeinfo.tm_mday;
    currentMonth = timeinfo.tm_mon + 1;
    currentYear = timeinfo.tm_year + 1900;
    timeSynced = true;
    lastClockTick = millis();
    rtcSave();
    Serial.printf("[NTP] Ora sincronizata WiFi (Romania): %02d:%02d:%02d %02d.%02d.%04d\n",
                  currentHour, currentMinute, currentSecond, currentDay, currentMonth, currentYear);
  } else if (millis() - ntpStart > 15000) {
    ntpPending = false;
    Serial.println(F("[NTP] Nu am putut prelua ora NTP (poti sincroniza din aplicatie)."));
  }
}

// CONEXIUNE WI-FI & MQTT
// ---- Conectare Wi-Fi NEBLOCANTA: pornim conectarea, rezultatul se verifica in loop() ----
bool wifiConnecting = false;
bool wifiFromBle = false;
unsigned long wifiConnectStart = 0;
unsigned long wifiTimeout = 0;

void connectWiFi(const String &ssid, const String &pass, unsigned long timeoutMs, bool fromBle) {
  if (ssid.length() == 0) {
    Serial.println(F("[WiFi] Niciun Wi-Fi configurat. Trimite-l din aplicatie prin Bluetooth."));
    if (fromBle) bleSetStatus("failed");
    return;
  }
  Serial.print(F("[WiFi] Conectare la "));
  Serial.println(ssid);
  WiFi.disconnect();
  WiFi.begin(ssid.c_str(), pass.c_str());
  wifiConnecting = true;
  wifiFromBle = fromBle;
  wifiConnectStart = millis();
  wifiTimeout = timeoutMs;
}

void updateWiFi() {
  if (!wifiConnecting) return;
  if (WiFi.status() == WL_CONNECTED) {
    wifiConnecting = false;
    Serial.print(F("[WiFi] Conectat! IP: "));
    Serial.println(WiFi.localIP());
    if (wifiFromBle) bleSetStatus("connected");
    startNtpSync();
  } else if (millis() - wifiConnectStart > wifiTimeout) {
    wifiConnecting = false;
    Serial.println(F("[WiFi] Offline. Ceasul si alarmele locale functioneaza autonom!"));
    if (wifiFromBle) bleSetStatus("failed");
  }
}

void setupWiFi() {
  prefs.begin("pillbox", true);
  wifiSsid = prefs.getString("ssid", WIFI_SSID);
  wifiPass = prefs.getString("pass", WIFI_PASS);
  prefs.end();
  connectWiFi(wifiSsid, wifiPass, 8000); // rezultatul vine in updateWiFi()
}

// IDENTITATE CUTIE + ASOCIERE (QR / COD / BLUETOOTH)
void initDeviceIdentity() {
  uint64_t mac = ESP.getEfuseMac();
  snprintf(DEVICE_ID, sizeof(DEVICE_ID), "PB-%02X%02X%02X",
           (uint8_t)(mac >> 24), (uint8_t)(mac >> 32), (uint8_t)(mac >> 40));
  const char *base = "upt/iot/pillbox/";
  snprintf(TOPIC_STATUS, 64, "%s%s/status", base, DEVICE_ID);
  snprintf(TOPIC_EVENTS, 64, "%s%s/events", base, DEVICE_ID);
  snprintf(TOPIC_CMD_ALARM, 64, "%s%s/cmd/alarm", base, DEVICE_ID);
  snprintf(TOPIC_CMD_STOP, 64, "%s%s/cmd/stop", base, DEVICE_ID);
  snprintf(TOPIC_CMD_TIME, 64, "%s%s/cmd/time", base, DEVICE_ID);
  snprintf(TOPIC_CMD_PAIR_START, 64, "%s%s/cmd/pair_start", base, DEVICE_ID);
  snprintf(TOPIC_CMD_PAIR_VERIFY, 64, "%s%s/cmd/pair_verify", base, DEVICE_ID);
  snprintf(TOPIC_PAIR_RESULT, 64, "%s%s/pair", base, DEVICE_ID);
  snprintf(TOPIC_SCHEDULE, 64, "%s%s/schedule", base, DEVICE_ID);
  snprintf(TOPIC_SCHEDULE_BOX, 64, "%s%s/schedule/box", base, DEVICE_ID);
  snprintf(TOPIC_TAKEN_BASE, 64, "%s%s/taken/", base, DEVICE_ID);
  snprintf(TOPIC_CMD_TAKEN, 64, "%s%s/cmd/taken/", base, DEVICE_ID);
  Serial.printf("[ID] Cutia mea: %s\n", DEVICE_ID);
}

void startPairingMode() {
  snprintf(pairCode, sizeof(pairCode), "%04d", (int)(esp_random() % 10000));
  pairingUntil = millis() + 120000; // 2 minute
  stopAlertOutputs();
  currentState = STATE_PAIRING;
  playBeep(1500, 60);
  Serial.printf("[ASOCIERE] Mod asociere: ID %s, cod %s\n", DEVICE_ID, pairCode);
  drawPairingScreen();
}

// deseneaza codul QR generat de esp_qrcode (stanga ecranului, pe fundal alb)
static void drawQrOnOled(esp_qrcode_handle_t qr) {
  int size = esp_qrcode_get_size(qr);
  int scale = (size * 2 <= 60) ? 2 : 1;
  int box = size * scale + 4;
  int ox = 2, oy = (SCREEN_HEIGHT - box) / 2;
  display.fillRect(ox, oy, box, box, OLED_WHITE);
  for (int y = 0; y < size; y++)
    for (int x = 0; x < size; x++)
      if (esp_qrcode_get_module(qr, x, y))
        display.fillRect(ox + 2 + x * scale, oy + 2 + y * scale, scale, scale, OLED_BLACK);
}

void drawPairingScreen() {
  display.clearDisplay();
  // continut QR: medtrack:<ID>:<cod> – aplicatia il scaneaza si se asociaza singura
  char text[40];
  snprintf(text, sizeof(text), "medtrack:%s:%s", DEVICE_ID, pairCode);
  esp_qrcode_config_t cfg = ESP_QRCODE_CONFIG_DEFAULT();
  cfg.display_func = drawQrOnOled;
  cfg.max_qrcode_version = 3;
  cfg.qrcode_ecc_level = ESP_QRCODE_ECC_LOW;
  esp_qrcode_generate(&cfg, text);

  display.setTextColor(OLED_WHITE);
  display.setTextSize(1);
  display.setCursor(68, 2);
  display.print(F("ASOCIERE"));
  display.setCursor(68, 14);
  display.print(DEVICE_ID);
  display.setCursor(68, 28);
  display.print(F("COD:"));
  display.setTextSize(2);
  display.setCursor(68, 38);
  display.print(pairCode);
  display.setTextSize(1);
  display.setCursor(68, 56);
  display.print(F("[OK] iesi"));
  display.display();
}

#if ENABLE_BLE
// Serviciu Bluetooth MedTrack: ID cutie (citire), Wi-Fi (scriere JSON), stare (notificare)
#define BLE_SVC_UUID "6e7d0001-8f2b-4c3a-9b1e-4d5f6a7b8c9d"
#define BLE_ID_UUID "6e7d0002-8f2b-4c3a-9b1e-4d5f6a7b8c9d"
#define BLE_WIFI_UUID "6e7d0003-8f2b-4c3a-9b1e-4d5f6a7b8c9d"
#define BLE_STATUS_UUID "6e7d0004-8f2b-4c3a-9b1e-4d5f6a7b8c9d"
NimBLECharacteristic *bleStatusChar = nullptr;

void bleSetStatus(const char *st) {
  if (!bleStatusChar) return;
  bleStatusChar->setValue(st);
  bleStatusChar->notify();
}

class WifiWriteCallbacks : public NimBLECharacteristicCallbacks {
  void handle(NimBLECharacteristic *c) {
    StaticJsonDocument<256> doc;
    std::string v = c->getValue();
    if (deserializeJson(doc, v.c_str())) { bleSetStatus("error"); return; }
    wifiSsid = String((const char *)(doc["ssid"] | ""));
    wifiPass = String((const char *)(doc["pass"] | ""));
    prefs.begin("pillbox", false);
    prefs.putString("ssid", wifiSsid);
    prefs.putString("pass", wifiPass);
    prefs.end();
    Serial.printf("[BLE] Wi-Fi primit din aplicatie: %s\n", wifiSsid.c_str());
    bleSetStatus("connecting");
    pendingWifiConnect = true; // conectarea se face in loop(), nu in callback
  }
public:
  // ambele variante de semnatura (NimBLE-Arduino 1.4.x si 2.x)
  void onWrite(NimBLECharacteristic *c) { handle(c); }
  void onWrite(NimBLECharacteristic *c, NimBLEConnInfo &info) { handle(c); }
};

void setupBLE() {
  String name = String("MedTrack-") + DEVICE_ID;
  NimBLEDevice::init(name.c_str());
  NimBLEServer *server = NimBLEDevice::createServer();
  NimBLEService *svc = server->createService(BLE_SVC_UUID);
  NimBLECharacteristic *idChar = svc->createCharacteristic(BLE_ID_UUID, NIMBLE_PROPERTY::READ);
  idChar->setValue(DEVICE_ID);
  NimBLECharacteristic *wifiChar = svc->createCharacteristic(BLE_WIFI_UUID, NIMBLE_PROPERTY::WRITE);
  wifiChar->setCallbacks(new WifiWriteCallbacks());
  bleStatusChar = svc->createCharacteristic(BLE_STATUS_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY);
  bleStatusChar->setValue(WiFi.status() == WL_CONNECTED ? "connected" : "idle");
  svc->start();
  NimBLEAdvertising *adv = NimBLEDevice::getAdvertising();
  adv->addServiceUUID(BLE_SVC_UUID);
  adv->start();
  Serial.printf("[BLE] Pornit: %s\n", name.c_str());
}
#else
void setupBLE() {}
void bleSetStatus(const char *) {}
#endif

void reconnectMQTT() {
  if (WiFi.status() != WL_CONNECTED)
    return;
  if (!mqttClient.connected()) {
    String clientId = "ESP32-SmartPillbox-" + String(random(0xffff), HEX);
#ifdef MQTT_BOX_PASS
    // utilizatorul cutiei = ID-ul ei, creat in EMQX; are voie doar la topicurile ei
    const char *mqttUser = DEVICE_ID;
    const char *mqttPass = MQTT_BOX_PASS;
#else
    const char *mqttUser = MQTT_USER; // utilizatorul comun (fara MQTT_BOX_PASS in secrets.h)
    const char *mqttPass = MQTT_PASS;
#endif
    // „Last Will”: daca cutia se stinge / pierde Wi-Fi, brokerul anunta singur aplicatia ca e offline
    if (mqttClient.connect(clientId.c_str(), mqttUser, mqttPass, TOPIC_STATUS, 0, true,
                           "{\"device\":\"ESP32_Pillbox\",\"status\":\"offline\"}")) {
      Serial.println(F("[MQTT] Conectat la broker!"));
      // mesaj „retained”: aplicatia il primeste imediat ce se conecteaza, chiar daca porneste dupa cutie
      mqttClient.publish(
          TOPIC_STATUS, "{\"device\":\"ESP32_Pillbox\",\"status\":\"online\"}", true);
      mqttClient.subscribe(TOPIC_CMD_ALARM);
      mqttClient.subscribe(TOPIC_CMD_STOP);
      mqttClient.subscribe(TOPIC_CMD_TIME);
      mqttClient.subscribe(TOPIC_CMD_PAIR_START);
      mqttClient.subscribe(TOPIC_CMD_PAIR_VERIFY);
      mqttClient.subscribe(TOPIC_DISCOVER_REQ);
      mqttClient.subscribe(TOPIC_SCHEDULE, 1); // retained: primim programul imediat
      {
        char t[72];
        snprintf(t, sizeof(t), "%s+", TOPIC_CMD_TAKEN); // confirmari facute pe telefon
        mqttClient.subscribe(t, 1);
      }
      flushPending();
      // ne anuntam prezenta (pentru cautarea din aplicatie)
      String resp = String("{\"id\":\"") + DEVICE_ID + "\",\"name\":\"Smart Pillbox\"}";
      mqttClient.publish(TOPIC_DISCOVER_RESP, resp.c_str());
    } else {
      static unsigned long lastWarn = 0;
      if (millis() - lastWarn > 10000) {
        lastWarn = millis();
        int rc = mqttClient.state();
        if (rc == 4 || rc == 5) // MQTT_CONNECT_BAD_CREDENTIALS / MQTT_CONNECT_UNAUTHORIZED
          Serial.printf("[MQTT] Refuzat (cod %d): adauga in EMQX utilizatorul %s cu parola din secrets.h\n", rc, mqttUser);
        else
          Serial.printf("[MQTT] Conectare esuata (cod %d), reincerc...\n", rc);
      }
    }
  }
}

// GESTIONARE CELE 3 BUTOANE DE MENIU (SET, +, -)
// iesire din meniu: salvam ceasul; daca s-au schimbat orele sertarelor, le trimitem aplicatiei
void exitSettings() {
  clearAllStrips();
  rtcSave();
  if (planEdited) {
    planEdited = false;
    long today = dayKey();
    for (int i = 0; i < 3; i++)
      if (plan[i].h == currentHour && plan[i].m == currentMinute) lastAlarmDay[i] = alarmKey(i);
    publishBoxSchedule();
  }
  currentState = STATE_IDLE;
  drawStandbyScreen();
}

void changeSetting(int delta) {
  if (currentSetting == 0) currentHour = (currentHour + 24 + delta) % 24;
  else if (currentSetting == 1) { currentMinute = (currentMinute + 60 + delta) % 60; currentSecond = 0; }
  else {
    DrawerPlan &pl = plan[(currentSetting - 2) / 2];
    if ((currentSetting - 2) % 2 == 0) pl.h = (pl.h + 24 + delta) % 24;
    else pl.m = (pl.m + 60 + delta * 5) % 60; // minutele sertarelor din 5 in 5
    planEdited = true;
  }
  drawSettingsScreen();
}

void handleSettingsNavigation() {
  // Butonul SET: avanseaza la urmatorul parametru sau iese din meniu
  if (digitalRead(PIN_BTN_SET) == LOW && menuAllowed() &&
      (currentState == STATE_IDLE || currentState == STATE_SETTINGS) &&
      (millis() - lastDebounceSet > DEBOUNCE_DELAY)) {
    lastDebounceSet = millis();
    playBeep(1500, 40);

    if (currentState != STATE_SETTINGS) {
      currentState = STATE_SETTINGS;
      currentSetting = 0;
      planEdited = false;
      setCompartmentLed(1, true); // Iluminare ghidaj in meniu
    } else if (++currentSetting >= SETTINGS_COUNT) {
      exitSettings(); // Iesire din meniu si revenire la ceasul principal (cu salvare)
      return;
    } else if (currentSetting >= 2) {
      setCompartmentLed((currentSetting - 2) / 2 + 1, true); // LED-ul sertarului reglat
    }
    drawSettingsScreen();
  }

  // In mod setari, Butonul PLUS (+) si Butonul MINUS (-) modifica valoarea
  if (currentState == STATE_SETTINGS) {
    // [OK] in timpul setarilor: salveaza si iese direct in ecranul principal
    if (digitalRead(PIN_BTN_STOP) == LOW &&
        (millis() - lastDebounceStop > DEBOUNCE_DELAY)) {
      lastDebounceStop = millis();
      playBeep(1800, 60);
      exitSettings();
      return;
    }

    if (digitalRead(PIN_BTN_PLUS) == LOW &&
        (millis() - lastDebouncePlus > DEBOUNCE_DELAY)) {
      lastDebouncePlus = millis();
      playBeep(1200, 35);
      changeSetting(+1);
    }

    if (digitalRead(PIN_BTN_MINUS) == LOW &&
        (millis() - lastDebounceMinus > DEBOUNCE_DELAY)) {
      lastDebounceMinus = millis();
      playBeep(900, 35);
      changeSetting(-1);
    }
  }
}

// SERTARE (REED + MAGNET)
// Cutia reala: sertar inchis -> magnetul e langa reed -> pin LOW.
//              sertar deschis -> magnetul pleaca -> pin HIGH (pull-up).
// Wokwi: senzorii sunt butoane -> apasat (LOW) = „sertar deschis”.
bool drawerIsOpen(int i) {
  bool low = digitalRead(REED_PIN[i]) == LOW;
  return WOKWI_SIM ? low : !low;
}

// Deschidere obisnuita (fara alarma: umpli sertarul, verifici etc.): doar se aprinde
// LED-ul sertarului cat sta deschis. Nu confirma nimic, nu suna, nu ajunge in baza de date.
// Se aprinde abia dupa ce sertarul sta deschis DRAWER_LIGHT_MS: o atingere / o miscare mica
// (magnetul se indeparteaza putin de reed) nu mai aprinde nimic.
#define DRAWER_LIGHT_MS 0 // fara intarziere: LED-ul se aprinde imediat ce se deschide sertarul
unsigned long openSince[3] = {0, 0, 0}; // 0 = inchis
void showOpenDrawers() {
  static uint8_t shown = 0;
  if (currentState != STATE_IDLE) return;
  uint8_t mask = 0;
  for (int i = 0; i < 3; i++)
    if (openSince[i] && millis() - openSince[i] >= DRAWER_LIGHT_MS) mask |= 1 << i;
  if (mask == shown) return;
  shown = mask;
  leds.clear();
  for (int i = 0; i < 3; i++)
    if (mask & (1 << i)) leds.setPixelColor(LED_OF_DRAWER[i], drawerColor(i + 1));
  leds.show();
}

void handleDrawers() {
  static bool wasOpen[3] = {false, false, false};
  static bool init = false;
  static unsigned long changedAt[3] = {0, 0, 0};
  if (!init) {
    for (int i = 0; i < 3; i++) { wasOpen[i] = drawerIsOpen(i); openSince[i] = wasOpen[i] ? (millis() | 1) : 0; }
    init = true;
    showOpenDrawers();
    return;
  }
  for (int i = 0; i < 3; i++) {
    bool open = drawerIsOpen(i);
    if (open == wasOpen[i] || millis() - changedAt[i] < DEBOUNCE_DELAY) continue;
    changedAt[i] = millis();
    wasOpen[i] = open;
    openSince[i] = open ? (millis() | 1) : 0;
    int drawer = i + 1;

    // anuntam aplicatia la fiecare deschidere / inchidere
    StaticJsonDocument<128> doc;
    doc["event"] = open ? "DRAWER_OPENED" : "DRAWER_CLOSED";
    doc["compartment"] = drawer;
    char buf[128];
    serializeJson(doc, buf);
    mqttClient.publish(TOPIC_EVENTS, buf);
    Serial.printf("[SERTAR %d] %s\n", drawer, open ? "deschis" : "inchis");

    if (currentState == STATE_IDLE) continue; // deschidere obisnuita: doar lumina (showOpenDrawers)
    if (!open || currentState != STATE_ALARM_ACTIVE) continue;
    if (drawer == activeCompartment) {
      confirmPillTaken(drawer); // s-a deschis sertarul corect -> doza luata
    } else {
      // sertar gresit: avertizare scurta, alarma continua
      Serial.printf("[ATENTIE] S-a deschis sertarul %d, dar e ora pentru sertarul %d!\n", drawer, activeCompartment);
      display.clearDisplay();
      display.setTextColor(OLED_WHITE);
      display.setTextSize(1);
      display.setCursor(0, 8);
      display.println(F("SERTAR GRESIT!"));
      display.setCursor(0, 26);
      display.print(F("Deschide SERTARUL "));
      display.println(activeCompartment);
      display.display();
      playBeep(400, 300);
    }
  }
  showOpenDrawers();
}

// SETUP
// ---- Test LED la pornire (Sus -> Mijloc -> Jos) NEBLOCANT ----
unsigned long bootAnimStart = 0;
bool bootAnimDone = false;

void updateBootAnimation() {
  if (bootAnimDone) return;
  unsigned long t = millis() - bootAnimStart;
  static int shown = 0;
  int step = t < 200 ? 1 : t < 400 ? 2 : t < 600 ? 3 : 4;
  if (step == shown) return;
  shown = step;
  if (step <= 3) {
    if (currentState == STATE_IDLE) setCompartmentLed(step, true);
  } else {
    bootAnimDone = true;
    if (currentState == STATE_IDLE) clearAllStrips();
  }
}

// ---- LED albastru de stare (GPIO 2), fara delay ----
//   clipeste rar (1 s)       -> fara Wi-Fi (se conecteaza / offline)
//   clipeste mediu (0,5 s)   -> Wi-Fi OK, se conecteaza la serverul MQTT
//   aprins continuu          -> Wi-Fi + MQTT conectate (cutia e online)
//   clipeste repede (0,15 s) -> mod asociere (cod QR / cod din 4 cifre)
void updateStatusLed() {
  unsigned long period;
  if (currentState == STATE_PAIRING) period = 150;
  else if (WiFi.status() != WL_CONNECTED) period = 1000;
  else if (!mqttClient.connected()) period = 500;
  else period = 0; // aprins continuu

  bool on = (period == 0) ? true : ((millis() / period) % 2 == 0);
  if (!cfgLed && currentState != STATE_PAIRING) on = false; // oprit din aplicatie (in asociere tot clipeste)
  static int last = -1;
  if (last != (int)on) {
    last = on;
    digitalWrite(PIN_PWR_LED, on ? HIGH : LOW);
  }
}

void setup() {
  Serial.begin(115200);
  initDeviceIdentity();
  Serial.println(F("\n--- Smart Pillbox IoT (3 LED WS2812B in lant pe GPIO 18, "
                   "3 reed, 4 butoane, buzzer prin tranzistor) ---"));

  // Pini iesire
  pinMode(PIN_BUZZER, OUTPUT);
  digitalWrite(PIN_BUZZER, LOW);

  pinMode(PIN_VIBRATION, OUTPUT);
  digitalWrite(PIN_VIBRATION, LOW);

  // LED-urile WS2812B in lant pe GPIO 18
  leds.begin();
  leds.setBrightness(180);
  clearAllStrips();

  // Cele 3 comutatoare magnetice Reed N/O + cele 4 butoane (SET, +, -, OK) cu
  // PULLUP intern
  pinMode(PIN_REED_C1, INPUT_PULLUP);
  pinMode(PIN_REED_C2, INPUT_PULLUP);
  pinMode(PIN_REED_C3, INPUT_PULLUP);

  pinMode(PIN_BTN_STOP, INPUT_PULLUP);
  pinMode(PIN_BTN_SET, INPUT_PULLUP);
  pinMode(PIN_BTN_PLUS, INPUT_PULLUP);
  pinMode(PIN_BTN_MINUS, INPUT_PULLUP);
#if USE_POWER_SWITCH
  pinMode(PIN_POWER_SW, INPUT_PULLUP);
#endif
  // LED albastru de pe placa (GPIO 2) = martor de stare, vezi updateStatusLed()
  pinMode(PIN_PWR_LED, OUTPUT);
  digitalWrite(PIN_PWR_LED, LOW);

  // Programul sertarelor salvat (ramane si dupa ce scot cablul)
  loadSchedule();
  // Ceasul DS1302: daca are ora buna, pornim direct cu ea (si fara internet)
#if USE_RTC_DS1302
  rtcInit();
#endif

  // Initializare OLED 128x64 pe I2C (pinii din PIN_OLED_SDA / PIN_OLED_SCL)
  Wire.begin(PIN_OLED_SDA, PIN_OLED_SCL);
  Wire.setClock(100000); // 100 kHz stabil pe breadboard

  // Scanare rapida I2C pentru diagnostic
  byte i2cCount = 0;
  for (byte addr = 1; addr < 127; addr++) {
    Wire.beginTransmission(addr);
    if (Wire.endTransmission() == 0) {
      Serial.printf("[I2C] Dispozitiv gasit la adresa: 0x%02X\n", addr);
      i2cCount++;
    }
  }
  if (i2cCount == 0) {
    Serial.println(
        "[I2C] ATENTIE: Niciun dispozitiv I2C detectat pe SDA=" + String(PIN_OLED_SDA) + ", SCL=" + String(PIN_OLED_SCL) + "!");
  }
#if USE_SH1106_OLED
  Serial.println(F("[OLED] Pornire cu driver SH1106 (USE_SH1106_OLED = 1)..."));
  bool oledOk = display.begin(0x3C, true);
  if (oledOk) {
    display.setContrast(255);
    // Activam pompa interna de tensiune (compatibil SH1106 + CH1116 + SSD1306)
    Wire.beginTransmission(0x3C);
    Wire.write(0x00);
    Wire.write(0x8D); Wire.write(0x14); // Charge pump ON
    Wire.write(0xAD); Wire.write(0x8B); // DC-DC ON
    Wire.write(0x81); Wire.write(0xFF); // Contrast maxim
    Wire.write(0xA4);                   // Mod normal RAM
    Wire.write(0xAF);                   // Display ON
    Wire.endTransmission();
  }
#else
  Serial.println(F("[OLED] Pornire cu driver SSD1306 (USE_SH1106_OLED = 0)..."));
  bool oledOk = display.begin(SSD1306_SWITCHCAPVCC, 0x3C);
#endif

  if (!oledOk) {
    Serial.println(F("[OLED] Eroare alocare ecran I2C la adresa 0x3C!"));
  } else {
    display.clearDisplay();
    display.setTextColor(OLED_WHITE);
    display.setTextSize(1);
    // ecran de pornire simplu, pentru pacient
    display.setTextSize(2);
    display.setCursor(16, 14);
    display.println(F("MedTrack"));
    display.setTextSize(1);
    display.setCursor(22, 44);
    display.println(F("Se porneste..."));
    display.display();
  }

  // Test vizual la pornire pe fiecare sertar (Sus -> Mijloc -> Jos)
  bootAnimStart = millis(); 

  // Pornire conexiuni
  setupWiFi();
  setupBLE();
#if MQTT_VERIFY_CERT
  espClient.setCACert(MQTT_ROOT_CA); // criptat + verificam ca e brokerul nostru
#else
  espClient.setInsecure(); // doar criptat, fara verificarea certificatului
#endif
  mqttClient.setServer(MQTT_BROKER, MQTT_PORT);
  mqttClient.setBufferSize(1536); // programul complet al sertarelor incape intr-un mesaj
  mqttClient.setCallback(mqttCallback);

#if !USE_RTC_DS1302
  lastClockTick = millis();
#endif
  {
    long today = dayKey();
    for (int i = 0; i < 3; i++)
      if (plan[i].h == currentHour && plan[i].m == currentMinute) lastAlarmDay[i] = alarmKey(i);
  }

  // Test scurt modul vibratii
  static const SoundStep bootSound[] = {{1000, 80, true}, {0, 80, true}};
  playSequence(bootSound, 2);

  drawStandbyScreen();
}

// LOOP PRINCIPAL
void loop() {
  // Verificare Comutator General Alimentare ON/OFF (in Wokwi: sw_power pe GPIO)
#if USE_POWER_SWITCH
  static bool systemPoweredOn = true;
  if (digitalRead(PIN_POWER_SW) == LOW) {
    if (systemPoweredOn) {
      systemPoweredOn = false;
      currentState = STATE_IDLE;
      stopAlertOutputs();
      digitalWrite(PIN_PWR_LED, LOW); // Stinge LED-ul rosu martor alimentare
      display.clearDisplay();
      display.display();
      Serial.println(
          F("\n[ALIMENTARE] Comutator ON/OFF -> OFF (Cutie oprita complet!)"));
    }
    return; // cutia e oprita: nu mai facem nimic (fara delay)
  } else if (!systemPoweredOn) {
    systemPoweredOn = true;
    digitalWrite(PIN_PWR_LED, HIGH); // Aprinde LED-ul rosu martor alimentare
    Serial.println(F("\n[ALIMENTARE] Comutator ON/OFF -> ON (Cutie pornita!)"));
    playBeep(1200, 60);
    lastClockTick = millis();
    drawStandbyScreen();
  }
#endif

  // Ceasul se actualizeaza secunda cu secunda (online sau offline!)
  updateInternalClock();
  updateSound();
  updateBootAnimation();
  updateWiFi();
  updateNtp();
  updateStatusLed();
  updateScreenBrightness();

  // Mentinere MQTT daca avem Wi-Fi
  if (WiFi.status() == WL_CONNECTED) {
    if (!mqttClient.connected()) {
      static unsigned long lastReconnect = 0;
      if (millis() - lastReconnect > 6000) {
        lastReconnect = millis();
        reconnectMQTT();
      }
    } else {
      mqttClient.loop();
      // Heartbeat la 30 s: aplicatia stie ca cutia e pornita si conectata
      static unsigned long lastHeartbeat = 0;
      if (millis() - lastHeartbeat > 30000) {
        lastHeartbeat = millis();
        mqttClient.publish(
            TOPIC_STATUS, "{\"device\":\"ESP32_Pillbox\",\"status\":\"online\"}", true);
      }
    }
  }

  // Wi-Fi nou primit prin Bluetooth
  if (pendingWifiConnect) {
    pendingWifiConnect = false;
    connectWiFi(wifiSsid, wifiPass, 10000, true); // starea ajunge in aplicatie prin BLE
  }

  // Tinem apasat OK 3 secunde (in standby) -> mod asociere (cod QR + cod din 4 cifre)
  // Deblocare temporara (butoane blocate din aplicatie): SET + MINUS tinute 5 secunde
  {
    static unsigned long comboSince = 0;
    if (buttonsLocked && currentState == STATE_IDLE &&
        digitalRead(PIN_BTN_SET) == LOW && digitalRead(PIN_BTN_MINUS) == LOW) {
      if (comboSince == 0) comboSince = millis();
      else if (millis() - comboSince > 5000) {
        comboSince = 0;
        unlockUntil = millis() + 10UL * 60UL * 1000UL;
        static const SoundStep okSound[] = {{1500, 80, false}, {0, 60, false}, {1900, 80, false}};
        playSequence(okSound, 3);
        Serial.println(F("[BUTOANE] Deblocate temporar 10 minute."));
      }
    } else comboSince = 0;
  }

  if (currentState == STATE_IDLE && menuAllowed() && digitalRead(PIN_BTN_STOP) == LOW) {
    if (stopPressedSince == 0) stopPressedSince = millis();
    else if (millis() - stopPressedSince > 3000) { stopPressedSince = 0; startPairingMode(); }
  } else {
    stopPressedSince = 0;
  }

  // Gestionare butoane Meniu & Setari (SET, +, -)
  handleSettingsNavigation();

  // Butonul OK / STOP ALARMA pe cutie (PIN_BTN_STOP = GPIO 14)
  if (digitalRead(PIN_BTN_STOP) == LOW && currentState == STATE_ALARM_ACTIVE) {
    if (millis() - lastDebounceStop > DEBOUNCE_DELAY) {
      lastDebounceStop = millis();
      Serial.println(
          F("[BUTON OK/STOP] Butonul OK de pe cutie a fost apasat!"));
      confirmPillTaken(activeCompartment);
    }
  }

  // Senzorii de sertar (reed): reactionam doar cand un sertar SE DESCHIDE
  handleDrawers();

  // Gestiune stari afisaj si alerte
  switch (currentState) {
  case STATE_IDLE: {
    static unsigned long lastStandbyRender = 0;
    if (millis() - lastStandbyRender >= 250) {
      lastStandbyRender = millis();
      drawStandbyScreen();
    }
    break;
  }

  case STATE_ALARM_ACTIVE: {
    // Verificare daca a expirat timpul fara confirmare
    if (millis() - alarmStartTime > alarmDurationLimit) {
      handleAlarmTimeout();
      break;
    }

    // Pulsare sincronizata Banda LED WS2812B sertar + Modul Vibratie la 400ms
    if (millis() - lastBlinkTime >= 400) {
      lastBlinkTime = millis();
      alertPulseState = !alertPulseState;
      setCompartmentLed(activeCompartment, alertPulseState);
      setVibration(alertPulseState);

      if (alertPulseState) buzzerTone(2000); // fara sonerie daca e ales „doar luminite”
      else buzzerOff();
      drawAlarmScreen();
    }
    break;
  }

  case STATE_PAIRING: {
    // se iese cu OK (dupa ce butonul a fost eliberat) sau dupa 2 minute
    static bool releasedSinceEnter = false;
    if (digitalRead(PIN_BTN_STOP) == HIGH) releasedSinceEnter = true;
    if ((releasedSinceEnter && digitalRead(PIN_BTN_STOP) == LOW &&
         millis() - lastDebounceStop > DEBOUNCE_DELAY) || millis() > pairingUntil) {
      lastDebounceStop = millis();
      releasedSinceEnter = false;
      currentState = STATE_IDLE;
      drawStandbyScreen();
    }
    break;
  }

  case STATE_CONFIRMED:
  case STATE_MISSED:
    if (millis() - stateChangeTime > 4000) {
      clearAllStrips();
      currentState = STATE_IDLE;
      drawStandbyScreen();
    }
    break;

  case STATE_SETTINGS:
    // Ecranul este actualizat in functia handleSettingsNavigation()
    break;
  }
}
