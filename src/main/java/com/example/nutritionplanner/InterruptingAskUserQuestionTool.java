package com.example.nutritionplanner;

import org.springaicommunity.agent.tools.AskUserQuestionTool;
import org.springframework.ai.agent.ExecutionContext;
import org.springframework.ai.agent.InteractionRequiredException;
import org.springframework.ai.agent.tools.ToolCallInterceptor;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.core.ParameterizedTypeReference;

import java.util.List;
import java.util.Map;
import java.util.Objects;

class InterruptingAskUserQuestionTool {

    private static final ParameterizedTypeReference<Map<String, String>> ANSWERS_TYPE = new ParameterizedTypeReference<>() {};

    /**
     * Spring AI wraps exceptions thrown by {@code @Tool} methods into a {@link ToolExecutionException}, which the agent
     * sends to the model as a result: rethrow interruptions so that they interrupt the run instead.
     */
    static final ToolCallInterceptor INTERRUPTION_PROPAGATOR = (joinpoint, name, arguments, context) -> {
        try {
            return joinpoint.proceed(name, arguments, context);
        } catch (ToolExecutionException ex) {
            if (ex.getCause() instanceof InteractionRequiredException interruption) {
                throw interruption;
            }
            throw ex;
        }
    };

    /**
     * Basic rebuild of the community
     * <a href="https://github.com/spring-ai-community/spring-ai-agent-utils/blob/v0.14.0/spring-ai-agent-utils/src/main/java/org/springaicommunity/agent/tools/AskUserQuestionTool.java">AskUserQuestionTool</a>,
     * as its question handler gets no context, which is needed to interrupt the run.
     */
    @Tool(name = "AskUserQuestionTool", description = """
            Use this tool when you need to ask the user questions during execution. This allows you to:
            1. Gather user preferences or requirements
            2. Clarify ambiguous instructions
            3. Get decisions on implementation choices as you work
            4. Offer choices to the user about what direction to take.

            Usage notes:
            - Use multiSelect: true to allow multiple answers to be selected for a question
            - If you recommend a specific option, make that the first option in the list and add "(Recommended)" at the end of the label
            """)
    public static Map<String, String> askUserQuestion(
            @ToolParam(description = "Questions to ask the user (1-4 questions)") List<AskUserQuestionTool.Question> questions,
            ToolContext toolContext) {
        var context = Objects.requireNonNull(ExecutionContext.from(toolContext.getContext()), "No agent execution context");
        // Called again when the run is resumed, with the answers as resume value
        var answers = context.consumeResumeValue(ANSWERS_TYPE);
        if (answers != null) {
            return answers;
        }
        throw new InteractionRequiredException(questions, context.getRunId(), context.getPath() + "askUserQuestion");
    }
}
