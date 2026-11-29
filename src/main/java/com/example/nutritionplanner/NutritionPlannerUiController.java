package com.example.nutritionplanner;

import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.RunIdentification;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.core.env.Environment;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.thymeleaf.TemplateEngine;

import java.security.Principal;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import static java.util.stream.Collectors.toMap;
import static org.springframework.util.StringUtils.capitalize;

@Controller
class NutritionPlannerUiController extends SseInteractionController {

    private final ChatModel chatModel;
    private final NutritionPlannerService nutritionPlannerService;
    private final Environment environment;
    private final ConcurrentHashMap<String, RunIdentification> interruptedRuns = new ConcurrentHashMap<>();

    NutritionPlannerUiController(ChatModel chatModel, NutritionPlannerService nutritionPlannerService, Environment environment,
                                 TemplateEngine templateEngine, AsyncTaskExecutor taskExecutor) {
        super(templateEngine, taskExecutor);
        this.chatModel = chatModel;
        this.nutritionPlannerService = nutritionPlannerService;
        this.environment = environment;
    }

    @GetMapping("/login")
    String login(Model model) {
        model.addAttribute("aiModel", getAiModelName());
        return "login";
    }

    @GetMapping("/")
    String form(Model model) {
        model.addAttribute("aiModel", getAiModelName());
        model.addAttribute("weeklyPlanRequest", new WeeklyPlanRequest());
        return "index";
    }

    @PostMapping("/plan")
    String createPlan(@ModelAttribute WeeklyPlanRequest request, Principal principal, Model model) {
        var userRequest = new UserWeeklyPlanRequest(principal.getName(), request);
        return eventStream(model, interactionId ->
                executePlanStep(interactionId, () -> nutritionPlannerService.createNutritionPlan(userRequest)));
    }

    @PostMapping("/interaction/{interactionId}/answers")
    @ResponseBody
    String provideAnswers(@PathVariable String interactionId, @ModelAttribute AnswersForm answersForm) {
        var runId = interruptedRuns.remove(interactionId);
        if (runId != null) {
            var answers = answersForm.answers().stream().collect(toMap(Answer::question, Answer::answer));
            continueInteraction(interactionId, () ->
                    executePlanStep(interactionId, () -> nutritionPlannerService.resumeNutritionPlan(runId, answers)));
        }
        return "";
    }

    private void executePlanStep(String interactionId, Supplier<WeeklyPlan> step) {
        try {
            var plan = step.get();
            sendEvent(interactionId, "fragments/plan", Map.of("plan", plan));
            completeInteraction(interactionId);
        } catch (InteractionRequiredException interruption) {
            interruptedRuns.put(interactionId, interruption.getRunId());
            sendEvent(interactionId, "fragments/hitl", Map.of("questions", interruption.getPayload()));
        }
    }

    private String getAiModelName() {
        var provider = environment.matchesProfiles("azure") ? "Azure" : "OpenAI";
        return "%s (%s)".formatted(provider, capitalize(chatModel.getOptions().getModel()));
    }

    record AnswersForm(List<Answer> answers) {}

    record Answer(String question, String answer) {}
}
