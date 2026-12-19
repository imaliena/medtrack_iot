<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Http\Controllers\Api;

use App\Http\Controllers\Controller;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\DB;

/**
 * Cele 3 sertare ale pacientului = cele 3 alarme ale zilei:
 * nume, oră, zile (gol = zilnic) și pornit/oprit.
 * Aparținătorul le schimbă oricând; pacientul doar cu permisiunea „alarms”.
 * Schimbările făcute din meniul cutiei ajung tot aici (prin aplicația pacientului).
 */
class DrawerController extends Controller
{
    public function index(Request $request)
    {
        $profile = $this->profileFor($request->user(), $request->query('profile_id'));
        $this->migrateV2($profile);
        return response()->json($this->drawersFor($profile));
    }

    public function update(Request $request, int $slot)
    {
        abort_if($slot < 1 || $slot > 3, 422, 'Sertar invalid (1, 2 sau 3).');
        $user = $request->user();
        $profile = $this->profileFor($user, $request->input('profile_id', $request->query('profile_id')));
        $this->denyUnless($this->can($user, $profile, 'alarms'), 'alarms');
        $this->migrateV2($profile);
        $this->drawersFor($profile);

        $v = $request->validate([
            'name' => 'sometimes|required|string|max:60',
            'default_time' => ['sometimes', 'required', 'regex:/^([01]\d|2[0-3]):[0-5]\d$/'],
            'days_of_week' => 'sometimes|nullable|array',
            'days_of_week.*' => 'integer|min:1|max:7',
            'enabled' => 'sometimes|boolean',
        ]);
        if (array_key_exists('days_of_week', $v)) {
            $days = array_values(array_unique(array_map('intval', $v['days_of_week'] ?? [])));
            sort($days);
            $v['days_of_week'] = json_encode(count($days) === 7 ? [] : $days); // toate zilele = zilnic
        }
        DB::table('profile_drawers')->where('patient_profile_id', $profile->id)->where('slot', $slot)
            ->update($v + ['updated_at' => now()]);

        return response()->json([
            'message' => 'Sertar actualizat',
            'drawer' => DB::table('profile_drawers')->where('patient_profile_id', $profile->id)->where('slot', $slot)->first(),
        ]);
    }
}
