<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class MedicationSchedule extends Model
{
    protected $fillable = ['medication_id', 'start_date', 'end_date', 'frequency_type', 'times', 'days_of_week', 'interval_days', 'instructions'];

    protected $casts = [
        'times' => 'array',
        'days_of_week' => 'array',
        'start_date' => 'date',
        'end_date' => 'date',
    ];

    public function medication()
    {
        return $this->belongsTo(Medication::class);
    }
}
