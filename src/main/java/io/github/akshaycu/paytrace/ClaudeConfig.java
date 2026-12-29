package io.github.akshaycu.paytrace;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

@Configuration
public class ClaudeConfig {

    /** Created on first use, so reporting works without Claude credentials. */
    @Bean
    @Lazy
    AnthropicClient claude() {
        return AnthropicOkHttpClient.fromEnv();
    }
}
