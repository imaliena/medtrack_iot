<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration {
    public function up(): void {
        Schema::create('scheduled_doses', function (Blueprint $table) {
            $table->id();
            $table->uuid('uuid')->unique(); // For offline sync duplicate prevention
            $table->foreignId('medication_id')->constrained('medications')->onDelete('cascade');
            $table->dateTime('scheduled_time');
            $table->enum('status', ['pending', 'taken', 'skipped', 'postponed', 'unconfirmed'])->default('pending');
            $table->dateTime('action_time')->nullable();
            $table->foreignId('action_by')->nullable()->constrained('users'); // Who took action (patient or caregiver)
            $table->timestamps();
        });
    }

    public function down(): void {
        Schema::dropIfExists('scheduled_doses');
    }
};
