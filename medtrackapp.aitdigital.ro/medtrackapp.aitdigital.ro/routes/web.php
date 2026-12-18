<?php

use Illuminate\Support\Facades\Route;

// Pagina de prezentare (public/index.html). Dacă lipsește, rămâne pagina Laravel.
Route::get('/', function () {
    $landing = public_path('index.html');
    return is_file($landing) ? response()->file($landing) : view('welcome');
});
