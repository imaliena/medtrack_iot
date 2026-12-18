# Smart Pillbox pe Wokwi

Firmware-ul cutiei e în `sketch/sketch.ino`. Merge și pe placa reală, și în simulatorul Wokwi. Cutia sună singură la ora fiecărui sertar, chiar și fără internet, iar când are Wi-Fi trimite tot prin MQTT.

Piesele și pinii sunt în [componente_hardware.md](./componente_hardware.md).

## Rulare pe Wokwi

1. Deschide https://wokwi.com/projects/new/esp32
2. Pune conținutul din `diagram.json` în tab-ul `diagram.json`.
3. Pune conținutul din `sketch/sketch.ino` în tab-ul `sketch.ino`.
4. Adaugă un fișier nou `secrets.h`, copiat din `sketch/secrets.example.h`, cu datele tale.
5. Adaugă bibliotecile din `libraries.txt`.
6. În `sketch.ino` schimbă la început:
   - `ENABLE_BLE 0` (Wokwi nu are Bluetooth)
   - `WOKWI_SIM 1` (senzorii reed sunt butoane)
   - `USE_RTC_DS1302 0` (Wokwi nu are DS1302)
   - `USE_SH1106_OLED 0` (în Wokwi ecranul e SSD1306)
   - `USE_POWER_SWITCH 1`, dacă vrei comutatorul ON/OFF din simulare
7. Start.

În simulare, sertarele sunt cele 3 butoane „Reed”: apăsat înseamnă sertar deschis.

Pentru placa reală lași valorile cum sunt în fișier și alegi la Partition Scheme „Huge APP (3MB No OTA)”, altfel nu încape cu Bluetooth.

## Ce apare pe ecran

- Ziua (06:00 - 22:00): data, ora mare și 3 căsuțe cu ora fiecărui sertar. Sub oră: pastila = doza de azi nu e luată încă, căsuța plină cu bifă = luată, liniuța = sertarul nu are doză azi.
- Noaptea (22:00 - 06:00): doar ora mare și următoarea doză, cu lumina mai slabă (se alege din aplicație).
- Sus în dreapta: norul = conectat la MQTT, semnalul = conectat la Wi-Fi. Apar tăiate când nu e legătură.

Textele de pe ecran sunt fără diacritice, fontul nu le are.

## Alarma

La ora sertarului apare „! ORA MEDICAMENT !” și „DESCHIDE SERTAR n”, cu medicamentele din el și timpul rămas. Se aprinde LED-ul sertarului, sună buzzerul și pornește vibrația.

Se oprește dacă:
- deschizi sertarul corect,
- apeși OK pe cutie,
- apeși „Am luat” în aplicație.

Atunci apare „DOZA CONFIRMATA”, LED-urile se fac verzi și se trimite `TAKEN` pe MQTT. Dacă trece timpul fără confirmare apare „ATENTIE: OMIS!”, LED-urile se fac roșii, se trimite `MISSED` și aparținătorul e anunțat.

## Butoane

- SET: intră în meniu și trece mai departe: ora ceasului, minutul, apoi ora și minutul fiecărui sertar (minutele din 5 în 5).
- \+ / -: schimbă valoarea.
- OK: oprește alarma; în meniu salvează și iese.
- OK ținut 3 secunde: asociere cu aplicația (cod QR și cod din 4 cifre, valabil 2 minute).
- SET și - ținute 5 secunde: deblochează meniul pentru 10 minute, dacă a fost blocat din aplicație.

Orele schimbate din meniu ajung și în aplicație.

## Asociere și MQTT

Fiecare cutie are un ID din adresa MAC, de forma `PB-XXXXXX`, afișat la pornire în Serial Monitor. Topicurile sunt `upt/iot/pillbox/<ID>/...` (status, events, schedule, cmd/...).

Asocierea se face din aplicație, din pagina Cutie: cu codul QR, prin Bluetooth (aplicația trimite și rețeaua Wi-Fi, care rămâne salvată pe cutie) sau prin Wi-Fi, cu codul din 4 cifre.

Parolele stau doar în `secrets.h`, care nu se urcă pe GitHub.
