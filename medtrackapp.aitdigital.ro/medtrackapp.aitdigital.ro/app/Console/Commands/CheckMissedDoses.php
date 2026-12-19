<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Console\Commands;

use Illuminate\Console\Command;
use App\Models\MedicationSchedule;
use App\Models\ScheduledDose;
use Carbon\Carbon;
use Illuminate\Support\Facades\Log;

class CheckMissedDoses extends Command
{
    /**
     * The name and signature of the console command.
     *
     * @var string
     */
    protected $signature = 'medtrack:check-missed-doses';

    /**
     * The console command description.
     *
     * @var string
     */
    protected $description = 'Check for scheduled doses that were not confirmed within 1 hour';

    /**
     * Execute the console command.
     */
    public function handle()
    {
        // For a full system, this would query schedules and cross-reference with today's action logs.
        // Simplified approach for MVP:
        // We find all schedules that had a dose scheduled in the last 1 to 2 hours
        // and if there's no entry in scheduled_doses for that date/time with status 'taken',
        // we trigger an alert or a remote push notification.
        
        $now = Carbon::now();
        $checkTime = $now->copy()->subHour()->format('H:i');
        
        // Find schedules that have this time
        $schedules = MedicationSchedule::where('times', 'like', "%\"$checkTime\"%")->get();
        
        $missedCount = 0;
        foreach ($schedules as $schedule) {
            $expectedTime = $now->copy()->subHour()->startOfMinute();
            
            $doseTaken = ScheduledDose::where('medication_id', $schedule->medication_id)
                ->where('status', 'taken')
                ->whereBetween('action_time', [$expectedTime->copy()->subHours(1), $expectedTime->copy()->addHours(1)])
                ->exists();
                
            if (!$doseTaken) {
                // Send Notification to Caregiver via Firebase/APNs
                Log::info("Missed dose detected for medication ID {$schedule->medication_id} at {$checkTime}");
                $missedCount++;
            }
        }

        $this->info("Checked missed doses. Found {$missedCount} missed.");
    }
}
