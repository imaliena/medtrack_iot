<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class Medication extends Model
{
    protected $fillable = [
        'patient_profile_id',
        'name',
        'form',
        'strength',
        'quantity_per_dose',
        'unit',
        'stock_initial',
        'stock_current',
        'stock_min_threshold',
        'drawer_stock',
        'drawer_min_threshold',
        'last_refill_date',
        'compartment',
        'notes',
    ];

    public function profile()
    {
        return $this->belongsTo(PatientProfile::class, 'patient_profile_id');
    }

    public function schedule()
    {
        return $this->hasOne(MedicationSchedule::class);
    }

    public function scheduledDoses()
    {
        return $this->hasMany(ScheduledDose::class);
    }
}
