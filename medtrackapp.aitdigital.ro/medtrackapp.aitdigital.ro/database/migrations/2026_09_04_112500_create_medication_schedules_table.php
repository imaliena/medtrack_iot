<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration {
    public function up(): void {
        Schema::create('medication_schedules', function (Blueprint $table) {
            $table->id();
            $table->foreignId('medication_id')->constrained('medications')->onDelete('cascade');
            $table->date('start_date');
            $table->date('end_date')->nullable(); // null means ongoing
            $table->enum('frequency_type', ['daily', 'specific_days', 'interval', 'as_needed', 'once']);
            $table->json('times')->nullable(); // ["08:00", "20:00"]
            $table->json('days_of_week')->nullable(); // [1, 3, 5] (Mon, Wed, Fri)
            $table->integer('interval_days')->nullable();
            $table->text('instructions')->nullable();
            $table->timestamps();
        });
    }

    public function down(): void {
        Schema::dropIfExists('medication_schedules');
    }
};
