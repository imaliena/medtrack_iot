-- ============================================================
-- MedTrack - structura bazei de date MySQL
-- (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.
-- Importă acest fișier în phpMyAdmin -> baza de date <baza_ta_de_date>
-- ============================================================

SET FOREIGN_KEY_CHECKS = 0;

CREATE TABLE IF NOT EXISTS `users` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `name` VARCHAR(255) NOT NULL,
  `email` VARCHAR(255) NOT NULL,
  `email_verified_at` TIMESTAMP NULL DEFAULT NULL,
  `password` VARCHAR(255) NOT NULL,
  `plan` VARCHAR(255) NOT NULL DEFAULT 'free',
  `remember_token` VARCHAR(100) NULL DEFAULT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `users_email_unique` (`email`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `password_reset_tokens` (
  `email` VARCHAR(255) NOT NULL,
  `token` VARCHAR(255) NOT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`email`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `sessions` (
  `id` VARCHAR(255) NOT NULL,
  `user_id` BIGINT UNSIGNED NULL DEFAULT NULL,
  `ip_address` VARCHAR(45) NULL DEFAULT NULL,
  `user_agent` TEXT NULL,
  `payload` LONGTEXT NOT NULL,
  `last_activity` INT NOT NULL,
  PRIMARY KEY (`id`),
  KEY `sessions_user_id_index` (`user_id`),
  KEY `sessions_last_activity_index` (`last_activity`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `personal_access_tokens` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `tokenable_type` VARCHAR(255) NOT NULL,
  `tokenable_id` BIGINT UNSIGNED NOT NULL,
  `name` TEXT NOT NULL,
  `token` VARCHAR(64) NOT NULL,
  `abilities` TEXT NULL,
  `last_used_at` TIMESTAMP NULL DEFAULT NULL,
  `expires_at` TIMESTAMP NULL DEFAULT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `personal_access_tokens_token_unique` (`token`),
  KEY `personal_access_tokens_tokenable_type_tokenable_id_index` (`tokenable_type`, `tokenable_id`),
  KEY `personal_access_tokens_expires_at_index` (`expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `patient_profiles` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT UNSIGNED NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `relationship` VARCHAR(255) NULL DEFAULT NULL,
  `email` VARCHAR(255) NULL DEFAULT NULL,
  `timezone` VARCHAR(255) NOT NULL DEFAULT 'Europe/Bucharest',
  `dob` DATE NULL DEFAULT NULL,
  `status` ENUM('pending', 'active') NOT NULL DEFAULT 'active',
  `patient_user_id` BIGINT UNSIGNED NULL DEFAULT NULL COMMENT 'Contul pacientului legat (aparținătorul = user_id)',
  `permissions` JSON NULL COMMENT '{"meds":false,"alarms":false,"stock":false} = ce poate modifica pacientul',
  `invite_code` VARCHAR(10) NULL DEFAULT NULL COMMENT 'Cod de invitație pentru pacient (7 zile)',
  `invite_expires_at` TIMESTAMP NULL DEFAULT NULL,
  `box_id` VARCHAR(20) NULL DEFAULT NULL COMMENT 'Cutia Smart Pillbox asociată (ex. PB-A1B2C3)',
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `patient_profiles_user_id_foreign` (`user_id`),
  CONSTRAINT `patient_profiles_user_id_foreign` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `medications` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `patient_profile_id` BIGINT UNSIGNED NOT NULL,
  `name` VARCHAR(255) NOT NULL,
  `form` VARCHAR(255) NOT NULL,
  `strength` VARCHAR(255) NULL DEFAULT NULL,
  `quantity_per_dose` DECIMAL(8,2) NOT NULL,
  `unit` VARCHAR(255) NOT NULL,
  `stock_initial` DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  `stock_current` DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  `stock_min_threshold` DECIMAL(10,2) NOT NULL DEFAULT 5.00,
  `drawer_stock` DECIMAL(8,2) NOT NULL DEFAULT 0.00 COMMENT 'Câte bucăți sunt încărcate acum în sertar',
  `drawer_min_threshold` DECIMAL(8,2) NOT NULL DEFAULT 2.00 COMMENT 'Prag alertă reumplere sertar',
  `last_refill_date` DATE NULL DEFAULT NULL COMMENT 'Data ultimei ridicări de la farmacie/doctor',
  `compartment` TINYINT UNSIGNED NULL DEFAULT NULL COMMENT 'Sertar Smart Pillbox: 1=Sus, 2=Mijloc, 3=Jos',
  `notes` TEXT NULL,
  `image_path` VARCHAR(255) NULL DEFAULT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `medications_patient_profile_id_foreign` (`patient_profile_id`),
  CONSTRAINT `medications_patient_profile_id_foreign` FOREIGN KEY (`patient_profile_id`) REFERENCES `patient_profiles` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `medication_schedules` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `medication_id` BIGINT UNSIGNED NOT NULL,
  `start_date` DATE NOT NULL,
  `end_date` DATE NULL DEFAULT NULL,
  `frequency_type` ENUM('daily', 'specific_days', 'interval', 'as_needed', 'once') NOT NULL DEFAULT 'daily',
  `times` JSON NULL,
  `days_of_week` JSON NULL,
  `interval_days` INT NULL DEFAULT NULL,
  `instructions` TEXT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `medication_schedules_medication_id_foreign` (`medication_id`),
  CONSTRAINT `medication_schedules_medication_id_foreign` FOREIGN KEY (`medication_id`) REFERENCES `medications` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `scheduled_doses` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `uuid` CHAR(36) NOT NULL,
  `medication_id` BIGINT UNSIGNED NOT NULL,
  `scheduled_time` DATETIME NOT NULL,
  `status` ENUM('pending', 'taken', 'skipped', 'postponed', 'unconfirmed') NOT NULL DEFAULT 'pending',
  `action_time` DATETIME NULL DEFAULT NULL,
  `action_by` BIGINT UNSIGNED NULL DEFAULT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `scheduled_doses_uuid_unique` (`uuid`),
  KEY `scheduled_doses_medication_id_foreign` (`medication_id`),
  KEY `scheduled_doses_action_by_foreign` (`action_by`),
  CONSTRAINT `scheduled_doses_medication_id_foreign` FOREIGN KEY (`medication_id`) REFERENCES `medications` (`id`) ON DELETE CASCADE,
  CONSTRAINT `scheduled_doses_action_by_foreign` FOREIGN KEY (`action_by`) REFERENCES `users` (`id`) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `device_tokens` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT UNSIGNED NOT NULL,
  `device_id` VARCHAR(255) NULL DEFAULT NULL,
  `platform` VARCHAR(255) NOT NULL,
  `token` VARCHAR(255) NOT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `device_tokens_user_id_foreign` (`user_id`),
  CONSTRAINT `device_tokens_user_id_foreign` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `pillbox_drawers` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `user_id` BIGINT UNSIGNED NOT NULL,
  `slot` TINYINT UNSIGNED NOT NULL COMMENT '1, 2 sau 3',
  `name` VARCHAR(60) NOT NULL,
  `default_time` VARCHAR(5) NOT NULL DEFAULT '08:00',
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `pillbox_drawers_user_slot_unique` (`user_id`, `slot`),
  CONSTRAINT `pillbox_drawers_user_id_foreign` FOREIGN KEY (`user_id`) REFERENCES `users` (`id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

SET FOREIGN_KEY_CHECKS = 1;

-- Sertarele cutiei = cele 3 alarme ale zilei (nume, oră, zile, pornit), separat pentru fiecare pacient (înlocuiește pillbox_drawers, care e per utilizator)
CREATE TABLE IF NOT EXISTS `profile_drawers` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `patient_profile_id` BIGINT UNSIGNED NOT NULL,
  `slot` TINYINT UNSIGNED NOT NULL COMMENT '1, 2 sau 3',
  `name` VARCHAR(60) NOT NULL,
  `default_time` VARCHAR(5) NOT NULL DEFAULT '08:00',
  `repeat_enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `days_of_week` JSON NULL COMMENT '[1..7] (1 = Luni); gol = zilnic',
  `enabled` TINYINT(1) NOT NULL DEFAULT 1 COMMENT 'Alarma sertarului pornită / oprită',
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  UNIQUE KEY `profile_drawers_profile_slot_unique` (`patient_profile_id`, `slot`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Istoricul stocului: rețete ridicate, pastile puse în cutie, doze luate, corecții
CREATE TABLE IF NOT EXISTS `stock_movements` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `medication_id` BIGINT UNSIGNED NOT NULL,
  `type` VARCHAR(20) NOT NULL COMMENT 'initial | pharmacy | box | dose | adjust',
  `delta_home` DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT 'Modificare stoc ACASĂ',
  `delta_drawer` DECIMAL(10,2) NOT NULL DEFAULT 0.00 COMMENT 'Modificare stoc ÎN CUTIE',
  `home_after` DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  `drawer_after` DECIMAL(10,2) NOT NULL DEFAULT 0.00,
  `note` VARCHAR(255) NULL DEFAULT NULL,
  `user_id` BIGINT UNSIGNED NULL DEFAULT NULL COMMENT 'Cine a făcut modificarea',
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `stock_movements_medication_id_index` (`medication_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- În ce sertare (momente ale zilei) se ia fiecare medicament; doza e aceeași în fiecare
CREATE TABLE IF NOT EXISTS `medication_slots` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `medication_id` BIGINT UNSIGNED NOT NULL,
  `slot` TINYINT UNSIGNED NOT NULL COMMENT '1, 2 sau 3',
  PRIMARY KEY (`id`),
  KEY `medication_slots_medication_id_index` (`medication_id`),
  UNIQUE KEY `medication_slots_medication_id_slot_unique` (`medication_id`, `slot`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Rețete ridicate de la farmacie: perioada se calculează din doza zilnică
CREATE TABLE IF NOT EXISTS `prescriptions` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `medication_id` BIGINT UNSIGNED NOT NULL,
  `picked_at` DATE NOT NULL,
  `quantity` DECIMAL(10,2) NOT NULL,
  `days` INT UNSIGNED NULL DEFAULT NULL COMMENT 'Pe câte zile ajunge (calculat)',
  `until` DATE NULL DEFAULT NULL COMMENT 'Până când ajunge (calculat)',
  `note` VARCHAR(255) NULL DEFAULT NULL,
  `user_id` BIGINT UNSIGNED NULL DEFAULT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `prescriptions_medication_id_index` (`medication_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Alarme suplimentare: sună DOAR pe telefon (ex. un tratament scurt cât ești răcit), fără cutie și fără stoc
CREATE TABLE IF NOT EXISTS `extra_alarms` (
  `id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `patient_profile_id` BIGINT UNSIGNED NOT NULL,
  `label` VARCHAR(80) NOT NULL COMMENT 'Ce ia, ex. Nurofen 1 pastilă',
  `time` VARCHAR(5) NOT NULL COMMENT 'HH:MM',
  `days_of_week` JSON NULL COMMENT '[1..7]; gol = zilnic',
  `until` DATE NULL DEFAULT NULL COMMENT 'Ultima zi în care sună; gol = fără sfârșit',
  `enabled` TINYINT(1) NOT NULL DEFAULT 1,
  `user_id` BIGINT UNSIGNED NULL DEFAULT NULL,
  `created_at` TIMESTAMP NULL DEFAULT NULL,
  `updated_at` TIMESTAMP NULL DEFAULT NULL,
  PRIMARY KEY (`id`),
  KEY `extra_alarms_patient_profile_id_index` (`patient_profile_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

-- Coloane adăugate automat de server (Controller::ensureV2Schema) pe baze existente:
--   medications:      compartment, drawer_stock (ÎN CUTIE), drawer_min_threshold, last_refill_date
--                     (stock_current = ACASĂ)
--   scheduled_doses:  slot (sertarul), dose_date (ziua dozei)
--   patient_profiles: schedule_v2 (datele vechi au fost mutate pe modelul cu sertare)
