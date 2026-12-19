<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Http\Controllers\Api;

use App\Http\Controllers\Controller;
use App\Models\Medication;
use App\Models\MedicationSchedule;
use App\Models\PatientProfile;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;

/**
 * Medicamente (model v2):
 *  - un medicament e pus în unul sau mai multe sertare (slots); ora vine de la sertar;
 *  - stocul e pe două locuri: ACASĂ (stock_current) și ÎN CUTIE (drawer_stock);
 *  - rețetele ridicate se adaugă acasă; perioada lor se calculează din doza zilnică;
 *  - „Pune în cutie” mută pastile de acasă în cutia MedTrack;
 *  - fiecare mișcare de stoc apare în istoric.
 */
class MedicationController extends Controller
{
    /** Medicamentul accesibil utilizatorului + profilul lui (404 dacă nu are acces). */
    private function medFor($user, $id): array
    {
        $this->ensureV2Schema();
        $med = Medication::whereIn('patient_profile_id', $this->accessibleProfileIds($user))->findOrFail($id);
        return [$med, PatientProfile::findOrFail($med->patient_profile_id)];
    }

    /** JSON-ul medicamentului, cu sertarele în care e pus. */
    private function present(Medication $med, ?array $slots = null): array
    {
        $a = $med->toArray();
        $a['slots'] = $slots ?? $this->slotsOf($med->id);
        $a['compartment'] = $a['slots'][0] ?? null; // compatibil cu aplicațiile vechi
        return $a;
    }

    private function saveSlots(Medication $med, array $slots): void
    {
        $slots = array_values(array_unique(array_filter(array_map('intval', $slots), fn($s) => $s >= 1 && $s <= 3)));
        DB::table('medication_slots')->where('medication_id', $med->id)->delete();
        foreach ($slots as $s) DB::table('medication_slots')->insert(['medication_id' => $med->id, 'slot' => $s]);
        $med->compartment = $slots[0] ?? null;
        $med->save();
    }

    public function index(Request $request)
    {
        $user = $request->user();
        $this->ensureV2Schema();
        $profileIds = $request->filled('profile_id')
            ? [$this->profileFor($user, $request->query('profile_id'))->id]
            : $this->accessibleProfileIds($user)->all();
        foreach ($profileIds as $pid) $this->migrateV2(PatientProfile::find($pid));

        $meds = Medication::whereIn('patient_profile_id', $profileIds)->with('schedule')->get();
        $slots = DB::table('medication_slots')->whereIn('medication_id', $meds->pluck('id'))->orderBy('slot')->get()
            ->groupBy('medication_id');
        return response()->json($meds->map(fn($m) => $this->present($m,
            ($slots[$m->id] ?? collect())->pluck('slot')->map(fn($s) => (int) $s)->all()))->values());
    }

    public function show(Request $request, $id)
    {
        [$med] = $this->medFor($request->user(), $id);
        return response()->json($this->present($med));
    }

    public function store(Request $request)
    {
        $this->ensureV2Schema();
        $v = $request->validate([
            'patient_profile_id' => 'required|integer',
            'name' => 'required|string|max:255',
            'form' => 'required|string',
            'strength' => 'nullable|string',
            'quantity_per_dose' => 'required|numeric|min:0.01',
            'unit' => 'required|string',
            'stock_home' => 'nullable|numeric|min:0',
            'stock_box' => 'nullable|numeric|min:0',
            // compatibil cu aplicațiile vechi
            'stock_initial' => 'nullable|numeric|min:0',
            'drawer_stock' => 'nullable|numeric|min:0',
            'stock_min_threshold' => 'nullable|numeric|min:0',
            'drawer_min_threshold' => 'nullable|numeric|min:0',
            'slots' => 'nullable|array',
            'slots.*' => 'integer|min:1|max:3',
            'compartment' => 'nullable|integer|min:1|max:3',
            'notes' => 'nullable|string',
        ]);
        $user = $request->user();
        $profile = $this->profileFor($user, $v['patient_profile_id']);
        $this->denyUnless($this->can($user, $profile, 'meds'), 'meds');
        $this->migrateV2($profile);

        $home = (float) ($v['stock_home'] ?? $v['stock_initial'] ?? 0);
        $box = (float) ($v['stock_box'] ?? $v['drawer_stock'] ?? 0);
        $slots = $v['slots'] ?? (isset($v['compartment']) ? [$v['compartment']] : [1]);

        DB::beginTransaction();
        try {
            $med = Medication::create([
                'patient_profile_id' => $profile->id,
                'name' => $v['name'],
                'form' => $v['form'],
                'strength' => $v['strength'] ?? null,
                'quantity_per_dose' => $v['quantity_per_dose'],
                'unit' => $v['unit'],
                'stock_initial' => $home + $box,
                'stock_current' => $home,
                'stock_min_threshold' => $v['stock_min_threshold'] ?? 5,
                'drawer_stock' => $box,
                'drawer_min_threshold' => $v['drawer_min_threshold'] ?? 2,
                'notes' => $v['notes'] ?? null,
            ]);
            // programul vechi (per medicament) nu mai e folosit, dar tabelul îl cere unele rapoarte
            MedicationSchedule::create([
                'medication_id' => $med->id, 'start_date' => now()->toDateString(),
                'frequency_type' => 'daily', 'times' => [],
            ]);
            $this->saveSlots($med, $slots);
            $this->logStock($med, 'initial', $home, $box, 'Medicament adăugat', $user->id);
            DB::commit();
        } catch (\Throwable $e) {
            DB::rollBack();
            report($e); // detaliile merg doar în storage/logs
            return response()->json(['message' => 'Eroare la adăugarea medicamentului'], 500);
        }
        return response()->json(['message' => 'Medicament adăugat', 'medication' => $this->present($med->fresh())], 201);
    }

    /** Editare: nume, doză, sertare, praguri. Stocul se schimbă prin rețetă / cutie / corecție. */
    public function update(Request $request, $id)
    {
        $user = $request->user();
        [$med, $profile] = $this->medFor($user, $id);
        $v = $request->validate([
            'name' => 'sometimes|required|string|max:255',
            'form' => 'sometimes|required|string',
            'strength' => 'nullable|string',
            'quantity_per_dose' => 'sometimes|required|numeric|min:0.01',
            'unit' => 'sometimes|required|string',
            'stock_min_threshold' => 'nullable|numeric|min:0',
            'drawer_min_threshold' => 'nullable|numeric|min:0',
            'slots' => 'sometimes|array',
            'slots.*' => 'integer|min:1|max:3',
            'notes' => 'nullable|string',
        ]);
        $this->denyUnless($this->can($user, $profile, 'meds'), 'meds');
        $med->fill(collect($v)->except('slots')->all());
        $med->save();
        if (array_key_exists('slots', $v)) $this->saveSlots($med, $v['slots']);
        return response()->json(['message' => 'Medicament actualizat', 'medication' => $this->present($med->fresh())]);
    }

    public function destroy(Request $request, $id)
    {
        $user = $request->user();
        [$med, $profile] = $this->medFor($user, $id);
        $this->denyUnless($this->can($user, $profile, 'meds'), 'meds');
        foreach (['medication_slots', 'stock_movements', 'prescriptions'] as $t) {
            DB::table($t)->where('medication_id', $med->id)->delete();
        }
        $med->delete();
        return response()->json(['message' => 'Medicament șters']);
    }

    /**
     * Medicamentul trece la alt pacient (ex. adăugat din greșeală la profilul propriu):
     *  - mode = move: se mută cu tot (stoc, rețete, istoric);
     *  - mode = copy: se creează o copie (nume, doză, sertare) cu stocul 0.
     */
    public function transfer(Request $request, $id)
    {
        $user = $request->user();
        [$med, $from] = $this->medFor($user, $id);
        $v = $request->validate([
            'profile_id' => 'required|integer',
            'mode' => 'required|in:move,copy',
        ]);
        $to = $this->profileFor($user, $v['profile_id']);
        abort_if((int) $to->id === (int) $from->id, 422, 'Medicamentul e deja la acest pacient.');
        $this->denyUnless($this->can($user, $to, 'meds'), 'meds');
        if ($v['mode'] === 'move') $this->denyUnless($this->can($user, $from, 'meds'), 'meds');
        $this->migrateV2($to);
        $slots = $this->slotsOf($med->id);

        if ($v['mode'] === 'move') {
            $med->patient_profile_id = $to->id;
            $med->save();
            $this->logStock($med, 'adjust', 0, 0, 'Mutat de la ' . $from->name, $user->id);
            return response()->json(['message' => 'Medicament mutat', 'medication' => $this->present($med->fresh())]);
        }

        DB::beginTransaction();
        try {
            $copy = Medication::create([
                'patient_profile_id' => $to->id,
                'name' => $med->name,
                'form' => $med->form,
                'strength' => $med->strength,
                'quantity_per_dose' => $med->quantity_per_dose,
                'unit' => $med->unit,
                'stock_initial' => 0,
                'stock_current' => 0,
                'stock_min_threshold' => $med->stock_min_threshold ?? 5,
                'drawer_stock' => 0,
                'drawer_min_threshold' => $med->drawer_min_threshold ?? 2,
                'notes' => $med->notes,
            ]);
            MedicationSchedule::create([
                'medication_id' => $copy->id, 'start_date' => now()->toDateString(),
                'frequency_type' => 'daily', 'times' => [],
            ]);
            $this->saveSlots($copy, $slots ?: [1]);
            $this->logStock($copy, 'initial', 0, 0, 'Copiat de la ' . $from->name, $user->id);
            DB::commit();
        } catch (\Throwable $e) {
            DB::rollBack();
            report($e); // detaliile merg doar în storage/logs
            return response()->json(['message' => 'Nu s-a putut copia medicamentul'], 500);
        }
        return response()->json(['message' => 'Medicament copiat', 'medication' => $this->present($copy->fresh())], 201);
    }

    /** Rețetă ridicată: se adaugă ACASĂ; perioada (zile, până când) se calculează din doza zilnică. */
    public function prescription(Request $request, $id)
    {
        $user = $request->user();
        [$med, $profile] = $this->medFor($user, $id);
        $this->denyUnless($this->can($user, $profile, 'stock'), 'stock');
        $v = $request->validate([
            'quantity' => 'required|numeric|min:0.5',
            'date' => 'nullable|date',
            'note' => 'nullable|string|max:200',
        ]);
        $date = isset($v['date']) ? \Carbon\Carbon::parse($v['date']) : now('Europe/Bucharest');
        $daily = $this->dailyQty($med, $this->drawersFor($profile), $this->slotsOf($med->id));
        $days = $daily > 0 ? (int) floor((float) $v['quantity'] / $daily) : null;

        $med->stock_current = (float) $med->stock_current + (float) $v['quantity'];
        $med->stock_initial = max((float) $med->stock_initial, (float) $med->stock_current + (float) $med->drawer_stock);
        $med->last_refill_date = $date->toDateString();
        $med->save();
        $pid = DB::table('prescriptions')->insertGetId([
            'medication_id' => $med->id,
            'picked_at' => $date->toDateString(),
            'quantity' => $v['quantity'],
            'days' => $days,
            'until' => $days !== null ? $date->copy()->addDays($days)->toDateString() : null,
            'note' => $v['note'] ?? null,
            'user_id' => $user->id,
            'created_at' => now(),
            'updated_at' => now(),
        ]);
        $this->logStock($med, 'pharmacy', (float) $v['quantity'], 0,
            'Rețetă ridicată' . ($days ? " (ajunge $days zile)" : ''), $user->id);
        return response()->json([
            'message' => 'Rețetă înregistrată',
            'prescription' => DB::table('prescriptions')->find($pid),
            'medication' => $this->present($med->fresh()),
        ]);
    }

    public function prescriptions(Request $request, $id)
    {
        [$med] = $this->medFor($request->user(), $id);
        return response()->json(
            DB::table('prescriptions')->leftJoin('users', 'users.id', '=', 'prescriptions.user_id')
                ->where('medication_id', $med->id)->orderByDesc('picked_at')->orderByDesc('prescriptions.id')
                ->get(['prescriptions.*', 'users.name as user_name'])
        );
    }

    /** Pune în cutie: mută pastile de ACASĂ în cutia MedTrack. */
    public function loadBox(Request $request, $id)
    {
        $user = $request->user();
        [$med, $profile] = $this->medFor($user, $id);
        $this->denyUnless($this->can($user, $profile, 'stock'), 'stock');
        $v = $request->validate(['quantity' => 'required|numeric|min:0.5']);
        $q = (float) $v['quantity'];
        $fromHome = min($q, (float) $med->stock_current);
        $med->stock_current = (float) $med->stock_current - $fromHome;
        $med->drawer_stock = (float) $med->drawer_stock + $q;
        $med->save();
        $this->logStock($med, 'box', -$fromHome, $q, 'Pus în cutie', $user->id);
        return response()->json(['message' => 'Pus în cutie', 'medication' => $this->present($med->fresh())]);
    }

    /** Corecție: cifrele exacte acasă / în cutie (ex. după numărare), cu motiv. */
    public function stockAdjust(Request $request, $id)
    {
        $user = $request->user();
        [$med, $profile] = $this->medFor($user, $id);
        $this->denyUnless($this->can($user, $profile, 'stock'), 'stock');
        $v = $request->validate([
            'home' => 'nullable|numeric|min:0',
            'box' => 'nullable|numeric|min:0',
            'drawer' => 'nullable|numeric|min:0', // compatibil
            'note' => 'nullable|string|max:200',
        ]);
        $h0 = (float) $med->stock_current;
        $b0 = (float) $med->drawer_stock;
        if (isset($v['home'])) $med->stock_current = $v['home'];
        $box = $v['box'] ?? $v['drawer'] ?? null;
        if ($box !== null) $med->drawer_stock = $box;
        $med->save();
        $this->logStock($med, 'adjust', (float) $med->stock_current - $h0, (float) $med->drawer_stock - $b0,
            $v['note'] ?? 'Corecție stoc', $user->id);
        return response()->json(['message' => 'Stoc corectat', 'medication' => $this->present($med->fresh())]);
    }

    public function stockHistory(Request $request, $id)
    {
        [$med] = $this->medFor($request->user(), $id);
        return response()->json(
            DB::table('stock_movements')->leftJoin('users', 'users.id', '=', 'stock_movements.user_id')
                ->where('medication_id', $med->id)->orderByDesc('stock_movements.id')->limit(200)
                ->get(['stock_movements.*', 'users.name as user_name'])
        );
    }

    /** Compatibil cu aplicațiile vechi: pharmacy -> rețetă, drawer -> pune în cutie. */
    public function refill(Request $request, $id)
    {
        $type = $request->validate(['type' => 'required|in:pharmacy,drawer'])['type'];
        return $type === 'pharmacy' ? $this->prescription($request, $id) : $this->loadBox($request, $id);
    }
}
