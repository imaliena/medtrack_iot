<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Http\Controllers\Api;

use App\Http\Controllers\Controller;
use App\Models\Medication;
use App\Models\PatientProfile;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Str;
use Carbon\Carbon;

/**
 * Doze (model v2): o doză = UN SERTAR într-o ZI.
 * „Am luat” pe sertar confirmă toate medicamentele din el. A doua confirmare
 * pentru același sertar în aceeași zi (telefon + cutie) nu mai scade stocul încă o dată.
 * La doză luată, stocul scade întâi din cutie, apoi de acasă.
 */
class DoseController extends Controller
{
    public function storeAction(Request $request)
    {
        $this->ensureV2Schema(); // înainte de tranzacție (CREATE/ALTER fac commit în MySQL)
        $v = $request->validate([
            'compartment' => 'nullable|integer|min:1|max:3',
            'medication_id' => 'nullable|integer',
            'action' => 'required|in:taken,skipped,postponed,unconfirmed',
            'timestamp' => 'nullable|date',
            'date' => 'nullable|date', // ziua dozei (ex. confirmare venită mai târziu de la cutie)
            'profile_id' => 'nullable|integer',
            'alarm_time' => ['nullable', 'regex:/^\d{1,2}:\d{2}$/'], // ora sertarului la confirmare
        ]);
        $alarmTime = isset($v['alarm_time']) ? sprintf('%02d:%s', ...explode(':', $v['alarm_time'])) : null;
        $user = $request->user();
        $profile = $this->profileFor($user, $v['profile_id'] ?? null);
        $this->migrateV2($profile);
        $slot = isset($v['compartment']) ? (int) $v['compartment'] : null;
        $doseDate = isset($v['date']) ? Carbon::parse($v['date'])->toDateString() : $this->today();
        $at = isset($v['timestamp']) ? Carbon::parse($v['timestamp']) : now();

        $medIds = DB::table('medications')->where('patient_profile_id', $profile->id)->pluck('id');
        if ($slot) {
            $ids = DB::table('medication_slots')->whereIn('medication_id', $medIds)->where('slot', $slot)->pluck('medication_id');
        } elseif (!empty($v['medication_id']) && $medIds->contains((int) $v['medication_id'])) {
            $ids = collect([(int) $v['medication_id']]);
        } else {
            $ids = collect();
        }

        // deja confirmat azi pe acest sertar? (ex. telefonul și cutia au confirmat amândouă)
        if ($v['action'] === 'taken' && $slot && DB::table('scheduled_doses')
                ->whereIn('medication_id', $ids)->where('slot', $slot)
                ->where('dose_date', $doseDate)->where('status', 'taken')
                // altă oră a sertarului azi = altă doză (confirmările vechi, fără oră, se potrivesc cu orice)
                ->when($alarmTime, fn($q) => $q->where(fn($q) => $q->whereNull('alarm_time')->orWhere('alarm_time', $alarmTime)))
                ->exists()) {
            return response()->json(['message' => 'Doza era deja confirmată', 'recorded_count' => 0, 'already' => true]);
        }

        DB::beginTransaction();
        try {
            $count = 0;
            foreach (Medication::whereIn('id', $ids)->get() as $med) {
                DB::table('scheduled_doses')->insert([
                    'uuid' => (string) Str::uuid(),
                    'medication_id' => $med->id,
                    'scheduled_time' => $at,
                    'status' => $v['action'],
                    'action_time' => now(),
                    'action_by' => $user->id,
                    'slot' => $slot,
                    'dose_date' => $doseDate,
                    'alarm_time' => $alarmTime,
                    'created_at' => now(),
                    'updated_at' => now(),
                ]);
                $count++;
                if ($v['action'] === 'taken') {
                    $need = (float) $med->quantity_per_dose;
                    $fromBox = min($need, (float) $med->drawer_stock);
                    $fromHome = min($need - $fromBox, (float) $med->stock_current);
                    $med->drawer_stock = (float) $med->drawer_stock - $fromBox;
                    $med->stock_current = (float) $med->stock_current - $fromHome;
                    $med->save();
                    $this->logStock($med, 'dose', -$fromHome, -$fromBox, 'Doză luată', $user->id);
                }
            }
            DB::commit();
            return response()->json(['message' => 'Acțiune salvată', 'recorded_count' => $count]);
        } catch (\Throwable $e) {
            DB::rollBack();
            report($e); // detaliile merg doar în storage/logs, nu în răspuns
            return response()->json(['message' => 'Eroare la salvarea acțiunii'], 500);
        }
    }

    public function history(Request $request)
    {
        $this->ensureV2Schema();
        $user = $request->user();
        $profileIds = $request->filled('profile_id')
            ? collect([$this->profileFor($user, $request->query('profile_id'))->id])
            : $this->accessibleProfileIds($user);
        $medIds = Medication::whereIn('patient_profile_id', $profileIds)->pluck('id');
        $today = $this->today();
        $since = Carbon::parse($today)->subDays(6)->toDateString();

        $doses = DB::table('scheduled_doses')->whereIn('medication_id', $medIds)
            ->where(function ($q) use ($since) {
                $q->where('dose_date', '>=', $since)->orWhere(fn($q) => $q->whereNull('dose_date')->where('action_time', '>=', $since));
            })
            ->orderByDesc('action_time')->get();
        $dateOf = fn($d) => $d->dose_date ?? substr((string) $d->action_time, 0, 10);

        // aderența pe ultimele 7 zile (pe sertare confirmate / înregistrate)
        $days = [];
        for ($i = 6; $i >= 0; $i--) {
            $date = Carbon::parse($today)->subDays($i)->toDateString();
            $dd = $doses->filter(fn($d) => $dateOf($d) === $date);
            $taken = $dd->where('status', 'taken')->count();
            $total = $dd->count();
            $days[] = ['date' => $date, 'taken' => $taken, 'total' => $total,
                'percent' => $total > 0 ? (int) round($taken / $total * 100) : 0];
        }
        $todayTaken = $doses->filter(fn($d) => $d->status === 'taken' && $dateOf($d) === $today);

        return response()->json([
            'days' => $days,
            'today_taken_slots' => $todayTaken->pluck('slot')->filter()->unique()->map(fn($s) => (int) $s)->values(),
            // sertar + ora alarmei confirmate (null = confirmare veche, fără oră)
            'today_taken' => $todayTaken->filter(fn($d) => $d->slot)->map(fn($d) => ['slot' => (int) $d->slot, 'time' => $d->alarm_time ?? null])
                ->unique(fn($x) => $x['slot'] . '|' . $x['time'])->values(),
            'today_taken_medication_ids' => $todayTaken->pluck('medication_id')->unique()->values(),
            'recent' => $doses->take(30)->map(fn($d) => [
                'id' => $d->id, 'medication_id' => $d->medication_id, 'status' => $d->status,
                'action_time' => $d->action_time ? Carbon::parse($d->action_time)->toIso8601String() : null,
                'slot' => $d->slot, 'dose_date' => $d->dose_date,
            ])->values(),
        ]);
    }
}
