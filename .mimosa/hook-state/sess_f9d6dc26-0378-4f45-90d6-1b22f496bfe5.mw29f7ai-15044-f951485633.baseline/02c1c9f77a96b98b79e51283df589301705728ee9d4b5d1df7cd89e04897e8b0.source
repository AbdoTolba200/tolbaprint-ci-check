package com.mtolba.printerhubpro.ai

data class AiProviderDescriptor(
    val id: String,
    val label: String,
    val family: String,
    val notes: String = ""
)

object AiProviderCatalog {
    val all = listOf(
        AiProviderDescriptor("deepseek", "DeepSeek", "native", "افتراضي"),
        AiProviderDescriptor("openai", "OpenAI", "openai-compatible"),
        AiProviderDescriptor("claude", "Claude", "native"),
        AiProviderDescriptor("gemini", "Gemini", "google"),
        AiProviderDescriptor("xai", "xAI", "openai-compatible"),
        AiProviderDescriptor("zai", "Z.AI / Chat Z", "openai-compatible"),
        AiProviderDescriptor("groq", "Groq", "openai-compatible"),
        AiProviderDescriptor("together", "Together", "openai-compatible"),
        AiProviderDescriptor("mistral", "Mistral", "openai-compatible"),
        AiProviderDescriptor("openrouter", "OpenRouter", "openai-compatible"),
        AiProviderDescriptor("perplexity", "Perplexity", "openai-compatible")
    )

    fun labelOf(id: String): String = all.firstOrNull { it.id == id }?.label ?: id
}
