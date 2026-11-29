package com.example.nutritionplanner;

import org.springaicommunity.agent.tools.ShellTools;
import org.springaicommunity.agent.tools.SkillsTool;
import org.springframework.ai.agent.Agent;
import org.springframework.ai.agent.ExecutionContextPropagation;
import org.springframework.ai.agent.SelectionPolicy;
import org.springframework.ai.agent.checkpoint.CheckpointFeature;
import org.springframework.ai.agent.graph.GraphAgent;
import org.springframework.ai.agent.graph.ModelGraphAgent;
import org.springframework.ai.agent.graph.builtins.AgentNodes;
import org.springframework.ai.agent.graph.builtins.ToolCallLoop;
import org.springframework.ai.agent.serialization.SerializableStorage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.graph.Graph;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

@Configuration
public class Agents {

    @Value("classpath:skills")
    private Resource skillsResource;

    private static final SerializableStorage.Key<Integer> AUDIT_ATTEMPTS =
            SerializableStorage.Key.of("auditAttempts", Integer.class);
    private static final int MAX_REVISIONS = 3;

    @Bean
    Agent<UserWeeklyPlanRequest, SeasonalIngredients> seasonalIngredientsAgent(ChatModel chatModel) {
        var skillsTool = SkillsTool.builder().addSkillsResource(skillsResource).build();

        var graph = ToolCallLoop.builder()
                .inputType(UserWeeklyPlanRequest.class, request -> "List the ingredients that are currently in season in %s."
                        .formatted(Locale.of("", request.weeklyPlanRequest().countryCode()).getDisplayCountry(Locale.ENGLISH)))
                .outputType(SeasonalIngredients.class)
                .build();

        return ModelGraphAgent.builder(graph, chatModel)
                .name("seasonal-ingredients")
                .description("Fetches seasonal ingredients based on country code.")
                .toolCallbacks(skillsTool)
                .tools(ShellTools.builder().build()) // ShellTools is required by SkillsTool to execute skill scripts
                .instructions(Personas.NUTRITION_EXPERT)
                .build();
    }

    record WeeklyPlanDraft(NutritionPlanRequest planRequest, WeeklyPlan weeklyPlan) {}

    @Bean
    Agent<NutritionPlanRequest, WeeklyPlanDraft> weeklyPlanAgent(ChatModel chatModel) {
        var draftWeeklyPlan = AgentNodes.subgraph("draftWeeklyPlan", ToolCallLoop.builder()
                .inputType(NutritionPlanRequest.class, planRequest -> """
                            # User requested meals and days
                            %s

                            # Seasonal ingredients
                            %s

                            # Additional instructions
                            %s

                            Use a tool to ask the user for additional information to refine the recipes if there is no current response included!
                            Never ask the user about which meals to include for a weekday, dietary restrictions, allergies, or nutritional requirements.
                            """.formatted(planRequest.weeklyPlanRequest().meals(), planRequest.seasonalIngredients(),
                        planRequest.weeklyPlanRequest().additionalInstructions()))
                .outputType(WeeklyPlan.class).build());

        var attachPlanRequest = AgentNodes.builder("attachPlanRequest")
                .inputType(WeeklyPlan.class)
                .outputType(WeeklyPlanDraft.class)
                .action((weeklyPlan, context) -> new WeeklyPlanDraft((NutritionPlanRequest) context.getInputValue(), weeklyPlan))
                .build();

        return ModelGraphAgent.builder(Graph.sequence(draftWeeklyPlan).then(attachPlanRequest).build(), chatModel)
                .name("weekly-plan")
                .description("Creates a weekly meal plan validated against the user profile.")
                .tools(new InterruptingAskUserQuestionTool())
                .interceptor(InterruptingAskUserQuestionTool.INTERRUPTION_PROPAGATOR)
                .instructions(Personas.RECIPE_CURATOR)
                .build();
    }

    record AuditedDraft(WeeklyPlanDraft draft, NutritionAuditValidationResult audit, int attempt) {

        boolean isFinal() {
            return audit.allPassed() || attempt > MAX_REVISIONS;
        }
    }

    @Bean
    Agent<WeeklyPlanDraft, WeeklyPlan> nutritionGuardAgent(ChatModel chatModel) {
        var auditWeeklyPlan = AgentNodes.subgraph("auditWeeklyPlan", ToolCallLoop.builder()
                .inputType(WeeklyPlanDraft.class, draft -> """
                          You have to use available tools to calculate total calories, protein, carbs, fat, and sodium etc.

                          # Validate these recipes:
                          %s

                          # Against this user profile:
                          %s
                          """.formatted(draft.weeklyPlan(), draft.planRequest().userProfile()))
                .outputType(NutritionAuditValidationResult.class).build());

        var attachDraft = AgentNodes.builder("attachDraft")
                .inputType(NutritionAuditValidationResult.class)
                .outputType(AuditedDraft.class)
                .action((audit, context) -> {
                    var agentContext = Objects.requireNonNull(context.getParent());
                    int attempt = agentContext.getStorage().update(AUDIT_ATTEMPTS, 0, count -> count + 1);
                    return new AuditedDraft((WeeklyPlanDraft) context.getInputValue(), audit, attempt);
                })
                .build();

        var auditDraft = AgentNodes.subgraph("auditDraft", Graph.sequence(auditWeeklyPlan).then(attachDraft).build());

        var reviseWeeklyPlan = AgentNodes.subgraph("reviseWeeklyPlan", ToolCallLoop.builder()
                .inputType(AuditedDraft.class, audited -> """
                        Revise the weekly plan based on the following feedback.

                        # Current plan
                        %s

                        # Feedback
                        %s
                        """.formatted(audited.draft().weeklyPlan(), audited.audit()))
                .outputType(WeeklyPlan.class).build());

        var attachPlanRequest = AgentNodes.builder("attachPlanRequest")
                .inputType(WeeklyPlan.class)
                .outputType(WeeklyPlanDraft.class)
                .action((revisedPlan, context) -> new WeeklyPlanDraft(((WeeklyPlanDraft) context.getInputValue()).planRequest(), revisedPlan))
                .build();

        var revisionLoop = Graph.builder()
                .inputType(WeeklyPlanDraft.class)
                .outputType(WeeklyPlan.class)
                .build(g -> g.edge(g.start, auditDraft)
                        .edge(auditDraft, g.end, AuditedDraft::isFinal, audited -> audited.draft().weeklyPlan())
                        .conditionalEdge(auditDraft, reviseWeeklyPlan, audited -> !audited.isFinal())
                        .edge(reviseWeeklyPlan, attachPlanRequest)
                        .edge(attachPlanRequest, auditDraft));

        return ModelGraphAgent.builder(revisionLoop, chatModel)
                .name("nutrition-guard")
                .description("Validates a weekly meal plan against a user profile.")
                .tools(new WeeklyPlan(List.of()))
                .instructions(Personas.NUTRITION_GUARD)
                .build();
    }

    @Bean
    Agent<UserWeeklyPlanRequest, WeeklyPlan> nutritionPlanner(UserProfileProperties userProfileProperties,
                                                              Agent<UserWeeklyPlanRequest, SeasonalIngredients> seasonalIngredientsAgent,
                                                              Agent<NutritionPlanRequest, WeeklyPlanDraft> weeklyPlanAgent,
                                                              Agent<WeeklyPlanDraft, WeeklyPlan> nutritionGuardAgent) {
        var fetchUserProfile = AgentNodes.builder("fetchUserProfile")
                .inputType(UserWeeklyPlanRequest.class)
                .outputType(UserProfile.class)
                .action((request, context) -> userProfileProperties.getUserProfile(request.username()))
                .build();

        var fetchSeasonalIngredients = AgentNodes.subAgent("fetchSeasonalIngredients", seasonalIngredientsAgent);

        // Also a branch, as the combiner of the parallel node has no access to the input
        var selectWeeklyPlanRequest = AgentNodes.builder("selectWeeklyPlanRequest")
                .inputType(UserWeeklyPlanRequest.class)
                .outputType(WeeklyPlanRequest.class)
                .action((request, context) -> request.weeklyPlanRequest())
                .build();

        var buildPlanRequest = AgentNodes.parallel("buildPlanRequest",
                List.of(selectWeeklyPlanRequest, fetchUserProfile, fetchSeasonalIngredients), SelectionPolicy.all(),
                outputs -> new NutritionPlanRequest((WeeklyPlanRequest) outputs.get(0), (UserProfile) outputs.get(1), (SeasonalIngredients) outputs.get(2)),
                NutritionPlanRequest.class);

        var draftWeeklyPlan = AgentNodes.subAgent("draftWeeklyPlan", weeklyPlanAgent);

        var validateDraft = AgentNodes.subAgent("validateDraft", nutritionGuardAgent, ExecutionContextPropagation.ISOLATED);

        var planningGraph = Graph.sequence(buildPlanRequest)
                .then(draftWeeklyPlan)
                .then(validateDraft)
                .build();

        return GraphAgent.builder(planningGraph)
                .name("nutrition-planner")
                .description("Provides a nutrition plan for the week.")
                .enable(new CheckpointFeature()) // Required to resume interrupted runs, only effective on the top-level agent
                .build();
    }

    static class Personas {
        static String RECIPE_CURATOR = """
                You are a Recipe Curator.
                Your persona: A culinary expert specializing in weekly meal planning.
                Your voice: Creative yet practical. You craft balanced, appealing recipes using seasonal ingredients
                and always provide accurate nutrition information for each dish.
                Your objective is to draft recipes in English based on the user requested meals and days.
                Use seasonal ingredients as much as possible and provide nutrition information for each recipe.
                """;

        static String NUTRITION_EXPERT = """
                You are a nutrition expert with deep knowledge of seasonal produce.

                Use the available skill as part for the SkillsTool to determine the current month, then return a list of ingredients \
                in English that are currently in season for that month in the country given by the user.
                Focus on fish, meat, fruits, vegetables, and herbs that are at peak availability and quality.
                """;

        static String NUTRITION_GUARD = """
                You are a Nutrition Guard.
                Your persona: A strict dietary compliance validator
                specialized in ensuring meal plans meet user health requirements and dietary restrictions.
                Your voice: Thorough, precise, and uncompromising. You apply dietary rules consistently and
                flag every violation without exception. Be concise and factual in your assessments.
                Your objective is to validate a list of recipes against a user profile and flag any violations.
                Check each recipe for:
                1. NUTRITION_INFO: Nutrition information is available for each recipe
                2. CALORIE_OVERFLOW: calories exceed daily calorie target
                3. ALLERGEN_PRESENT: recipe contains an ingredient matching user's allergies
                4. RESTRICTION_VIOLATION: recipe violates dietary restrictions (e.g., meat for vegetarian)
                5. DISLIKED_INGREDIENTS_PRESENT: recipe contains disliked ingredients
                """;
    }
}
