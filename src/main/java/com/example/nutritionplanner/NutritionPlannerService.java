package com.example.nutritionplanner;

import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * Creates weekly plans with the nutrition planner agent. The run is interrupted with an
 * {@link InteractionRequiredException} if the agent asks the user questions, and resumed with the answers.
 */
@Service
class NutritionPlannerService {

    private final Agent<UserWeeklyPlanRequest, WeeklyPlan> nutritionPlanner;

    NutritionPlannerService(Agent<UserWeeklyPlanRequest, WeeklyPlan> nutritionPlanner) {
        this.nutritionPlanner = nutritionPlanner;
    }

    @McpTool(description = "Provides a nutrition plan for the week")
    WeeklyPlan createNutritionPlan(WeeklyPlanRequest weeklyPlanRequest) {
        var username = SecurityContextHolder.getContext().getAuthentication().getName();
        try {
            return createNutritionPlan(new UserWeeklyPlanRequest(username, weeklyPlanRequest));
        } catch (InteractionRequiredException interruption) {
            // No human in the loop for MCP clients: resume without answers, so that the agent decides on its own
            return resumeNutritionPlan(interruption.getRunId(), Map.of());
        }
    }

    WeeklyPlan createNutritionPlan(UserWeeklyPlanRequest request) {
        return nutritionPlanner.result(request).output();
    }

    /**
     * @param answers the answers of the user, mapped by question
     */
    WeeklyPlan resumeNutritionPlan(RunIdentification runId, Map<String, String> answers) {
        return nutritionPlanner.resumeResult(runId, answers).output();
    }
}
