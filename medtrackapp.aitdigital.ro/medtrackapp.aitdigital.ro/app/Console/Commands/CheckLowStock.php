<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


namespace App\Console\Commands;

use Illuminate\Console\Command;
use App\Models\Medication;
use Illuminate\Support\Facades\Log;

class CheckLowStock extends Command
{
    /**
     * The name and signature of the console command.
     *
     * @var string
     */
    protected $signature = 'medtrack:check-low-stock';

    /**
     * The console command description.
     *
     * @var string
     */
    protected $description = 'Check for medications with low stock and notify the user';

    /**
     * Execute the console command.
     */
    public function handle()
    {
        $medications = Medication::whereColumn('stock_current', '<=', 'stock_min_threshold')
            ->where('stock_min_threshold', '>', 0)
            ->get();
            
        $lowStockCount = 0;
        foreach ($medications as $med) {
            // Trigger FCM Notification to the user who owns this medication profile
            Log::info("Low stock alert for Medication {$med->name} (Current: {$med->stock_current}, Min: {$med->stock_min_threshold})");
            $lowStockCount++;
        }

        $this->info("Checked low stock. Found {$lowStockCount} items.");
    }
}
