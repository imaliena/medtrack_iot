# Componente și legături

Aici am trecut piesele din cutia finală și pinii la care sunt legate pe ESP32. Pinii sunt aceiași ca în `sketch/sketch.ino`.

## Piese folosite

| Piesa | Buc. | La ce folosește |
|---|---|---|
| ESP32 DevKit (30 pini, USB-C, CH340C) | 1 | placa principală, Wi-Fi și Bluetooth |
| Ecran OLED 1,3" 128x64, I2C (SH1106) | 1 | ora, sertarele de azi, alarma, meniul |
| Modul LED WS2812B | 3 | câte unul pentru fiecare sertar, legate în lanț |
| Senzor reed N/O + magnet | 3 | văd când se deschide fiecare sertar |
| Buton cu 2 pini | 4 | OK, SET, + și - |
| Buzzer pasiv | 1 | soneria |
| Tranzistor BC547 + rezistență 1 kΩ | 1 | comandă buzzerul de la 5V |
| Diodă + condensator 100 µF | 1 | protecție și filtrare pentru buzzer |
| Modul motor de vibrații | 1 | vibrații la alarmă |
| Ceas RTC DS1302 cu baterie | 1 | ține ora și fără curent sau fără internet |
| Plăcuță de test (perfboard) | 2 | pe ele sunt prinse placa și partea de buzzer |
| Fire Dupont | 1 set | legăturile dintre module |

Cutia se alimentează prin cablul USB-C al plăcii.

## Pini ESP32

| Componenta | Pin ESP32 | Observații |
|---|---|---|
| OLED SDA | GPIO 21 | VCC la 3V3, GND la GND |
| OLED SCL | GPIO 22 | |
| LED-uri WS2812B (DIN) | GPIO 18 | 5V și GND; primul LED e sertarul de sus |
| Buzzer | GPIO 25 | prin 1 kΩ în baza BC547, buzzerul pe 5V |
| Motor vibrații (IN) | GPIO 27 | |
| Reed sertar 1 (sus) | GPIO 4 | celălalt pin la GND |
| Reed sertar 2 (mijloc) | GPIO 16 | celălalt pin la GND |
| Reed sertar 3 (jos) | GPIO 17 | celălalt pin la GND |
| Buton OK | GPIO 14 | celălalt pin la GND |
| Buton SET | GPIO 32 | celălalt pin la GND |
| Buton + | GPIO 33 | celălalt pin la GND |
| Buton - | GPIO 26 | celălalt pin la GND |
| DS1302 CLK | GPIO 19 | VCC la 3V3 |
| DS1302 DAT | GPIO 23 | |
| DS1302 RST | GPIO 13 | |

Reed-urile și butoanele nu au polaritate și nu au nevoie de rezistențe, folosesc `INPUT_PULLUP` din ESP32. GND-urile de la butoane merg într-un punct comun legat la GND-ul plăcii.

Culorile sertarelor: verde sus, galben la mijloc, albastru jos. Roșu pe toate când o doză e omisă, verde pe toate când e confirmată.
