<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Http\Controllers\Api;

use App\Http\Controllers\Controller;
use App\Models\User;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\Hash;
use Illuminate\Support\Facades\Schema;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Validation\ValidationException;
use Illuminate\Support\Facades\Auth;

class AuthController extends Controller
{
    private function ensureAccountColumns(): void
    {
        if (!Schema::hasTable('users')) return;
        Schema::table('users', function (Blueprint $table) {
            if (!Schema::hasColumn('users', 'first_name')) {
                $table->string('first_name', 100)->nullable()->after('name');
            }
            if (!Schema::hasColumn('users', 'last_name')) {
                $table->string('last_name', 100)->nullable()->after('first_name');
            }
            if (!Schema::hasColumn('users', 'phone')) {
                $table->string('phone', 30)->nullable()->after('email');
            }
            if (!Schema::hasColumn('users', 'family_doctor')) {
                $table->string('family_doctor', 150)->nullable()->after('phone');
            }
        });
    }
    public function register(Request $request)
    {
        $request->validate([
            'name' => 'required|string|max:255',
            'email' => 'required|string|email|max:255|unique:users',
            'password' => 'required|string|min:8|confirmed',
        ]);

        $user = User::create([
            'name' => $request->name,
            'email' => $request->email,
            'password' => Hash::make($request->password),
            'plan' => 'free',
        ]);

        $token = $user->createToken('auth_token')->plainTextToken;

        return response()->json([
            'message' => 'User created successfully',
            'user' => $user,
            'token' => $token,
        ], 201);
    }

    /** Pacient: intră cu telefonul și PIN-ul primite de la aparținător (fără email, fără SMS). */
    public function loginPin(Request $request)
    {
        $this->ensureCareSchema();
        $request->validate(['phone' => 'required|string|max:20', 'pin' => 'required|string|max:8']);
        $phone = preg_replace('/\D/', '', $request->phone);
        $user = User::where('pin_login', true)->where('phone', $phone)->first();
        if (!$user) {
            return response()->json(['message' => 'Număr necunoscut. Cere aparținătorului să-ți creeze contul.'], 422);
        }
        if ($user->pin_locked_until && now()->lt($user->pin_locked_until)) {
            return response()->json(['message' => 'Prea multe încercări greșite. Încearcă din nou peste 15 minute sau cere un PIN nou.'], 429);
        }
        if (!Hash::check($request->pin, $user->password)) {
            $failed = (int) $user->pin_failed + 1;
            \Illuminate\Support\Facades\DB::table('users')->where('id', $user->id)->update([
                'pin_failed' => $failed >= 5 ? 0 : $failed,
                'pin_locked_until' => $failed >= 5 ? now()->addMinutes(15) : null,
            ]);
            return response()->json(['message' => 'PIN greșit.' . ($failed >= 5 ? ' Cont blocat 15 minute.' : '')], 422);
        }
        \Illuminate\Support\Facades\DB::table('users')->where('id', $user->id)->update(['pin_failed' => 0, 'pin_locked_until' => null]);
        return response()->json([
            'message' => 'Logged in successfully',
            'user' => $user->fresh(),
            'token' => $user->createToken('auth_token')->plainTextToken,
        ]);
    }

    public function login(Request $request)
    {
        $request->validate([
            'email' => 'required|email',
            'password' => 'required',
        ]);

        $user = User::where('email', $request->email)->first();

        if (!$user || !Hash::check($request->password, $user->password)) {
            throw ValidationException::withMessages([
                'email' => ['Adresa de e-mail sau parola este incorectă.'],
            ]);
        }

        // Revoke older tokens for security, or keep them if multiple devices allowed. 
        // We'll keep it simple and just issue a new one.
        $token = $user->createToken('auth_token')->plainTextToken;

        return response()->json([
            'message' => 'Logged in successfully',
            'user' => $user,
            'token' => $token,
        ]);
    }

    public function logout(Request $request)
    {
        $request->user()->currentAccessToken()->delete();

        return response()->json([
            'message' => 'Logged out successfully'
        ]);
    }

    public function user(Request $request)
    {
        $this->ensureAccountColumns();
        return response()->json($request->user());
    }

    public function updateProfile(Request $request)
    {
        $this->ensureAccountColumns();
        $user = $request->user();

        $validated = $request->validate([
            'first_name' => 'nullable|string|max:100',
            'last_name' => 'nullable|string|max:100',
            'email' => 'sometimes|required|string|email|max:255|unique:users,email,' . $user->id,
            'phone' => 'nullable|string|max:30',
            'family_doctor' => 'nullable|string|max:150',
        ]);

        $first = trim((string) ($validated['first_name'] ?? $user->first_name ?? ''));
        $last = trim((string) ($validated['last_name'] ?? $user->last_name ?? ''));
        $fullName = trim($first . ' ' . $last);

        $user->update([
            'first_name' => $first !== '' ? $first : null,
            'last_name' => $last !== '' ? $last : null,
            'name' => $fullName !== '' ? $fullName : $user->name,
            'email' => $validated['email'] ?? $user->email,
            'phone' => array_key_exists('phone', $validated) ? ($validated['phone'] ?: null) : $user->phone,
            'family_doctor' => array_key_exists('family_doctor', $validated) ? ($validated['family_doctor'] ?: null) : $user->family_doctor,
        ]);

        return response()->json([
            'message' => 'Datele contului au fost salvate.',
            'user' => $user->fresh(),
        ]);
    }

    public function changePassword(Request $request)
    {
        $user = $request->user();

        $request->validate([
            'current_password' => 'required|string',
            'password' => 'required|string|min:6|confirmed',
        ]);

        if (!Hash::check($request->current_password, $user->password)) {
            return response()->json([
                'message' => 'Parola actuală este incorectă.',
            ], 422);
        }

        $user->update([
            'password' => Hash::make($request->password),
        ]);

        return response()->json([
            'message' => 'Parola a fost actualizată cu succes.',
        ]);
    }
}
