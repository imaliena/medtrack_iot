<?php

// MedTrack (c) 2026 Alexandra Rotaru-Balogh. Toate drepturile rezervate. Vezi LICENSE.


use Illuminate\Http\Request;
use Illuminate\Support\Facades\Route;
use App\Http\Controllers\Api\AuthController;

use App\Http\Controllers\Api\ProfileController;

// Public routes
Route::post('/register', [AuthController::class, 'register'])->middleware('throttle:register'); // 3 / minut
Route::post('/login', [AuthController::class, 'login'])->middleware('throttle:login'); // 5 / minut
Route::post('/login-pin', [AuthController::class, 'loginPin'])->middleware('throttle:login'); // pacient: telefon + PIN

// Protected routes
Route::middleware('auth:sanctum')->group(function () {
    Route::post('/logout', [AuthController::class, 'logout']);
    Route::get('/user', [AuthController::class, 'user']);
    Route::put('/user', [AuthController::class, 'updateProfile']);
    Route::post('/user/password', [AuthController::class, 'changePassword']);

    // Patient Profiles + legătura aparținător ↔ pacient
    Route::post('/profiles/join', [ProfileController::class, 'join']);
    Route::post('/profiles/{id}/invite', [ProfileController::class, 'invite']);
    Route::put('/profiles/{id}/permissions', [ProfileController::class, 'permissions']);
    Route::put('/profiles/{id}/box-settings', [ProfileController::class, 'boxSettings']);
    Route::delete('/profiles/{id}/patient', [ProfileController::class, 'unlink']);
    Route::post('/profiles/{id}/patient-account', [ProfileController::class, 'patientAccount']);
    Route::apiResource('profiles', ProfileController::class);
    
    // Medications & Refills (Stoc acasă + Stoc sertar)
    Route::apiResource('medications', \App\Http\Controllers\Api\MedicationController::class);
    Route::post('/medications/{id}/transfer', [\App\Http\Controllers\Api\MedicationController::class, 'transfer']);
    Route::post('/medications/{id}/refill', [\App\Http\Controllers\Api\MedicationController::class, 'refill']);
    Route::post('/medications/{id}/stock-adjust', [\App\Http\Controllers\Api\MedicationController::class, 'stockAdjust']);
    Route::post('/medications/{id}/prescription', [\App\Http\Controllers\Api\MedicationController::class, 'prescription']);
    Route::get('/medications/{id}/prescriptions', [\App\Http\Controllers\Api\MedicationController::class, 'prescriptions']);
    Route::post('/medications/{id}/load-box', [\App\Http\Controllers\Api\MedicationController::class, 'loadBox']);
    Route::get('/medications/{id}/stock-history', [\App\Http\Controllers\Api\MedicationController::class, 'stockHistory']);
    
    // Scheduled Doses & History
    Route::post('/doses/action', [\App\Http\Controllers\Api\DoseController::class, 'storeAction']);
    Route::get('/doses/history', [\App\Http\Controllers\Api\DoseController::class, 'history']);

    // Pillbox Drawers (Sertare redenumibile: 1, 2, 3)
    Route::get('/drawers', [\App\Http\Controllers\Api\DrawerController::class, 'index']);
    Route::put('/drawers/{slot}', [\App\Http\Controllers\Api\DrawerController::class, 'update']);

    // Alarme suplimentare (doar pe telefon, ex. un tratament scurt cât ești răcit)
    Route::get('/extra-alarms', [\App\Http\Controllers\Api\ExtraAlarmController::class, 'index']);
    Route::post('/extra-alarms', [\App\Http\Controllers\Api\ExtraAlarmController::class, 'store']);
    Route::put('/extra-alarms/{id}', [\App\Http\Controllers\Api\ExtraAlarmController::class, 'update']);
    Route::delete('/extra-alarms/{id}', [\App\Http\Controllers\Api\ExtraAlarmController::class, 'destroy']);
    
    // Comenzi spre cutie: trec prin server, care verifica accesul si publica prin API-ul EMQX
    Route::post('/box/publish', [\App\Http\Controllers\Api\BoxController::class, 'publish'])->middleware('throttle:box');
    Route::post('/box/pair', [\App\Http\Controllers\Api\BoxController::class, 'pair'])->middleware('throttle:pair');

    // Push Notifications Tokens
    Route::post('/device-tokens', [\App\Http\Controllers\Api\DeviceTokenController::class, 'store']);
});
