<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration {
    public function up(): void {
        Schema::create('medications', function (Blueprint $table) {
            $table->id();
            $table->foreignId('patient_profile_id')->constrained('patient_profiles')->onDelete('cascade');
            $table->string('name');
            $table->string('form'); // comprimat, capsulă, sirop, etc.
            $table->string('strength')->nullable();
            $table->decimal('quantity_per_dose', 8, 2);
            $table->string('unit');
            $table->decimal('stock_initial', 10, 2)->default(0);
            $table->decimal('stock_current', 10, 2)->default(0);
            $table->decimal('stock_min_threshold', 10, 2)->default(0);
            $table->text('notes')->nullable();
            $table->string('image_path')->nullable();
            $table->timestamps();
        });
    }

    public function down(): void {
        Schema::dropIfExists('medications');
    }
};
