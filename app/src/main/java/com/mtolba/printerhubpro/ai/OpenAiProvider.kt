package com.mtolba.printerhubpro.ai

class OpenAiProvider : OpenAiCompatibleAiProvider(
    id = "openai",
    baseUrl = "https://api.openai.com/v1",
    candidateModels = listOf("gpt-4.1-mini", "gpt-4o-mini")
)
