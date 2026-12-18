<?php

namespace App\Providers;

use Illuminate\Cache\RateLimiting\Limit;
use Illuminate\Http\Request;
use Illuminate\Support\Facades\RateLimiter;
use Illuminate\Support\ServiceProvider;
use Laravel\Sanctum\Sanctum;

class AppServiceProvider extends ServiceProvider
{
    /**
     * Register any application services.
     */
    public function register(): void
    {
        //
    }

    /**
     * Bootstrap any application services.
     */
    public function boot(): void
    {
        // Limită de încercări (pe adresa IP), ca parolele să nu poată fi ghicite pe bandă rulantă
        $tooMany = fn() => response()->json(
            ['message' => 'Prea multe încercări. Mai încearcă peste un minut.'], 429);
        RateLimiter::for('login', fn(Request $r) => Limit::perMinute(5)->by('login|' . $r->ip())->response($tooMany));
        // Login-ul expiră după 60 de zile FĂRĂ folosire (telefon pierdut / uitat).
        // Cât timp aplicația e folosită, rămâne logată (pacientul nu e delogat aiurea).
        Sanctum::authenticateAccessTokensUsing(function ($token, bool $isValid) {
            $last = $token->last_used_at ?? $token->created_at;
            return $isValid && $last && $last->gt(now()->subDays(60));
        });

        // comenzi spre cutie: destul pentru folosire normala, prea putin pentru abuz
        RateLimiter::for('box', fn(Request $r) => Limit::perMinute(60)->by('box|' . optional($r->user())->id)->response($tooMany));
        // asocierea: codul are 4 cifre, deci limita stricta ca sa nu poata fi ghicit
        RateLimiter::for('pair', fn(Request $r) => Limit::perMinute(10)->by('pair|' . optional($r->user())->id)->response($tooMany));
        RateLimiter::for('register', fn(Request $r) => Limit::perMinute(3)->by('register|' . $r->ip())->response($tooMany));
    }
}
