<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.

use Illuminate\Database\Migrations\Migration;
use Illuminate\Database\Schema\Blueprint;
use Illuminate\Support\Facades\Schema;

return new class extends Migration {
    public function up(): void {
        Schema::create('patient_profiles', function (Blueprint $table) {
            $table->id();
            $table->foreignId('user_id')->constrained('users')->onDelete('cascade'); // The caregiver/owner
            $table->string('name');
            $table->string('relationship')->nullable();
            $table->string('email')->nullable(); // For inviting
            $table->string('timezone')->default('Europe/Bucharest');
            $table->date('dob')->nullable();
            $table->enum('status', ['pending', 'active'])->default('active');
            $table->timestamps();
        });
    }

    public function down(): void {
        Schema::dropIfExists('patient_profiles');
    }
};
