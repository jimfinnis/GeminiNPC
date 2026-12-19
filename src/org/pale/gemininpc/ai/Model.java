package org.pale.gemininpc.ai;

import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ResponseFormat;
import dev.langchain4j.model.googleai.GeminiThinkingConfig;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.ollama.OllamaChatModel;
import org.bukkit.configuration.ConfigurationSection;
import org.pale.gemininpc.Plugin;

import java.time.Duration;
import java.util.List;

/**
 * Encapsulates the model we're using
 */
public class Model {
    public ChatModel model;
    String info;
    /// Whether NPCs can be given tools (see `NPCTools`). The Gemini API supports them; Gemma under Ollama
    /// doesn't.
    public boolean supportsTools = false;

    /// @param tokens counts the tokens each request uses, for `/gemini usage`
    public Model(ConfigurationSection modelSection, TokenCounter tokens){
        String modelName = modelSection.getString("model", "gemini-2.0-flash-lite");
        int maxOutput = modelSection.getInt("max-output-tokens", 0);

        StringBuilder sb = new StringBuilder();

        if (modelName.contains("gemini")) {
            String apiKey = modelSection.getString("apikey", "NOKEY");
            // Gemini 3 often takes 5-10 seconds, more when it's busy or has a long tool result to read
            int timeout = modelSection.getInt("timeout", 30);
            sb.append("Cloud Gemini model: ").append(modelName).append(", maxOutputTokens :").append(maxOutput);
            var b = GoogleAiGeminiChatModel.builder()
                    .apiKey(apiKey)
                    .modelName(modelName)
                    .logResponses(true)
                    .listeners(List.of(tokens))
                    .timeout(Duration.ofSeconds(timeout))
                    .responseFormat(ResponseFormat.JSON)
                    // Gemini 3 puts a "thought signature" on each tool call it makes, and refuses the
                    // follow-up request (with the tool's result) unless it's sent back. These keep it on the
                    // message in memory and send it. The thinking text itself isn't asked for, so only the
                    // signature is kept.
                    .returnThinking(true)
                    .sendThinking(true);
            if(maxOutput>0)
                b.maxOutputTokens(maxOutput);
            // How hard Gemini 3 thinks before replying: "low" is much quicker and cheaper, and plenty for
            // conversation; "high" (Gemini 3's default, used if this isn't set) is better at puzzles.
            String thinkingLevel = modelSection.getString("thinking-level");
            if(thinkingLevel!=null) {
                b.thinkingConfig(GeminiThinkingConfig.builder().thinkingLevel(thinkingLevel.toLowerCase()).build());
                sb.append(", thinking level: ").append(thinkingLevel);
            }
            model = b.build();
            supportsTools = true;
        } else if(modelName.contains("gemma")) {
            String baseUrl = modelSection.getString("baseUrl", "http://localhost:11434");
            sb.append("Local Ollama model: ").append(modelName).append(", URL: ").append(baseUrl);
            var b = OllamaChatModel.builder()
                    .modelName(modelName)
                    .baseUrl(baseUrl)
                    .listeners(List.of(tokens));
            model = b.build();
        }
        info = sb.toString();
    }

    public String toString(){
        return info;
    }
}
