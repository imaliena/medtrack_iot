<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Http\Controllers\Api;

use App\Http\Controllers\Controller;
use App\Models\PatientProfile;
use App\Models\User;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;
use Illuminate\Support\Facades\Hash;

/**
 * Profiluri de pacient + legătura aparținător ↔ pacient:
 *  - aparținătorul creează profilul și generează un cod de invitație;
 *  - pacientul intră în aplicație cu acel cod și i se leagă contul de profil;
 *  - aparținătorul decide ce poate modifica pacientul (permissions).
 */
class ProfileController extends Controller
{
    /** Profilul, așa cum îl vede utilizatorul curent (cu rolul și permisiunile lui). */
    private function present($user, PatientProfile $p): array
    {
        $owner = $this->isOwner($user, $p);
        $patient = $p->patient_user_id ? User::find($p->patient_user_id) : null;
        $caregiver = User::find($p->user_id);
        return [
            'id' => $p->id,
            'name' => $p->name,
            'relationship' => $p->relationship,
            'role' => $owner ? 'owner' : 'patient',
            'permissions' => $this->permissionsOf($p),
            'patient_linked' => (bool) $p->patient_user_id,
            'patient_name' => $patient?->name,
            'caregiver_name' => $owner ? null : $caregiver?->name,
            // contul pacientului e cu telefon + PIN (creat de aparținător)
            'patient_phone' => $owner && $patient && $patient->pin_login ? $patient->phone : null,
            'box_id' => $p->box_id,
            'box_settings' => $this->boxSettingsOf($p),
            'invite_code' => $owner && $p->invite_expires_at && now()->lt($p->invite_expires_at) ? $p->invite_code : null,
        ];
    }

    public function index(Request $request)
    {
        $user = $request->user();
        $ids = $this->accessibleProfileIds($user);
        $profiles = PatientProfile::whereIn('id', $ids)->orderBy('id')->get();
        return response()->json($profiles->map(fn($p) => $this->present($user, $p))->values());
    }

    /** Aparținătorul poate avea mai mulți pacienți (fără limita veche de 1 profil). */
    public function store(Request $request)
    {
        $this->ensureCareSchema();
        $user = $request->user();
        $validated = $request->validate([
            'name' => 'required|string|max:255',
            'relationship' => 'nullable|string|max:255',
        ]);
        $id = DB::table('patient_profiles')->insertGetId([
            'user_id' => $user->id,
            'name' => $validated['name'],
            'relationship' => $validated['relationship'] ?? 'Self',
            'timezone' => 'Europe/Bucharest',
            'status' => 'active',
            'created_at' => now(),
            'updated_at' => now(),
        ]);
        return response()->json([
            'message' => 'Profil creat cu succes',
            'profile' => $this->present($user, PatientProfile::find($id)),
        ], 201);
    }

    public function show(Request $request, string $id)
    {
        $user = $request->user();
        return response()->json($this->present($user, $this->profileFor($user, $id)));
    }

    /** Nume/relație: doar aparținătorul. Cutia asociată (box_id): aparținătorul sau pacientul. */
    public function update(Request $request, string $id)
    {
        $user = $request->user();
        $profile = $this->profileFor($user, $id);
        $validated = $request->validate([
            'name' => 'sometimes|string|max:255',
            'relationship' => 'sometimes|nullable|string|max:255',
            'box_id' => 'sometimes|nullable|string|max:20',
        ]);
        if (array_intersect(array_keys($validated), ['name', 'relationship'])) {
            abort_unless($this->isOwner($user, $profile), 403, 'Doar aparținătorul poate modifica profilul.');
        }
        // pacientul își poate asocia cutia doar dacă nu are deja una; dezasocierea / schimbarea o face aparținătorul
        if (array_key_exists('box_id', $validated) && !$this->isOwner($user, $profile)) {
            $same = (string) $profile->box_id === (string) $validated['box_id'];
            abort_unless($same || (!$profile->box_id && $validated['box_id']), 403,
                'Doar aparținătorul poate dezasocia sau schimba cutia.');
        }
        // o cutie apartine unei singure familii: nu poate fi luata de alt cont (comenzile trec prin server)
        if (!empty($validated['box_id'])) {
            $taken = DB::table('patient_profiles')->where('box_id', $validated['box_id'])
                ->whereNotIn('id', $this->accessibleProfileIds($user))->exists();
            abort_if($taken, 409, 'Cutia este deja asociată altui cont. Dezasociază-o mai întâi din contul acela.');
        }
        DB::table('patient_profiles')->where('id', $profile->id)->update($validated + ['updated_at' => now()]);
        return response()->json([
            'message' => 'Profil actualizat cu succes',
            'profile' => $this->present($user, $profile->fresh()),
        ]);
    }

    public function destroy(Request $request, string $id)
    {
        $user = $request->user();
        $profile = $this->profileFor($user, $id);
        abort_unless($this->isOwner($user, $profile), 403, 'Doar aparținătorul poate șterge profilul.');
        $patientId = $profile->patient_user_id;
        $profile->delete();
        $this->removePinAccount($patientId); // numărul de telefon al pacientului se poate folosi din nou
        return response()->json(['message' => 'Profil șters cu succes']);
    }

    /** Aparținătorul generează un cod de 6 cifre (valabil 7 zile) pentru pacient. */
    public function invite(Request $request, string $id)
    {
        $user = $request->user();
        $profile = $this->profileFor($user, $id);
        abort_unless($this->isOwner($user, $profile), 403, 'Doar aparținătorul poate invita pacientul.');
        do {
            $code = str_pad((string) random_int(0, 999999), 6, '0', STR_PAD_LEFT);
        } while (PatientProfile::where('invite_code', $code)->where('invite_expires_at', '>', now())->exists());
        DB::table('patient_profiles')->where('id', $profile->id)->update([
            'invite_code' => $code,
            'invite_expires_at' => now()->addDays(7),
            'updated_at' => now(),
        ]);
        return response()->json(['code' => $code, 'expires_in_days' => 7]);
    }

    /** Pacientul introduce codul primit: contul lui se leagă de profil. */
    public function join(Request $request)
    {
        $this->ensureCareSchema();
        $user = $request->user();
        $validated = $request->validate(['code' => 'required|string|max:10']);
        $code = preg_replace('/\D/', '', $validated['code']);
        $profile = PatientProfile::where('invite_code', $code)->where('invite_expires_at', '>', now())->first();
        abort_unless($profile, 422, 'Cod invalid sau expirat. Cere aparținătorului un cod nou.');
        abort_if((int) $profile->user_id === (int) $user->id, 422, 'Acesta e chiar profilul tău de aparținător.');
        DB::table('patient_profiles')->where('id', $profile->id)->update([
            'patient_user_id' => $user->id,
            'invite_code' => null,
            'invite_expires_at' => null,
            'updated_at' => now(),
        ]);
        return response()->json([
            'message' => 'Cont legat de aparținător',
            'profile' => $this->present($user, $profile->fresh()),
        ]);
    }

    /** Aparținătorul alege ce poate modifica pacientul. */
    public function permissions(Request $request, string $id)
    {
        $user = $request->user();
        $profile = $this->profileFor($user, $id);
        abort_unless($this->isOwner($user, $profile), 403, 'Doar aparținătorul poate schimba permisiunile.');
        $validated = $request->validate([
            'meds' => 'sometimes|boolean',
            'alarms' => 'sometimes|boolean',
            'stock' => 'sometimes|boolean',
            'box_menu' => 'sometimes|boolean',
            'phone_alarm' => 'sometimes|boolean',
        ]);
        $perms = array_merge($this->permissionsOf($profile), array_map('boolval', $validated));
        DB::table('patient_profiles')->where('id', $profile->id)->update([
            'permissions' => json_encode($perms),
            'updated_at' => now(),
        ]);
        return response()->json(['permissions' => $perms]);
    }

    /**
     * Setările cutiei (lumină noaptea, volum, sonerie, vibrație, beculeț).
     * Aparținătorul oricând; pacientul doar dacă are voie la meniul cutiei.
     */
    public function boxSettings(Request $request, string $id)
    {
        $this->ensureCareSchema();
        $user = $request->user();
        $profile = $this->profileFor($user, $id);
        abort_unless($this->isOwner($user, $profile) || $this->permissionsOf($profile)['box_menu'], 403,
            'Doar aparținătorul poate schimba setările cutiei.');
        $validated = $request->validate([
            'night' => 'sometimes|integer|min:1|max:100',
            'volume' => 'sometimes|integer|min:1|max:100',
            'sound' => 'sometimes|boolean',
            'vibration' => 'sometimes|boolean',
            'led' => 'sometimes|boolean',
        ]);
        // beculețul de pe placă: doar aparținătorul
        abort_if(array_key_exists('led', $validated) && !$this->isOwner($user, $profile), 403,
            'Doar aparținătorul poate schimba beculețul de pe placă.');
        $settings = array_merge($this->boxSettingsOf($profile), $validated);
        foreach (['sound', 'vibration', 'led'] as $k) $settings[$k] = (bool) $settings[$k];
        DB::table('patient_profiles')->where('id', $profile->id)->update([
            'box_settings' => json_encode($settings + ['pct' => true]),
            'updated_at' => now(),
        ]);
        return response()->json(['box_settings' => $settings]);
    }

    /**
     * Aparținătorul creează contul pacientului: telefon + PIN de 4 cifre generat.
     * Apelat din nou pe același profil -> PIN nou (și, opțional, alt telefon).
     */
    public function patientAccount(Request $request, string $id)
    {
        $user = $request->user();
        $profile = $this->profileFor($user, $id);
        abort_unless($this->isOwner($user, $profile), 403, 'Doar aparținătorul poate crea contul pacientului.');
        $validated = $request->validate(['phone' => 'required|string|max:20']);
        $phone = preg_replace('/\D/', '', $validated['phone']);
        abort_if(strlen($phone) < 9, 422, 'Numărul de telefon nu e valid.');

        $existing = $profile->patient_user_id ? User::find($profile->patient_user_id) : null;
        if ($existing && !$existing->pin_login) {
            abort(422, 'Pacientul are deja un cont propriu cu email. Deconectează-l întâi dacă vrei cont cu PIN.');
        }
        // conturi cu PIN rămase fără profil (pacient eliminat înainte): numărul se eliberează
        User::where('pin_login', true)->where('phone', $phone)
            ->when($existing, fn($q) => $q->where('id', '!=', $existing->id))
            ->whereNotIn('id', DB::table('patient_profiles')->whereNotNull('patient_user_id')->pluck('patient_user_id'))
            ->get()->each(fn($u) => $this->removePinAccount($u->id));
        $taken = User::where('pin_login', true)->where('phone', $phone)
            ->when($existing, fn($q) => $q->where('id', '!=', $existing->id))->exists();
        abort_if($taken, 422, 'Acest număr e folosit deja de alt pacient.');

        $pin = str_pad((string) random_int(0, 9999), 4, '0', STR_PAD_LEFT);
        if ($existing) {
            DB::table('users')->where('id', $existing->id)->update([
                'phone' => $phone, 'password' => Hash::make($pin), 'pin_failed' => 0, 'pin_locked_until' => null,
                'updated_at' => now(),
            ]);
            $existing->tokens()->delete(); // PIN nou -> telefonul vechi e deconectat
        } else {
            $row = [
                'name' => $profile->name,
                'email' => 'pacient-' . $profile->id . '-' . bin2hex(random_bytes(4)) . '@pacient.medtrack.ro',
                'password' => Hash::make($pin),
                'phone' => $phone,
                'pin_login' => true,
                'created_at' => now(),
                'updated_at' => now(),
            ];
            // unele baze de date nu au coloana „plan” (planul gratuit/premium)
            if (\Illuminate\Support\Facades\Schema::hasColumn('users', 'plan')) $row['plan'] = 'free';
            $patientId = DB::table('users')->insertGetId($row);
            DB::table('patient_profiles')->where('id', $profile->id)->update([
                'patient_user_id' => $patientId, 'invite_code' => null, 'invite_expires_at' => null, 'updated_at' => now(),
            ]);
        }
        return response()->json(['phone' => $phone, 'pin' => $pin]);
    }

    /** Aparținătorul deconectează contul pacientului de la profil. */
    public function unlink(Request $request, string $id)
    {
        $user = $request->user();
        $profile = $this->profileFor($user, $id);
        abort_unless($this->isOwner($user, $profile), 403, 'Doar aparținătorul poate deconecta pacientul.');
        $patientId = $profile->patient_user_id;
        DB::table('patient_profiles')->where('id', $profile->id)->update(['patient_user_id' => null, 'updated_at' => now()]);
        $this->removePinAccount($patientId); // contul cu PIN făcut de aparținător dispare, numărul e liber
        return response()->json(['message' => 'Pacient deconectat']);
    }

    /**
     * Șterge contul de pacient cu telefon + PIN creat de aparținător (nu și conturile cu email,
     * pe care pacientul și le-a făcut singur), dacă nu mai e legat de niciun alt profil.
     */
    private function removePinAccount($userId): void
    {
        if (!$userId) return;
        $u = User::find($userId);
        if (!$u || !$u->pin_login) return;
        $stillUsed = DB::table('patient_profiles')->where('patient_user_id', $u->id)->exists()
            || DB::table('patient_profiles')->where('user_id', $u->id)->exists();
        if ($stillUsed) return;
        $u->tokens()->delete();
        $u->delete();
    }
}
