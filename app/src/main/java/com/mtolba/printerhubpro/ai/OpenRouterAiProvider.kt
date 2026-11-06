package com.mtolba.printerhubpro.ai

class OpenRouterAiProvider : OpenAiCompatibleAiProvider(
    id = "openrouter",
    baseUrl = "https://openrouter.ai/api/v1",
    candidateModels = listOf("openai/gpt-4o-mini", "google/gemini-2.5-flash")
)
