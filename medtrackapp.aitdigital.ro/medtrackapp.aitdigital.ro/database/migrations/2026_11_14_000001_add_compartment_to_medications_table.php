<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration
{
    /**
     * Adaugă coloana "compartment" (sertarul din cutia Smart Pillbox: 1 = Sus, 2 = Mijloc, 3 = Jos).
     */
    public function up(): void
    {
        if (!Schema::hasColumn('medications', 'compartment')) {
            Schema::table('medications', function (Blueprint $table) {
                $table->unsignedTinyInteger('compartment')->nullable()->after('notes');
            });
        }
    }

    public function down(): void
    {
        if (Schema::hasColumn('medications', 'compartment')) {
            Schema::table('medications', function (Blueprint $table) {
                $table->dropColumn('compartment');
            });
        }
    }
};
