<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Http\Controllers\Api;

use App\Http\Controllers\Controller;
use App\Models\PatientProfile;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Http;

/**
 * Comenzile spre cutie trec prin server: aplicatia NU mai are voie sa publice direct pe MQTT
 * (userul ei din EMQX poate doar sa asculte). Serverul verifica daca utilizatorul are acces
 * la cutia / pacientul respectiv si abia apoi publica mesajul prin API-ul EMQX.
 */
class BoxController extends Controller
{
    private const BASE = 'upt/iot/pillbox';

    /** Comenzi pentru o cutie asociata (sau confirmarea unei doze, pentru apartinator). */
    public function publish(Request $request)
    {
        $user = $request->user();
        $v = $request->validate([
            'type' => 'required|in:alarm,stop,time,schedule,taken,dose',
            'box_id' => ['nullable', 'string', 'regex:/^PB-[0-9A-F]{6}$/'],
            'profile_id' => 'nullable|integer',
            'slot' => 'nullable|integer|min:1|max:3',
            'payload' => 'nullable|string|max:8000',
        ]);
        $type = $v['type'];

        // confirmarea pacientului (luat / amanat / omis) -> apartinatorul ei
        if ($type === 'dose') {
            $profile = $this->profileFor($user, $v['profile_id'] ?? null);
            return $this->send(
                "medtrack/profile/{$profile->id}/dose", $this->jsonPayload($v), 1, false);
        }

        $box = $this->ownBox($user, $v['box_id'] ?? null);
        switch ($type) {
            case 'stop':
                return $this->send(self::BASE . "/$box/cmd/stop", 'STOP');
            case 'schedule': // pastrat de broker: cutia il primeste si cand se reconecteaza
                return $this->send(self::BASE . "/$box/schedule", $this->jsonPayload($v), 1, true);
            case 'taken':
                abort_unless(isset($v['slot']), 422, 'Lipseste sertarul.');
                return $this->send(self::BASE . "/$box/cmd/taken/{$v['slot']}", $this->jsonPayload($v), 1, true);
            default: // alarm, time
                return $this->send(self::BASE . "/$box/cmd/$type", $this->jsonPayload($v));
        }
    }

    /**
     * Asocierea unei cutii noi (inca nelegata de cont): cautare, afisarea codului, verificarea codului.
     * Limita stricta (vezi AppServiceProvider), ca un cod din 4 cifre sa nu poata fi ghicit.
     */
    public function pair(Request $request)
    {
        $v = $request->validate([
            'type' => 'required|in:discover,pair_start,pair_verify',
            'box_id' => ['required_unless:type,discover', 'nullable', 'string', 'regex:/^PB-[0-9A-F]{6}$/'],
            'code' => 'required_if:type,pair_verify|nullable|digits:4',
        ]);
        switch ($v['type']) {
            case 'discover':
                return $this->send(self::BASE . '/discover/req', '{}');
            case 'pair_start':
                return $this->send(self::BASE . "/{$v['box_id']}/cmd/pair_start", '{}');
            default:
                return $this->send(self::BASE . "/{$v['box_id']}/cmd/pair_verify",
                    json_encode(['code' => $v['code']]));
        }
    }

    /** Cutia trebuie sa fie a unui pacient la care utilizatorul are acces. */
    private function ownBox($user, ?string $box): string
    {
        abort_unless($box, 422, 'Lipsește cutia.');
        $ok = PatientProfile::whereIn('id', $this->accessibleProfileIds($user))
            ->where('box_id', $box)->exists();
        abort_unless($ok, 403, 'Nu ai acces la această cutie.');
        return $box;
    }

    /** Continutul trebuie sa fie un obiect JSON (nu text oarecare). */
    private function jsonPayload(array $v): string
    {
        $raw = $v['payload'] ?? '{}';
        abort_unless(is_array(json_decode($raw, true)), 422, 'Mesaj invalid.');
        return $raw;
    }

    /** Publica mesajul prin API-ul HTTP al EMQX (cheia API sta doar pe server, in .env). */
    private function send(string $topic, string $payload, int $qos = 0, bool $retain = false)
    {
        $url = rtrim((string) config('services.emqx.url'), '/');
        $key = (string) config('services.emqx.key');
        $secret = (string) config('services.emqx.secret');
        abort_unless($url && $key && $secret, 503, 'Serverul nu are încă cheia API EMQX.');

        try {
            $r = Http::withBasicAuth($key, $secret)->acceptJson()->timeout(8)
                ->post("$url/publish", [
                    'topic' => $topic,
                    'payload' => $payload,
                    'qos' => $qos,
                    'retain' => $retain,
                ]);
        } catch (\Throwable $e) {
            report($e);
            abort(502, 'Nu pot contacta serverul MQTT. Mai încearcă.');
        }
        if (!$r->successful()) {
            report(new \RuntimeException("EMQX publish {$r->status()}: " . substr($r->body(), 0, 300)));
            abort(502, 'Serverul MQTT a refuzat mesajul.');
        }
        return response()->json(['ok' => true]);
    }
}
