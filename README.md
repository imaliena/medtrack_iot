# MedTrack: cutie inteligentă pentru medicamente

Proiect sincretic, Universitatea Politehnica Timișoara.

MedTrack e o cutie cu trei sertare (dimineață, prânz, seară) legată de o aplicație Android. La ora dozei se aprinde sertarul corect, sună cutia și sună și telefonul. Când deschizi sertarul, doza se bifează singură în aplicație. Un aparținător poate urmări de pe telefonul lui tratamentul unui părinte și primește pe loc confirmările sau dozele ratate.

Cutia comunică prin MQTT (broker EMQX, cu TLS), iar datele stau pe un server Laravel cu bază de date MySQL.

![Cutia MedTrack](poze/cutie.jpg)

![Aplicația MedTrack](poze/aplicatie.jpg)

Pagina de prezentare, cu un demo interactiv al aplicației și al cutiei: https://medtrackapp.aitdigital.ro

## Ce e în repo

| Folder | Ce conține |
|---|---|
| `wokwi/` | firmware-ul ESP32 (`sketch/sketch.ino`), schema pentru simularea Wokwi și lista de componente cu pinii |
| `medtrackapp.aitdigital.ro/android-app/` | aplicația Android (Kotlin, Jetpack Compose) |
| `medtrackapp.aitdigital.ro/medtrackapp.aitdigital.ro/` | serverul (Laravel 11, PHP 8.2), API-ul folosit de aplicație |
| `medtrackapp.aitdigital.ro/landing/` | pagina de prezentare |
| `medtrackapp.aitdigital.ro/medtrack_mysql_schema.sql` | structura bazei de date |

## Cum funcționează pe scurt

- Programul sertarelor se face în aplicație și ajunge pe cutie, unde rămâne salvat. Cutia are și ceas RTC, deci sună la timp și fără internet.
- Senzorii reed din sertare văd când se deschide sertarul și confirmă doza. Se mai poate confirma cu butonul OK de pe cutie sau din aplicație.
- Dacă doza nu e luată la timp, cutia trimite „omis” și aparținătorul e anunțat.
- Comenzile spre cutie (alarmă de test, program, asociere) trec prin server, care verifică întâi dacă ai acces la cutia respectivă. Aplicația doar ascultă pe MQTT.
- Fiecare cutie se loghează la broker cu userul ei și are voie doar la topicurile ei.
- Aplicația merge și fără cutie, ca „Cutie virtuală”: alarmele sună doar pe telefon.

## Componente

ESP32, ecran OLED 1,3", 3 LED-uri WS2812B, 3 senzori reed, 4 butoane, buzzer pasiv cu tranzistor BC547, motor de vibrații și ceas DS1302. Carcasa am proiectat-o special pentru proiect și e printată 3D. Pinii și legăturile sunt în [wokwi/componente_hardware.md](wokwi/componente_hardware.md).

## Parole

Parolele nu sunt în repo. În locul lor sunt fișiere model:
- `wokwi/sketch/secrets.example.h`, care se copiază în `secrets.h` (Wi-Fi și MQTT);
- `.env.example` pentru server;
- pentru aplicație, `MQTT_USER` și `MQTT_PASS` se pun în `android-app/local.properties` sau ca secrete pe GitHub.

Documentația completă a proiectului e predată separat.

## Licență

© 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Codul și numele MedTrack nu pot fi copiate sau folosite fără acordul meu. Detalii în [LICENSE](LICENSE).
