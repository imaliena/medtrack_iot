// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

// Model pentru secrets.h 
#pragma once

const char *WIFI_SSID = "NUMELE_WIFI";
const char *WIFI_PASS = "PAROLA_WIFI";

// Utilizatorul creat in EMQX Cloud -> Access Control -> Authentication
const char *MQTT_USER = "pillbox";
const char *MQTT_PASS = "PAROLA_MQTT";

// Parola utilizatorului CUTIEI în EMQX (Access Control -> Authentication -> + Add).
// Username-ul este ID-ul cutiei (ex. PB-123456), afisat pe ecran si in Serial la pornire.
// Daca linia lipseste, cutia se conecteaza cu MQTT_USER / MQTT_PASS de mai sus.
#define MQTT_BOX_PASS "PAROLA_CUTIEI"
