<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Http\Controllers\Api;

use App\Http\Controllers\Controller;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Schema;

/**
 * Alarme suplimentare: sună DOAR pe telefon (nu au legătură cu cutia și nici cu stocul).
 * Ex.: „Nurofen 1 pastilă” la 16:00, zilnic, până pe 10 decembrie (cât e răcit).
 * Le pot adăuga aparținătorul sau pacientul cu permisiunea „alarms”.
 */
class ExtraAlarmController extends Controller
{
    private function ensureTable(): void
    {
        static $done = false;
        if ($done) return;
        $done = true;
        if (!Schema::hasTable('extra_alarms')) {
            Schema::create('extra_alarms', function (Blueprint $t) {
                $t->id();
                $t->unsignedBigInteger('patient_profile_id')->index();
                $t->string('label', 80);                 // ce ia, ex. „Nurofen 1 pastilă”
                $t->string('time', 5);                   // HH:MM
                $t->json('days_of_week')->nullable();    // [1..7]; gol = zilnic
                $t->date('until')->nullable();           // ultima zi în care sună (gol = fără sfârșit)
                $t->boolean('enabled')->default(true);
                $t->unsignedBigInteger('user_id')->nullable();
                $t->timestamps();
            });
        }
    }

    private function rules(bool $partial): array
    {
        $req = $partial ? 'sometimes|required' : 'required';
        return [
            'label' => "$req|string|max:80",
            'time' => [$partial ? 'sometimes' : 'required', 'required', 'regex:/^([01]\d|2[0-3]):[0-5]\d$/'],
            'days_of_week' => 'sometimes|nullable|array',
            'days_of_week.*' => 'integer|min:1|max:7',
            'until' => 'sometimes|nullable|date',
            'enabled' => 'sometimes|boolean',
        ];
    }

    private function normalize(array $v): array
    {
        if (array_key_exists('days_of_week', $v)) {
            $days = array_values(array_unique(array_map('intval', $v['days_of_week'] ?? [])));
            sort($days);
            $v['days_of_week'] = json_encode(count($days) === 7 ? [] : $days); // toate zilele = zilnic
        }
        if (isset($v['label'])) $v['label'] = trim($v['label']);
        return $v;
    }

    private function present($row)
    {
        $row->days_of_week = json_decode($row->days_of_week ?? '[]', true) ?: [];
        $row->enabled = (bool) $row->enabled;
        return $row;
    }

    /** Alarma + profilul ei, verificând accesul. */
    private function findFor(Request $request, int $id): array
    {
        $this->ensureTable();
        $row = DB::table('extra_alarms')->where('id', $id)->first();
        abort_if(!$row, 404, 'Alarma nu mai există.');
        $profile = $this->profileFor($request->user(), $row->patient_profile_id);
        return [$row, $profile];
    }

    public function index(Request $request)
    {
        $this->ensureTable();
        $profile = $this->profileFor($request->user(), $request->query('profile_id'));
        $rows = DB::table('extra_alarms')->where('patient_profile_id', $profile->id)
            ->orderBy('time')->get()->map(fn($r) => $this->present($r));
        return response()->json($rows);
    }

    public function store(Request $request)
    {
        $this->ensureTable();
        $user = $request->user();
        $profile = $this->profileFor($user, $request->input('profile_id'));
        $this->denyUnless($this->can($user, $profile, 'alarms'), 'alarms');
        $v = $this->normalize($request->validate($this->rules(false)));
        $id = DB::table('extra_alarms')->insertGetId($v + [
            'patient_profile_id' => $profile->id,
            'days_of_week' => $v['days_of_week'] ?? '[]',
            'user_id' => $user->id,
            'created_at' => now(), 'updated_at' => now(),
        ]);
        return response()->json($this->present(DB::table('extra_alarms')->find($id)), 201);
    }

    public function update(Request $request, int $id)
    {
        [, $profile] = $this->findFor($request, $id);
        $this->denyUnless($this->can($request->user(), $profile, 'alarms'), 'alarms');
        $v = $this->normalize($request->validate($this->rules(true)));
        DB::table('extra_alarms')->where('id', $id)->update($v + ['updated_at' => now()]);
        return response()->json($this->present(DB::table('extra_alarms')->find($id)));
    }

    public function destroy(Request $request, int $id)
    {
        [, $profile] = $this->findFor($request, $id);
        $this->denyUnless($this->can($request->user(), $profile, 'alarms'), 'alarms');
        DB::table('extra_alarms')->where('id', $id)->delete();
        return response()->json(['message' => 'Alarmă ștearsă']);
    }
}
