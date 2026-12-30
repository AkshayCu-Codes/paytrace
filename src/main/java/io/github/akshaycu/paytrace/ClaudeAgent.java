package io.github.akshaycu.paytrace;

import com.anthropic.client.AnthropicClient;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicInvalidDataException;
import com.anthropic.models.beta.AnthropicBeta;
import com.anthropic.models.beta.messages.BetaCacheControlEphemeral;
import com.anthropic.models.beta.messages.BetaContentBlockParam;
import com.anthropic.models.beta.messages.BetaOutputConfig;
import com.anthropic.models.beta.messages.BetaStopReason;
import com.anthropic.models.beta.messages.BetaToolResultBlockParam;
import com.anthropic.models.beta.messages.BetaToolUseBlock;
import com.anthropic.models.beta.messages.MessageCreateParams;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Runs one task with Claude: it may call the given tools, then must answer in the given format. */
@Component
class ClaudeAgent {

    /** Claude cannot be reached, for example because no credentials are set. */
    static class UnavailableException extends RuntimeException {
        UnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(ClaudeAgent.class);
    private static final int MAX_REQUESTS = 6;
    private static final String AWAY = "The AI helper is not available right now. Everything else still works.";

    private final ObjectProvider<AnthropicClient> claude;
    private final ObjectMapper json;
    private final String model;
    private final AiAllowance allowance;

    ClaudeAgent(ObjectProvider<AnthropicClient> claude, ObjectMapper json, @Value("${paytrace.model}") String model, AiAllowance allowance) {
        this.claude = claude;
        this.json = json;
        this.model = model;
        this.allowance = allowance;
    }

    /** Returns null if Claude gives no usable answer. */
    <T> T run(Class<T> answer, String instructions, List<Class<?>> tools, String task, Function<BetaToolUseBlock, Object> runTool) {
        if (!allowance.enabled()) throw new UnavailableException(AWAY, null);
        if (!allowance.take()) throw new UnavailableException("The AI help for today is used up. Try again tomorrow. Everything else still works.", null);
        var params = MessageCreateParams.builder()
                .model(model)
                .maxTokens(16_000)
                .system(instructions)
                .cacheControl(BetaCacheControlEphemeral.builder().build())
                .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
                .fallbacksDefault();
        tools.forEach(params::addTool);
        var conversation = params.outputConfig(answer, BetaOutputConfig.Effort.MEDIUM).addUserMessage(task);

        try {
            for (int request = 0; request < MAX_REQUESTS; request++) {
                var reply = claude.getObject().beta().messages().create(conversation.build());
                BetaStopReason stop = reply.stopReason().orElse(null);

                if (BetaStopReason.END_TURN.equals(stop)) {
                    return reply.content().stream().flatMap(block -> block.text().stream())
                            .reduce((earlier, last) -> last).map(text -> text.text()).orElse(null);
                }
                if (!BetaStopReason.TOOL_USE.equals(stop)) {
                    log.warn("Claude stopped early: {}", stop);
                    return null;
                }
                List<BetaContentBlockParam> results = new ArrayList<>();
                for (var block : reply.rawMessage().content()) {
                    block.toolUse().ifPresent(call -> results.add(BetaContentBlockParam.ofToolResult(result(call, runTool))));
                }
                conversation.addMessage(reply.rawMessage()).addUserMessageOfContentBlockParams(results);
            }
        } catch (AnthropicInvalidDataException e) {
            log.warn("Claude's answer did not match the expected format");
            return null;
        } catch (AnthropicException | BeansException e) {
            log.warn("Claude request failed: {}", e.toString());
            throw new UnavailableException(AWAY, e);
        }
        log.warn("Claude reached the limit of {} requests", MAX_REQUESTS);
        return null;
    }

    private BetaToolResultBlockParam result(BetaToolUseBlock call, Function<BetaToolUseBlock, Object> runTool) {
        var result = BetaToolResultBlockParam.builder().toolUseId(call.id());
        try {
            return result.content(write(runTool.apply(call))).build();
        } catch (RuntimeException e) {
            // Tell Claude what went wrong, so it can correct the call.
            return result.content("Invalid call: " + e.getMessage()).isError(true).build();
        }
    }

    String write(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
