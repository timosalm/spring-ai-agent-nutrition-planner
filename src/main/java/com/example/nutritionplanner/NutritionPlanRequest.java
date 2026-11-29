package com.example.nutritionplanner;

record NutritionPlanRequest(WeeklyPlanRequest weeklyPlanRequest, UserProfile userProfile, SeasonalIngredients seasonalIngredients) {
}
