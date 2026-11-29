package com.example.nutritionplanner;

import org.junit.jupiter.api.Test;
import org.springaicommunity.agent.tools.AskUserQuestionTool;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.graph.GraphAgent;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.agent.test.ScriptedChatModel;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.graph.Graph;

import java.time.DayOfWeek;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The weekly plan agent, nested like in the nutrition planner, interrupts the run to ask the user and drafts the plan
 * with the answers when resumed.
 */
class WeeklyPlanAgentHumanInTheLoopTests {

    private static final String QUESTION = "Which cuisine do you prefer?";

    private static final String ASK_USER_QUESTION_ARGUMENTS = """
            {"questions": [{"question": "%s", "header": "Cuisine", "multiSelect": false,
              "options": [{"label": "Italian", "description": "Pasta"}, {"label": "Asian", "description": "Rice"}]}]}
            """.formatted(QUESTION);

    private static final String WEEKLY_PLAN = """
            {"days": [{"day": "MONDAY", "dinner": {"name": "Risotto", "ingredients": [],
              "nutrition": {"calories": 600, "proteinGrams": 20.0, "carbGrams": 80.0, "fatGrams": 15.0, "sodiumMg": 400},
              "instructions": "Stir", "prepTimeMinutes": 30}}]}
            """;

    @Test
    void interruptsRunToAskUserThenDraftsPlanWithAnswers() {
        var chatModel = new ScriptedChatModel()
                .replyWithToolCall("AskUserQuestionTool", ASK_USER_QUESTION_ARGUMENTS)
                .reply(WEEKLY_PLAN);
        var nutritionPlanner = GraphAgent.builder(Graph.sequence().inputType(UserWeeklyPlanRequest.class)
                        .transform(request -> new NutritionPlanRequest(request.weeklyPlanRequest(), null, null))
                        .then(AgentNodes.subAgent("draftWeeklyPlan", new Agents().weeklyPlanAgent(chatModel)))
                        .transform(Agents.WeeklyPlanDraft::weeklyPlan).outputType(WeeklyPlan.class)
                        .build())
                .name("planner")
                .enable(new CheckpointFeature())
                .build();
        var service = new NutritionPlannerService(nutritionPlanner);
        var request = new UserWeeklyPlanRequest("user",
                new WeeklyPlanRequest(Map.of(DayOfWeek.MONDAY, Set.of(WeeklyPlanRequest.MealType.DINNER)), "DE", ""));

        var interruption = assertThrows(InteractionRequiredException.class, () -> service.createNutritionPlan(request));
        var plan = service.resumeNutritionPlan(interruption.getRunId(), Map.of(QUESTION, "Italian"));

        @SuppressWarnings("unchecked")
        var questions = (List<AskUserQuestionTool.Question>) interruption.getPayload();
        assertEquals(List.of(QUESTION), questions.stream().map(AskUserQuestionTool.Question::question).toList());
        assertEquals("Risotto", plan.days().getFirst().dinner().name());
        var toolResponse = chatModel.lastPrompt().getInstructions().stream()
                .filter(ToolResponseMessage.class::isInstance).findFirst().orElseThrow();
        assertTrue(toolResponse.toString().contains("Italian"), toolResponse::toString);
    }
}
