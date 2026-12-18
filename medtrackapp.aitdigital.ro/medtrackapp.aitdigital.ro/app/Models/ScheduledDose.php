<?php

namespace App\Models;

use Illuminate\Database\Eloquent\Model;

class ScheduledDose extends Model
{
    protected $fillable = ['medication_id', 'action_time', 'status', 'taken_at'];

    protected $casts = [
        'action_time' => 'datetime',
        'taken_at' => 'datetime',
    ];

    public function medication()
    {
        return $this->belongsTo(Medication::class);
    }
}
