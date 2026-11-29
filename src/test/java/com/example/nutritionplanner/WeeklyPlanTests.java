package com.example.nutritionplanner;

import org.junit.jupiter.api.Test;
import org.springframework.ai.support.ToolCallbacks;

import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WeeklyPlanTests {

    private static Recipe recipe(int calories, double protein, double carbs, double fat, int sodium) {
        return new Recipe("Test Recipe", List.of(),
                new NutritionInfo(calories, protein, carbs, fat, sodium), "", 0);
    }

    @Test
    void dailyNutritionTotals_sumsAllThreeMeals() {
        var breakfast = recipe(400, 20, 50, 10, 300);
        var lunch    = recipe(600, 30, 70, 15, 500);
        var dinner   = recipe(700, 35, 80, 20, 600);

        var plan = new WeeklyPlan(
                List.of(new WeeklyPlan.DailyPlan(DayOfWeek.MONDAY,
                        breakfast, lunch, dinner)));

        var totals = WeeklyPlan.dailyNutritionTotals(plan);

        assertEquals(1, totals.size());
        var monday = totals.get(DayOfWeek.MONDAY);
        assertEquals(1700,  monday.calories());
        assertEquals(85.0,  monday.proteinGrams());
        assertEquals(200.0, monday.carbGrams());
        assertEquals(45.0,  monday.fatGrams());
        assertEquals(1400,  monday.sodiumMg());
    }

    @Test
    void dailyNutritionTotals_skipsEmptyMeals() {
        var lunch  = recipe(600, 30, 70, 15, 500);
        var dinner = recipe(700, 35, 80, 20, 600);

        var plan = new WeeklyPlan(
                List.of(new WeeklyPlan.DailyPlan(DayOfWeek.TUESDAY,
                        null, lunch, dinner)));

        var totals = WeeklyPlan.dailyNutritionTotals(plan);

        var tuesday = totals.get(DayOfWeek.TUESDAY);
        assertEquals(1300,  tuesday.calories());
        assertEquals(65.0,  tuesday.proteinGrams(), 0.01);
        assertEquals(150.0, tuesday.carbGrams(),    0.01);
        assertEquals(35.0,  tuesday.fatGrams(),     0.01);
        assertEquals(1100,  tuesday.sodiumMg());
    }

    @Test
    void dailyNutritionTotals_producesEntryPerDay() {
        var meal = recipe(500, 25, 60, 12, 400);

        var plan = new WeeklyPlan(
                List.of(
                        new WeeklyPlan.DailyPlan(DayOfWeek.MONDAY, meal, null, null),
                        new WeeklyPlan.DailyPlan(DayOfWeek.WEDNESDAY, null, meal, null)));

        var totals = WeeklyPlan.dailyNutritionTotals(plan);

        assertEquals(2, totals.size());
        assertEquals(500, totals.get(DayOfWeek.MONDAY).calories());
        assertEquals(500, totals.get(DayOfWeek.WEDNESDAY).calories());
    }

    @Test
    void tools_areCallableWithoutInstance() {
        var tools = ToolCallbacks.from(new WeeklyPlan(List.of()));
        assertEquals(3, tools.length);
        var mealCount = Arrays.stream(tools)
                .filter(tool -> tool.getToolDefinition().name().equals("totalMealCount"))
                .findFirst().orElseThrow();

        var result = mealCount.call("""
                {"weeklyPlan": {"days": [{"day": "MONDAY", "lunch": {"name": "Soup", "ingredients": [],
                  "nutrition": {"calories": 300, "proteinGrams": 10.0, "carbGrams": 30.0, "fatGrams": 5.0, "sodiumMg": 200},
                  "instructions": "", "prepTimeMinutes": 10}}]}}
                """);

        assertEquals("1", result);
        assertTrue(mealCount.getToolDefinition().inputSchema().contains("weeklyPlan"));
    }
}
