<?php

namespace App\Http\Controllers;

use App\Models\PatientProfile;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

/**
 * Reguli de acces aparținător / pacient, comune tuturor controllerelor API.
 *
 *  - aparținătorul (owner) = patient_profiles.user_id: poate face orice pe profil;
 *  - pacientul legat       = patient_profiles.patient_user_id: vede profilul, confirmă dozele
 *    și modifică doar ce îi permite aparținătorul (permissions: meds / alarms / stock).
 */
abstract class Controller
{
    public const PERMS = ['meds', 'alarms', 'stock'];

    /** Coloanele/tabelele noi se creează singure la prima cerere (hosting fără „php artisan migrate”). */
    protected function ensureCareSchema(): void
    {
        static $done = false;
        if ($done) return;
        $done = true;
        if (!Schema::hasColumn('patient_profiles', 'patient_user_id')) {
            Schema::table('patient_profiles', function (Blueprint $t) {
                $t->unsignedBigInteger('patient_user_id')->nullable()->index();
            });
        }
        if (!Schema::hasColumn('patient_profiles', 'permissions')) {
            Schema::table('patient_profiles', function (Blueprint $t) {
                $t->json('permissions')->nullable();
            });
        }
        if (!Schema::hasColumn('patient_profiles', 'invite_code')) {
            Schema::table('patient_profiles', function (Blueprint $t) {
                $t->string('invite_code', 10)->nullable()->index();
                $t->timestamp('invite_expires_at')->nullable();
            });
        }
        // conturi de pacient cu telefon + PIN (create de aparținător)
        if (!Schema::hasColumn('users', 'phone')) {
            Schema::table('users', function (Blueprint $t) {
                $t->string('phone', 30)->nullable();
            });
        }
        if (!Schema::hasColumn('users', 'pin_login')) {
            Schema::table('users', function (Blueprint $t) {
                $t->boolean('pin_login')->default(false);
                $t->unsignedTinyInteger('pin_failed')->default(0);
                $t->timestamp('pin_locked_until')->nullable();
            });
        }
        if (!Schema::hasColumn('patient_profiles', 'box_id')) {
            Schema::table('patient_profiles', function (Blueprint $t) {
                $t->string('box_id', 20)->nullable();
            });
        }
        // setările cutiei fizice: lumină noaptea, volum, sonerie, vibrație, beculeț ESP
        if (!Schema::hasColumn('patient_profiles', 'box_settings')) {
            Schema::table('patient_profiles', function (Blueprint $t) {
                $t->json('box_settings')->nullable();
            });
        }
    }

    /** Setările cutiei, cu valorile implicite pentru ce nu a fost ales încă. */
    protected function boxSettingsOf(PatientProfile $profile): array
    {
        $raw = $profile->box_settings ?? null;
        $s = is_array($raw) ? $raw : (json_decode((string) $raw, true) ?: []);
        // valorile vechi (trepte 1–4 / 1–3, fără „pct”) ar însemna acum 1–4%: le ignorăm
        if (empty($s['pct'])) unset($s['night'], $s['volume']);
        return [
            'night' => max(1, min(100, (int) ($s['night'] ?? 10))),    // lumina ecranului noaptea, în % (100 = ca ziua)
            'volume' => max(1, min(100, (int) ($s['volume'] ?? 100))), // volumul soneriei, în %
            'sound' => !array_key_exists('sound', $s) || !empty($s['sound']), // false = doar luminițe
            'vibration' => !array_key_exists('vibration', $s) || !empty($s['vibration']),
            'led' => !array_key_exists('led', $s) || !empty($s['led']), // beculețul albastru de pe ESP
        ];
    }

    /** Istoricul stocului: fiecare modificare (rețetă, sertar, doză, corecție) e o linie. */
    protected function ensureStockTable(): void
    {
        static $done = false;
        if ($done) return;
        $done = true;
        if (!Schema::hasTable('stock_movements')) {
            Schema::create('stock_movements', function (Blueprint $t) {
                $t->id();
                $t->unsignedBigInteger('medication_id')->index();
                $t->string('type', 20); // initial | pharmacy | drawer | dose | adjust
                $t->decimal('delta_home', 10, 2)->default(0);   // modificare stoc total (acasă)
                $t->decimal('delta_drawer', 10, 2)->default(0); // modificare stoc în sertar
                $t->decimal('home_after', 10, 2)->default(0);
                $t->decimal('drawer_after', 10, 2)->default(0);
                $t->string('note', 255)->nullable();
                $t->unsignedBigInteger('user_id')->nullable();
                $t->timestamps();
            });
        }
    }

    /** Înregistrează o mișcare de stoc (după ce medicamentul a fost salvat). */
    protected function logStock($med, string $type, float $dHome, float $dDrawer, ?string $note, $userId): void
    {
        if (abs($dHome) < 0.0001 && abs($dDrawer) < 0.0001 && $type !== 'initial') return;
        \Illuminate\Support\Facades\DB::table('stock_movements')->insert([
            'medication_id' => $med->id,
            'type' => $type,
            'delta_home' => $dHome,
            'delta_drawer' => $dDrawer,
            'home_after' => (float) ($med->stock_current ?? 0),
            'drawer_after' => (float) ($med->drawer_stock ?? 0),
            'note' => $note,
            'user_id' => $userId,
            'created_at' => now(),
            'updated_at' => now(),
        ]);
    }

    /* =====================================================================
     * MODELUL v2: „sertarul e alarma”
     *  - profile_drawers: 3 sertare per pacient, fiecare cu oră, zile, pornit/oprit
     *  - medication_slots: în ce sertare se pune un medicament (aceeași doză în fiecare)
     *  - stoc pe două locuri: stock_current = ACASĂ, drawer_stock = ÎN CUTIA MedTrack
     *  - prescriptions: rețetele ridicate (perioada se calculează automat)
     *  - scheduled_doses.slot + dose_date: o doză = un sertar într-o zi
     * ===================================================================== */

    protected const DRAWER_DEFAULTS = [
        1 => ['Dimineață', '08:00'],
        2 => ['Prânz', '13:00'],
        3 => ['Seară', '20:00'],
    ];

    /** Data de azi în România (serverul rulează în UTC). */
    protected function today(): string
    {
        return now('Europe/Bucharest')->toDateString();
    }

    protected function ensureV2Schema(): void
    {
        static $done = false;
        if ($done) return;
        $done = true;
        $this->ensureCareSchema();
        $this->ensureStockTable();
        if (!Schema::hasTable('profile_drawers')) {
            Schema::create('profile_drawers', function (Blueprint $t) {
                $t->id();
                $t->unsignedBigInteger('patient_profile_id')->index();
                $t->unsignedTinyInteger('slot');
                $t->string('name', 60);
                $t->string('default_time', 5)->default('08:00');
                $t->boolean('repeat_enabled')->default(true);
                $t->json('days_of_week')->nullable();
                $t->timestamps();
                $t->unique(['patient_profile_id', 'slot']);
            });
        }
        if (!Schema::hasColumn('profile_drawers', 'enabled')) {
            Schema::table('profile_drawers', function (Blueprint $t) {
                $t->boolean('enabled')->default(true);
            });
        }
        if (!Schema::hasTable('medication_slots')) {
            Schema::create('medication_slots', function (Blueprint $t) {
                $t->id();
                $t->unsignedBigInteger('medication_id')->index();
                $t->unsignedTinyInteger('slot');
                $t->unique(['medication_id', 'slot']);
            });
        }
        if (!Schema::hasTable('prescriptions')) {
            Schema::create('prescriptions', function (Blueprint $t) {
                $t->id();
                $t->unsignedBigInteger('medication_id')->index();
                $t->date('picked_at');
                $t->decimal('quantity', 10, 2);
                $t->unsignedInteger('days')->nullable(); // pe câte zile ajunge (calculat)
                $t->date('until')->nullable();           // până când ajunge
                $t->string('note', 255)->nullable();
                $t->unsignedBigInteger('user_id')->nullable();
                $t->timestamps();
            });
        }
        foreach (['compartment' => fn($t) => $t->unsignedTinyInteger('compartment')->nullable(),
                  'drawer_stock' => fn($t) => $t->decimal('drawer_stock', 8, 2)->default(0),
                  'drawer_min_threshold' => fn($t) => $t->decimal('drawer_min_threshold', 8, 2)->default(2),
                  'last_refill_date' => fn($t) => $t->date('last_refill_date')->nullable()] as $col => $def) {
            if (!Schema::hasColumn('medications', $col)) Schema::table('medications', $def);
        }
        if (!Schema::hasColumn('scheduled_doses', 'slot')) {
            Schema::table('scheduled_doses', function (Blueprint $t) {
                $t->unsignedTinyInteger('slot')->nullable();
                $t->date('dose_date')->nullable()->index();
            });
        }
        // ora alarmei pentru care s-a confirmat doza (sertarul mutat la altă oră azi sună din nou)
        if (!Schema::hasColumn('scheduled_doses', 'alarm_time')) {
            Schema::table('scheduled_doses', function (Blueprint $t) {
                $t->string('alarm_time', 5)->nullable();
            });
        }
        if (!Schema::hasColumn('patient_profiles', 'schedule_v2')) {
            Schema::table('patient_profiles', function (Blueprint $t) {
                $t->boolean('schedule_v2')->default(false);
            });
        }
    }

    /** Sertarele pacientului (create la nevoie; preia setările vechi pe utilizator, dacă există). */
    protected function drawersFor(PatientProfile $profile)
    {
        $this->ensureV2Schema();
        $have = DB::table('profile_drawers')->where('patient_profile_id', $profile->id)->pluck('slot')->all();
        $legacy = Schema::hasTable('pillbox_drawers')
            ? DB::table('pillbox_drawers')->where('user_id', $profile->user_id)->get()->keyBy('slot') : collect();
        foreach (self::DRAWER_DEFAULTS as $slot => [$name, $time]) {
            if (in_array($slot, $have)) continue;
            $old = $legacy->get($slot);
            DB::table('profile_drawers')->insert([
                'patient_profile_id' => $profile->id, 'slot' => $slot,
                'name' => $old->name ?? $name, 'default_time' => $old->default_time ?? $time,
                'days_of_week' => $old->days_of_week ?? null, 'enabled' => true,
                'created_at' => now(), 'updated_at' => now(),
            ]);
        }
        return DB::table('profile_drawers')->where('patient_profile_id', $profile->id)->orderBy('slot')->get();
    }

    /** Zilele active ale unui sertar (1 = luni ... 7 = duminică); gol = zilnic. */
    protected function drawerDays($drawer): array
    {
        $d = is_array($drawer->days_of_week) ? $drawer->days_of_week : json_decode((string) $drawer->days_of_week, true);
        return array_values(array_filter(array_map('intval', $d ?: [])));
    }

    /** Câte bucăți ia pe zi (în medie): doza × sertarele active în care e pus, după zilele lor. */
    protected function dailyQty($med, $drawers, array $slots): float
    {
        $perDay = 0.0;
        foreach ($drawers as $d) {
            if (!in_array((int) $d->slot, $slots) || !$d->enabled) continue;
            $days = $this->drawerDays($d);
            $perDay += count($days) ? count($days) / 7 : 1;
        }
        return (float) $med->quantity_per_dose * $perDay;
    }

    protected function slotsOf(int $medId): array
    {
        return DB::table('medication_slots')->where('medication_id', $medId)->orderBy('slot')->pluck('slot')->map(fn($s) => (int) $s)->all();
    }

    /**
     * Mutarea O SINGURĂ DATĂ a datelor vechi în modelul v2, per pacient:
     *  - sertarul medicamentului (compartment) -> medication_slots
     *  - ora sertarului = prima oră a primului medicament din el
     *  - stoc: „total” vechi -> ACASĂ = total − ce era în sertar
     *  - last_refill_date -> prima rețetă din istoric
     */
    protected function migrateV2(PatientProfile $profile): void
    {
        $this->ensureV2Schema();
        if ((int) DB::table('patient_profiles')->where('id', $profile->id)->value('schedule_v2') === 1) return;
        $drawers = $this->drawersFor($profile);
        $meds = DB::table('medications')->where('patient_profile_id', $profile->id)->get();
        $timeForSlot = [];
        foreach ($meds as $m) {
            $slot = (int) ($m->compartment ?: 1);
            DB::table('medication_slots')->insertOrIgnore(['medication_id' => $m->id, 'slot' => $slot]);
            $home = max(0, (float) $m->stock_current - (float) $m->drawer_stock);
            DB::table('medications')->where('id', $m->id)->update(['stock_current' => $home]);
            if ($m->last_refill_date && !DB::table('prescriptions')->where('medication_id', $m->id)->exists()) {
                DB::table('prescriptions')->insert([
                    'medication_id' => $m->id, 'picked_at' => $m->last_refill_date,
                    'quantity' => (float) $m->stock_initial, 'note' => 'Preluat din datele vechi',
                    'created_at' => now(), 'updated_at' => now(),
                ]);
            }
            if (!isset($timeForSlot[$slot])) {
                $times = DB::table('medication_schedules')->where('medication_id', $m->id)->value('times');
                $times = json_decode((string) $times, true) ?: [];
                if ($times) { sort($times); $timeForSlot[$slot] = $times[0]; }
            }
        }
        foreach ($timeForSlot as $slot => $time) {
            DB::table('profile_drawers')->where('patient_profile_id', $profile->id)->where('slot', $slot)
                ->update(['default_time' => substr($time, 0, 5), 'updated_at' => now()]);
        }
        DB::table('patient_profiles')->where('id', $profile->id)->update(['schedule_v2' => true]);
    }

    /** ID-urile profilurilor la care are acces utilizatorul (ca aparținător sau ca pacient). */
    protected function accessibleProfileIds($user)
    {
        $this->ensureCareSchema();
        return PatientProfile::where('user_id', $user->id)
            ->orWhere('patient_user_id', $user->id)
            ->pluck('id');
    }

    /** Profilul cerut (sau, dacă lipsește, primul accesibil); 404 dacă nu are acces. */
    protected function profileFor($user, $profileId = null): PatientProfile
    {
        $ids = $this->accessibleProfileIds($user);
        if ($profileId) {
            abort_unless($ids->contains((int) $profileId), 404, 'Profil inexistent sau fără acces.');
            return PatientProfile::findOrFail($profileId);
        }
        // implicit: primul profil al pacientului legat, altfel primul propriu
        $own = PatientProfile::where('patient_user_id', $user->id)->orderBy('id')->first()
            ?? PatientProfile::where('user_id', $user->id)->orderBy('id')->first();
        abort_unless($own, 404, 'Nu ai niciun profil de pacient.');
        return $own;
    }

    protected function isOwner($user, PatientProfile $profile): bool
    {
        return (int) $profile->user_id === (int) $user->id;
    }

    protected function permissionsOf(PatientProfile $profile): array
    {
        $raw = $profile->permissions;
        $p = is_array($raw) ? $raw : (json_decode((string) $raw, true) ?: []);
        $out = [];
        foreach (self::PERMS as $k) $out[$k] = !empty($p[$k]);
        // meniul și butoanele cutiei (SET / + / −, asociere): permise dacă aparținătorul nu le-a blocat
        $out['box_menu'] = !array_key_exists('box_menu', $p) || !empty($p['box_menu']);
        // cu cutie: alarma sună și pe telefonul pacientului (false = pe telefon doar notificare simplă)
        $out['phone_alarm'] = !array_key_exists('phone_alarm', $p) || !empty($p['phone_alarm']);
        return $out;
    }

    /** Aparținătorul poate orice; pacientul doar ce i s-a permis. */
    protected function can($user, PatientProfile $profile, string $perm): bool
    {
        if ($this->isOwner($user, $profile)) return true;
        return (int) $profile->patient_user_id === (int) $user->id && $this->permissionsOf($profile)[$perm];
    }

    protected function denyUnless(bool $ok, string $perm): void
    {
        $what = ['meds' => 'medicamentele', 'alarms' => 'orele alarmelor', 'stock' => 'stocul'][$perm] ?? $perm;
        abort_unless($ok, 403, "Doar aparținătorul poate modifica $what. Cere-i permisiunea din aplicația lui.");
    }
}
