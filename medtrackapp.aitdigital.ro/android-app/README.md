# MedTrack – aplicația Android (Kotlin)

Aplicație nativă Kotlin + Jetpack Compose pentru cutia de medicamente **Smart Pillbox (ESP32)**.
Înlocuiește vechea aplicație React Native / Expo, cu aceleași funcționalități.

## Cum o rulezi
0. Utilizatorul și parola MQTT nu sunt în cod. Pune-le în `local.properties` (exclus din git):
   `MQTT_USER=pillbox` și `MQTT_PASS=...`. Pentru build-ul de pe GitHub, adaugă-le ca
   secrete: **Settings → Secrets and variables → Actions** (`MQTT_USER`, `MQTT_PASS`).
1. Deschide folderul `android-app` în **Android Studio** (Ladybug sau mai nou, JDK 17).
2. Așteaptă sincronizarea Gradle, apoi **Run ▶** pe telefon sau emulator (Android 8.0+).

## Structură (17 fișiere Kotlin)
```
app/src/main/java/ro/aitdigital/medtrack/
├── MainActivity.kt        pornire aplicație, navigare, permisiuni
├── AppViewModel.kt        toată logica: cont, medicamente, alarme, sertare, stoc
├── data/
│   ├── Api.kt             modele + Retrofit → https://medtrackapp.aitdigital.ro/api (Laravel + MySQL)
│   └── Repository.kt      Room (SQLite local: coadă offline + cache) și preferințe
├── iot/
│   ├── BoxBle.kt          Bluetooth (BLE): găsește cutia, citește ID-ul, îi trimite Wi-Fi-ul
│   └── Pillbox.kt         MQTT (broker privat EMQX Serverless, TLS) ↔ ESP32: alarmă sertar, stop, sincronizare oră, evenimente
├── care/
│   └── Care.kt            aparținător: notificări instant (MQTT, serviciu) + verificare la 15 min
├── alarm/
│   ├── Alarms.kt          AlarmManager (alarme exacte), notificări, pornire după restart
│   └── AlarmActivity.kt   ecranul de alarmă peste lockscreen (sunet în buclă + vibrații)
└── ui/
    ├── Theme.kt           paleta MedTrack (teal + OLED), carduri, butoane, câmpuri, dialoguri
    ├── Graphics.kt        capsula 3D, inelul de progres, graficul pe 7 zile, desenul cutiei
    ├── TimeWheel.kt       selector de oră cu roți (derulare) + tastare
    ├── CareUi.kt          comutator de pacienți, Cont → Pacienți, cod de invitație, permisiuni
    ├── PairScreen.kt      asocierea cutiei: cod QR, Bluetooth sau Wi-Fi
    ├── AuthScreens.kt     autentificare, înregistrare, profil pacient
    ├── HomeScreen.kt      tab-uri: Azi · Cutie · Stoc · Alarme · Cont
    └── EditScreens.kt     adaugă/editează medicament și alarmă
```

## Bazele de date
- **Server (MySQL, prin Laravel)** – utilizatori, profiluri, medicamente, programări, doze luate, sertare.
  Schema completă: `../medtrack_mysql_schema.sql`. Aplicația folosește exact aceleași endpoint-uri ca înainte.
- **Local (Room / SQLite `medtrack.db`)**
  - `pending_actions` – dozele confirmate fără internet; se trimit automat când revine conexiunea.
  - `cached_medications` – ultima listă de medicamente (afișare offline + reprogramarea alarmelor după restart).

## IoT – topicuri MQTT (identice cu `wokwi/sketch/sketch.ino`)
| Topic | Direcție | Conținut |
|---|---|---|
| `upt/iot/pillbox/cmd/alarm` | App → ESP32 | `{"compartment":1,"medName":"…","dosage":"…","timeoutSec":60}` |
| `upt/iot/pillbox/cmd/stop`  | App → ESP32 | `STOP` |
| `upt/iot/pillbox/cmd/time`  | App → ESP32 | `{"hour":..,"minute":..,"second":..,"day":..,"month":..,"year":..}` |
| `upt/iot/pillbox/events`    | ESP32 → App | `ALARM_STARTED` / `TAKEN` / `MISSED` |
| `upt/iot/pillbox/status`    | ESP32 → App | `{"status":"online"}` |

Când sertarul e deschis pe cutie (`TAKEN`), aplicația salvează automat doza în MySQL și scade stocul.

## Asocierea cutiei cu aplicația (3 moduri)
Fiecare cutie are un ID unic din adresa MAC (ex. `PB-A1B2C3`), iar topicurile MQTT sunt separate
pe cutie: `upt/iot/pillbox/<ID>/...`. Din tab-ul **Cutie → Asociază**:

| Mod | Cum funcționează |
|---|---|
| **Cod QR** | Pe cutie ții apăsat **OK 3 secunde** → apare un QR (`medtrack:<ID>:<cod>`); aplicația îl scanează. |
| **Bluetooth** | Aplicația găsește cutia (BLE), citește ID-ul și îi trimite **numele și parola Wi-Fi**; cutia le salvează. |
| **Wi-Fi** | Cutia e deja online; aplicația o găsește (`discover/req` → `discover/resp`), cutia afișează un **cod din 4 cifre**, îl scrii în aplicație. |

Cutia asociată e ținută minte pe telefon.

## Aparținător și pacient
- **Aparținătorul** creează profilul pacientului („Pentru altcineva”), adaugă medicamentele și orele,
  apoi din **Cont → Pacienți → Cod de invitație** primește un cod de 6 cifre (valabil 7 zile).
- **Varianta simplă (recomandată):** aparținătorul îi creează pacientului contul din **Cont → Pacienți →
  „Creează cont pacient”**: pune numărul de telefon, iar aplicația generează un **PIN de 4 cifre**.
  Pacientul intră cu **„Sunt pacient” → telefon + PIN** (fără email, fără SMS). PIN uitat → „PIN nou”.
  După 5 PIN-uri greșite contul se blochează 15 minute.
- **Dacă pacientul are deja cont cu email:** aparținătorul îi dă un cod de invitație, iar pacientul alege
  **„Am un cod de la aparținătorul meu”**; contul i se leagă de profil.
- Pacientul primește alarmele și confirmă dozele. Poate modifica medicamentele, orele sau stocul doar
  dacă aparținătorul îi permite (comutatoare în Cont → Pacienți). Serverul verifică aceleași reguli.
- **Notificări pentru aparținător, fără Firebase:** pacientul publică fiecare confirmare pe MQTT
  (`medtrack/profile/<id>/dose`), iar aplicația aparținătorului le primește instant printr-un serviciu
  în fundal (notificare permanentă „MedTrack urmărește pacienții”). Evenimentele cutiei pacientului
  (TAKEN / MISSED) ajung și ele direct. La 15 minute, o verificare pe server anunță și dozele
  **neluate** la 30 de minute după ora programată.
- Un aparținător poate avea mai mulți pacienți (comutator sus în aplicație).
